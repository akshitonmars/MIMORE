package com.mimore.app.voice.live

data class BargeInEvaluation(
    val shouldInterrupt: Boolean,
    val isUserSpeaking: Boolean,
    val dynamicThreshold: Float,
)

/**
 * Adaptive acoustic barge-in and speech-activity detector.
 * Distinguishes real user interruptions from speaker echo or ambient noise
 * while minimizing false cutoffs during assistant speech.
 */
class InterruptionManager(
    private val baseSpeechThreshold: Float = 340f,
) {
    private var noiseFloorRms: Float = 150f
    private var consecutiveSpeechFrames: Int = 0
    private var consecutiveBargeInFrames: Int = 0

    fun reset() {
        consecutiveSpeechFrames = 0
        consecutiveBargeInFrames = 0
    }

    fun evaluateFrame(
        micRms: Float,
        isAssistantSpeaking: Boolean,
        playbackRms: Float,
        hasHardwareAec: Boolean,
    ): BargeInEvaluation {
        if (!isAssistantSpeaking) {
            consecutiveBargeInFrames = 0
            val threshold = maxOf(baseSpeechThreshold, noiseFloorRms * 2.15f)
            val speaking = micRms >= threshold
            if (speaking) {
                consecutiveSpeechFrames++
            } else {
                consecutiveSpeechFrames = 0
                noiseFloorRms = (noiseFloorRms * 0.90f + micRms * 0.10f).coerceIn(85f, 620f)
            }
            return BargeInEvaluation(
                shouldInterrupt = false,
                isUserSpeaking = speaking && consecutiveSpeechFrames >= 2,
                dynamicThreshold = threshold,
            )
        }

        // Assistant is actively outputting audio: guard against speaker bleed before triggering barge-in.
        val echoGuardFactor = if (hasHardwareAec) 0.16f else 0.48f
        val minBargeInFloor = if (hasHardwareAec) 520f else 820f
        val requiredFrames = if (hasHardwareAec) 3 else 4
        val threshold = maxOf(minBargeInFloor, noiseFloorRms * 2.45f, playbackRms * echoGuardFactor)

        return if (micRms >= threshold) {
            consecutiveBargeInFrames++
            BargeInEvaluation(
                shouldInterrupt = consecutiveBargeInFrames >= requiredFrames,
                isUserSpeaking = true,
                dynamicThreshold = threshold,
            )
        } else {
            consecutiveBargeInFrames = 0
            BargeInEvaluation(
                shouldInterrupt = false,
                isUserSpeaking = false,
                dynamicThreshold = threshold,
            )
        }
    }
}
