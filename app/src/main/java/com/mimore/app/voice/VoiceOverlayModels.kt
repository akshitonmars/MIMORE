package com.mimore.app.voice

enum class VoiceEarcon {
    WAKE,
    LISTENING_END,
    UNLOCK_NEEDED,
    TASK_DONE,
    STOP_KILL,
}

interface VoiceSpeechGateway {
    suspend fun speak(text: String, forceSpeak: Boolean = false)
    suspend fun speakWithAmplitude(
        text: String,
        forceSpeak: Boolean = false,
        onAmplitude: (Float) -> Unit = {},
    ) {
        speak(text, forceSpeak)
    }
    fun stopSpeaking()
}

interface VoiceEarconGateway {
    fun play(earcon: VoiceEarcon)
}

interface SpeechInputGateway {
    suspend fun captureUtterance(
        postWakePcm: ByteArray? = null,
        onAmplitude: (Float) -> Unit = {},
        onPartialTranscript: (String) -> Unit = {},
    ): SpeechCaptureResult
    fun cancelCapture()
}

sealed interface SpeechCaptureResult {
    data class Transcript(val text: String, val provider: String, val detectedLanguage: String = "en") : SpeechCaptureResult
    data object Empty : SpeechCaptureResult
    data object Cancelled : SpeechCaptureResult
    data class Error(val message: String) : SpeechCaptureResult
}

sealed interface VoiceOverlayState {
    data object Hidden : VoiceOverlayState

    data class Listening(
        val triggerSource: String,
        val isDeviceLocked: Boolean,
        val partialTranscript: String = "",
        val amplitudeNorm: Float = 0.08f,
        val statusLabel: String = "LISTENING",
        val keyboardMode: Boolean = false,
        val isLiveMode: Boolean = false,
        val lastAssistantReply: String = "",
    ) : VoiceOverlayState

    data class Understanding(
        val transcript: String,
        val isDeviceLocked: Boolean,
        val statusLabel: String = "UNDERSTANDING",
    ) : VoiceOverlayState

    data class SpeakingResult(
        val transcript: String,
        val spokenText: String,
        val displayTitle: String,
        val isDeviceLocked: Boolean,
        val isSpeaking: Boolean = true,
        val amplitudeNorm: Float = 0.25f,
        val statusLabel: String = "DONE",
        val isLiveMode: Boolean = false,
    ) : VoiceOverlayState

    data class WaitingUnlock(
        val goal: String,
        val targetApp: String?,
        val spokenPrompt: String,
        val statusLabel: String = "UNLOCK TO CONTINUE",
    ) : VoiceOverlayState

    data class RunningTask(
        val goal: String,
        val step: Int,
        val maxSteps: Int,
        val statusLabel: String,
        val collapseToHud: Boolean = true,
    ) : VoiceOverlayState

    data class Error(
        val message: String,
        val isDeviceLocked: Boolean,
        val statusLabel: String = "STOPPED",
    ) : VoiceOverlayState
}
