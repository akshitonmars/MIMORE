package com.mimore.app.voice.output

import com.mimore.app.voice.VoiceEarcon
import com.mimore.app.voice.audio.PcmWavUtil
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Synthesizes subtle, warm tactile paper-and-ink earcons as clean 16-bit PCM WAV byte arrays.
 * Zero external binary assets needed and unit-testable directly on the JVM.
 */
object ProceduralEarcons {
    private const val SAMPLE_RATE = 22_050

    fun renderWav(earcon: VoiceEarcon): ByteArray {
        val pcm = when (earcon) {
            VoiceEarcon.WAKE -> concat(
                toneSegment(durationMs = 115, freqStart = 510.0, freqEnd = 560.0, decay = 26.0, gain = 0.24),
            )
            VoiceEarcon.LISTENING_END -> concat(
                toneSegment(durationMs = 90, freqStart = 490.0, freqEnd = 360.0, decay = 30.0, gain = 0.20),
            )
            VoiceEarcon.UNLOCK_NEEDED -> concat(
                toneSegment(durationMs = 62, freqStart = 440.0, freqEnd = 430.0, decay = 38.0, gain = 0.22),
                silenceSegment(durationMs = 52),
                toneSegment(durationMs = 68, freqStart = 550.0, freqEnd = 540.0, decay = 34.0, gain = 0.24),
            )
            VoiceEarcon.TASK_DONE -> concat(
                toneSegment(durationMs = 95, freqStart = 523.25, freqEnd = 523.25, decay = 24.0, gain = 0.20),
                toneSegment(durationMs = 135, freqStart = 659.25, freqEnd = 659.25, decay = 20.0, gain = 0.24),
            )
            VoiceEarcon.STOP_KILL -> concat(
                toneSegment(durationMs = 100, freqStart = 185.0, freqEnd = 92.0, decay = 32.0, gain = 0.25),
            )
        }
        return PcmWavUtil.encodePcm16MonoToWav(pcm, sampleRateHz = SAMPLE_RATE)
    }

    private fun toneSegment(
        durationMs: Int,
        freqStart: Double,
        freqEnd: Double,
        decay: Double,
        gain: Double,
    ): ShortArray {
        val sampleCount = (SAMPLE_RATE * durationMs / 1000.0).roundToInt().coerceAtLeast(1)
        val attackSamples = (SAMPLE_RATE * 0.008).roundToInt().coerceAtLeast(1)
        val out = ShortArray(sampleCount)
        var phase = 0.0

        for (i in 0 until sampleCount) {
            val t = i.toDouble() / SAMPLE_RATE
            val progress = i.toDouble() / sampleCount
            val freq = freqStart + (freqEnd - freqStart) * progress
            phase += 2.0 * PI * freq / SAMPLE_RATE

            val attackEnv = if (i < attackSamples) i.toDouble() / attackSamples else 1.0
            val tailFade = if (i > sampleCount - attackSamples) (sampleCount - i).toDouble() / attackSamples else 1.0
            val env = attackEnv * tailFade * exp(-decay * t)

            // Slight 2nd harmonic gives muted woodblock / marimba warmth instead of cold sine beep.
            val wave = 0.85 * sin(phase) + 0.15 * sin(phase * 2.0)
            val sample = (wave * env * gain * Short.MAX_VALUE).roundToInt()
            out[i] = sample.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    private fun silenceSegment(durationMs: Int): ShortArray {
        val count = (SAMPLE_RATE * durationMs / 1000.0).roundToInt().coerceAtLeast(1)
        return ShortArray(count)
    }

    private fun concat(vararg parts: ShortArray): ByteArray {
        val total = parts.sumOf { it.size }
        val merged = ShortArray(total)
        var offset = 0
        for (p in parts) {
            p.copyInto(merged, offset)
            offset += p.size
        }
        return PcmWavUtil.shortsToLittleEndianBytes(merged, total)
    }
}
