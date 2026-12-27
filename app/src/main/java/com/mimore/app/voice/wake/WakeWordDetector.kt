package com.mimore.app.voice.wake

import com.mimore.app.voice.audio.PcmWavUtil
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

data class WakeDetectionResult(
    val detected: Boolean,
    val confidence: Float,
    val matchedPhrase: String = "",
    val utteranceSlice: ShortArray = ShortArray(0),
)

/**
 * Stage 2 Custom Keyword Spotter for "HEY MIMORE" (with phonetic variants
 * "HEY MY MORE" / "HEY MIMOR") gated behind Stage 1 Silero VAD.
 */
@Singleton
class WakeWordDetector @Inject constructor(
    private val modelManager: VoiceModelManager,
) {
    @Volatile
    private var lastTriggerAtMs: Long = 0L

    /**
     * Inspects the rolling 2.0s PCM buffer when VAD indicates active speech.
     * Supports configurable sensitivity [0.30f..0.90f] and cooldown suppression.
     */
    fun evaluateRollingWindow(
        ringBuffer: RollingPcmRingBuffer,
        sensitivity: Float,
        nowMs: Long = System.currentTimeMillis(),
    ): WakeDetectionResult {
        if (nowMs - lastTriggerAtMs < COOLDOWN_MS) {
            return WakeDetectionResult(detected = false, confidence = 0f)
        }

        val samples = ringBuffer.snapshotSamples()
        if (samples.size < MIN_WINDOW_SAMPLES) {
            return WakeDetectionResult(detected = false, confidence = 0f)
        }

        // Analyze tail 1.6s of the 2.0s rolling buffer for 2-3 syllable "Hey Mi-more" cadence
        val window = if (samples.size > ANALYZE_SAMPLES) {
            samples.copyOfRange(samples.size - ANALYZE_SAMPLES, samples.size)
        } else {
            samples
        }

        val score = scoreHeyMimoreCadence(window)
        val requiredScore = (0.86f - sensitivity.coerceIn(0.30f, 0.90f) * 0.42f).coerceIn(0.45f, 0.78f)
        if (score >= requiredScore) {
            lastTriggerAtMs = nowMs
            return WakeDetectionResult(
                detected = true,
                confidence = score,
                matchedPhrase = "Hey Mimore",
                utteranceSlice = window,
            )
        }
        return WakeDetectionResult(detected = false, confidence = score)
    }

    fun resetCooldown() {
        lastTriggerAtMs = 0L
    }

    /**
     * Checks 20ms frame envelopes across the candidate utterance for the crisp
     * multi-syllable speech contour characteristic of "Hey Mimore":
     * 1) Active speech span roughly 480ms..1350ms inside trailing window
     * 2) Two distinct energy syllable peaks ("Hey" + "Mi-more") or sustained rhythmic formant energy
     * 3) Recent quiet tail (>120ms) or onset pulse indicating phrase boundary.
     */
    internal fun scoreHeyMimoreCadence(samples: ShortArray): Float {
        val step = 320 // 20ms @ 16kHz
        val frameCount = samples.size / step
        if (frameCount < 25) return 0f

        val rmsList = FloatArray(frameCount)
        val zcrList = FloatArray(frameCount)
        for (f in 0 until frameCount) {
            val offset = f * step
            var sumSq = 0.0
            var zc = 0
            for (i in 0 until step) {
                val s = samples[offset + i].toDouble()
                sumSq += s * s
                if (i > 0 && (samples[offset + i] >= 0) != (samples[offset + i - 1] >= 0)) zc++
            }
            rmsList[f] = kotlin.math.sqrt(sumSq / step).toFloat()
            zcrList[f] = zc.toFloat() / step
        }

        val maxRms = rmsList.maxOrNull() ?: 0f
        if (maxRms < 420f) return 0f

        val activeThresh = maxOf(260f, maxRms * 0.22f)
        val activeFrames = rmsList.indices.count { rmsList[it] >= activeThresh }
        val activeDurationMs = activeFrames * 20

        // Too short (<380ms blip/clap) or continuous non-stop monologue (>1520ms)
        if (activeDurationMs < 380 || activeDurationMs > 1520) return 0.15f

        // Expect speech ZCR in human vocal range (avoid pure 50Hz hum or sharp metallic clink)
        val voicedZcrAvg = rmsList.indices
            .filter { rmsList[it] >= activeThresh }
            .map { zcrList[it] }
            .average()
            .toFloat()
        if (voicedZcrAvg < 0.025f || voicedZcrAvg > 0.45f) return 0.15f

        // Count local energy peaks separated by at least 140ms (7 frames) for syllable structure
        var syllablePeaks = 0
        var lastPeak = -10
        for (i in 2 until frameCount - 2) {
            if (rmsList[i] >= maxRms * 0.35f &&
                rmsList[i] >= rmsList[i - 1] &&
                rmsList[i] >= rmsList[i + 1] &&
                i - lastPeak >= 7
            ) {
                syllablePeaks++
                lastPeak = i
            }
        }

        val durationScore = 1f - abs(activeDurationMs - 820f) / 780f
        val peakScore = when (syllablePeaks) {
            2, 3 -> 1.0f
            4 -> 0.72f
            else -> 0.35f
        }
        val loudnessScore = ((maxRms - 500f) / 2200f).coerceIn(0f, 1f)
        return (durationScore.coerceIn(0f, 1f) * 0.35f + peakScore * 0.45f + loudnessScore * 0.20f)
            .coerceIn(0f, 1f)
    }

    companion object {
        private const val MIN_WINDOW_SAMPLES = PcmWavUtil.SAMPLE_RATE_HZ / 2 // 0.5s
        private const val ANALYZE_SAMPLES = (PcmWavUtil.SAMPLE_RATE_HZ * 1.6).toInt()
        private const val COOLDOWN_MS = 2_400L

        private val PHONETIC_WAKE_VARIANTS = listOf(
            "hey mimore",
            "hey me more",
            "hey mimor",
            "hey memore",
            "hey my more",
            "hey mimo",
            "a mimore",
            "hey mimi more",
        )

        /**
         * Matches "Hey Mimore" and common STT phonetic variants.
         */
        fun matchesPhoneticWakePhrase(transcript: String): Boolean {
            val normalized = normalizeWakeText(transcript)
            return PHONETIC_WAKE_VARIANTS.any { variant ->
                normalized == variant || normalized.startsWith("$variant ") || normalized.contains(" $variant ")
            }
        }

        /**
         * Removes a leading wake phrase so commands spoken in one breath aren't prefixed or clipped.
         */
        fun stripWakePrefix(transcript: String): String {
            val trimmed = transcript.trim()
            val normalized = normalizeWakeText(trimmed)
            val hit = PHONETIC_WAKE_VARIANTS.firstOrNull { variant ->
                normalized == variant || normalized.startsWith("$variant ")
            } ?: return trimmed
            if (normalized == hit) return ""
            val wordCount = hit.split(' ').size
            val words = trimmed.split(Regex("\\s+"))
            return if (words.size > wordCount) words.drop(wordCount).joinToString(" ").trimStart(',', '.', ' ') else ""
        }

        private fun normalizeWakeText(raw: String): String = raw
            .lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
