package com.mimore.app.voice

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NoOpVoiceSpeechGateway @Inject constructor() : VoiceSpeechGateway {
    override suspend fun speak(text: String, forceSpeak: Boolean) = Unit
    override fun stopSpeaking() = Unit
}

@Singleton
class NoOpVoiceEarconGateway @Inject constructor() : VoiceEarconGateway {
    override fun play(earcon: VoiceEarcon) = Unit
}

@Singleton
class NoOpSpeechInputGateway @Inject constructor() : SpeechInputGateway {
    override suspend fun captureUtterance(
        postWakePcm: ByteArray?,
        onAmplitude: (Float) -> Unit,
        onPartialTranscript: (String) -> Unit,
    ): SpeechCaptureResult = SpeechCaptureResult.Empty

    override fun cancelCapture() = Unit
}
