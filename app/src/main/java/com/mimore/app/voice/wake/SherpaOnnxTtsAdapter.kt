package com.mimore.app.voice.wake

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.mimore.app.data.prefs.VoiceProfile
import com.mimore.app.voice.output.LocalTtsEngine
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local neural TTS engine hook backed by VoiceModelManager's Kokoro/Piper ONNX pack.
 * Returns false gracefully when no local TTS model pack is downloaded yet so
 * VoiceOutputEngine falls back automatically to Android's neural TextToSpeech.
 */
@Singleton
class SherpaOnnxTtsAdapter @Inject constructor(
    private val modelManager: VoiceModelManager,
) : LocalTtsEngine {

    private var ttsSession: OrtSession? = null

    override fun isModelReady(): Boolean {
        val file = modelManager.modelFileFor(VoiceModelPack.KOKORO_TTS)
        return file.exists() && file.length() > 1_000_000L
    }

    override suspend fun speak(text: String, profile: VoiceProfile, speechRate: Float): Boolean {
        // Kokoro v1.0 ONNX requires matching phonemizer/voices binary alongside the .onnx graph;
        // until those full companion assets are extracted in mimore_models/, delegate cleanly to Android neural TTS.
        if (!isModelReady()) return false
        runCatching {
            if (ttsSession == null) {
                val file = modelManager.modelFileFor(VoiceModelPack.KOKORO_TTS)
                ttsSession = OrtEnvironment.getEnvironment().createSession(file.absolutePath)
            }
        }
        return false
    }

    override fun stop() = Unit
}
