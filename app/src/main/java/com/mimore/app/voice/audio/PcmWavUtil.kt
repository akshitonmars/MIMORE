package com.mimore.app.voice.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

object PcmWavUtil {
    const val SAMPLE_RATE_HZ = 16_000

    /**
     * Converts raw 16-bit signed little-endian mono PCM bytes into a standard RIFF/WAVE payload.
     */
    fun encodePcm16MonoToWav(
        pcmBytes: ByteArray,
        sampleRateHz: Int = SAMPLE_RATE_HZ,
    ): ByteArray {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRateHz * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val dataSize = pcmBytes.size
        val totalChunkSize = 36 + dataSize

        val out = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray(Charsets.US_ASCII))
        out.putInt(totalChunkSize)
        out.put("WAVE".toByteArray(Charsets.US_ASCII))
        out.put("fmt ".toByteArray(Charsets.US_ASCII))
        out.putInt(16) // PCM fmt chunk size
        out.putShort(1.toShort()) // AudioFormat = PCM
        out.putShort(channels.toShort())
        out.putInt(sampleRateHz)
        out.putInt(byteRate)
        out.putShort(blockAlign.toShort())
        out.putShort(bitsPerSample.toShort())
        out.put("data".toByteArray(Charsets.US_ASCII))
        out.putInt(dataSize)
        out.put(pcmBytes)
        return out.array()
    }

    /**
     * Computes RMS loudness in 16-bit integer space and normalized perceptual level [0f..1f].
     */
    fun computeRmsAndNorm(samples: ShortArray, count: Int = samples.size): Pair<Float, Float> {
        if (count <= 0) return 0f to 0f
        var sumSq = 0.0
        for (i in 0 until count) {
            val s = samples[i].toDouble()
            sumSq += s * s
        }
        val rms = sqrt(sumSq / count).toFloat()
        // Typical conversational voice at 16-bit PCM falls between 450 and 6500 RMS.
        val norm = ((rms - 180f) / 3800f).coerceIn(0f, 1f)
        return rms to norm
    }

    fun shortsToLittleEndianBytes(samples: ShortArray, count: Int = samples.size): ByteArray {
        val out = ByteArray(count * 2)
        for (i in 0 until count) {
            val v = samples[i].toInt()
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
        }
        return out
    }

    fun peakAbs(samples: ShortArray, count: Int = samples.size): Int {
        var maxVal = 0
        for (i in 0 until count) {
            val a = abs(samples[i].toInt())
            if (a > maxVal) maxVal = a
        }
        return maxVal
    }
}

enum class VadDecision {
    CONTINUE,
    STOP_ENDPOINT,
    STOP_NO_SPEECH_TIMEOUT,
    STOP_MAX_DURATION,
}

/**
 * Pure-Kotlin energy/duration VAD endpoint tracker so voice capture stops ~1.1s after speech ends
 * and caps captures at 15 seconds max.
 */
class VadEndpointTracker(
    private val trailingSilenceStopMs: Long = 1100L,
    private val preSpeechTimeoutMs: Long = 4500L,
    private val maxCaptureMs: Long = 15_000L,
    private val speechRmsThreshold: Float = 360f,
    initiallyHasSpeech: Boolean = false,
) {
    var hasDetectedSpeech: Boolean = initiallyHasSpeech
        private set

    private var elapsedMs: Long = 0L
    private var trailingSilenceMs: Long = 0L
    private var noiseFloorRms: Float = 160f

    fun onFrame(rms: Float, frameDurationMs: Long): VadDecision {
        elapsedMs += frameDurationMs
        if (elapsedMs >= maxCaptureMs) {
            return VadDecision.STOP_MAX_DURATION
        }

        val dynamicThreshold = maxOf(speechRmsThreshold, noiseFloorRms * 2.1f)
        if (rms >= dynamicThreshold) {
            hasDetectedSpeech = true
            trailingSilenceMs = 0L
        } else {
            // Smoothly adapt ambient noise floor during quiet frames before/between speech.
            noiseFloorRms = (noiseFloorRms * 0.90f + rms * 0.10f).coerceIn(90f, 650f)
            if (hasDetectedSpeech) {
                trailingSilenceMs += frameDurationMs
                if (trailingSilenceMs >= trailingSilenceStopMs) {
                    return VadDecision.STOP_ENDPOINT
                }
            } else if (elapsedMs >= preSpeechTimeoutMs) {
                return VadDecision.STOP_NO_SPEECH_TIMEOUT
            }
        }
        return VadDecision.CONTINUE
    }
}
