package com.mimore.app.voice.input

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.mimore.app.brain.BackendProvider
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.voice.SpeechCaptureResult
import com.mimore.app.voice.SpeechInputGateway
import com.mimore.app.voice.audio.PcmWavUtil
import com.mimore.app.voice.audio.VadDecision
import com.mimore.app.voice.audio.VadEndpointTracker
import com.mimore.app.voice.wake.MicPipelineState
import com.mimore.app.voice.wake.MicSessionCoordinator
import com.mimore.app.voice.wake.WakeWordDetector
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Captures 16kHz mono PCM audio using Silero/energy VAD endpointing (~1.1s trailing silence,
 * max 15s), preserves continuous post-wake speech, encodes WAV, transcribes via backend
 * Groq Whisper -> Gemini fallback, and falls back gracefully to Android SpeechRecognizer offline.
 */
@Singleton
class SpeechCaptureManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val configSource: BackendConfigSource,
    private val backendProvider: BackendProvider,
    private val micCoordinator: MicSessionCoordinator,
) : SpeechInputGateway {

    @Volatile
    private var cancelled: Boolean = false

    @Volatile
    private var activeOfflineRecognizer: SpeechRecognizer? = null

    override suspend fun captureUtterance(
        postWakePcm: ByteArray?,
        onAmplitude: (Float) -> Unit,
        onPartialTranscript: (String) -> Unit,
    ): SpeechCaptureResult {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return SpeechCaptureResult.Error("Microphone permission is needed for voice commands.")
        }

        cancelled = false
        val prefs = configSource.currentConfig()
        val languageHint = prefs.voiceLanguageStyle.sttHint

        // Exclusive mic handoff: forces wake AudioRecord release + 100ms AudioFlinger settle gap.
        micCoordinator.acquireCommandMic()
        return try {
            val recorded = recordWithVadEndpoint(postWakePcm) { norm ->
                micCoordinator.updateLiveRms(norm)
                onAmplitude(norm)
            }
            if (cancelled) {
                return SpeechCaptureResult.Cancelled
            }
            val pcmBytes = recorded.pcmBytes
            if (!recorded.speechDetected || pcmBytes.size < MIN_VALID_PCM_BYTES) {
                return SpeechCaptureResult.Empty
            }

            micCoordinator.markState(MicPipelineState.PROCESSING)
            val wavBytes = PcmWavUtil.encodePcm16MonoToWav(pcmBytes, PcmWavUtil.SAMPLE_RATE_HZ)
            val cloudStt = backendProvider.transcribeAudio(
                wavBytes = wavBytes,
                languageHint = languageHint,
                mimeType = "audio/wav",
                filename = "command.wav",
            )
            if (cloudStt.isSuccess) {
                val stt = cloudStt.getOrThrow()
                val clean = WakeWordDetector.stripWakePrefix(stt.text.trim())
                if (clean.isNotEmpty()) {
                    return SpeechCaptureResult.Transcript(
                        text = clean,
                        provider = stt.provider.ifBlank { "groq" },
                        detectedLanguage = stt.detectedLanguage,
                    )
                }
            }

            // Offline / backend failure fallback via Android SpeechRecognizer (retries transient busy/audio errors once).
            if (!cancelled && SpeechRecognizer.isRecognitionAvailable(context)) {
                onPartialTranscript("Offline speech check…")
                var offlineText = tryOfflineSpeechRecognizer(languageHint, onAmplitude)
                if (offlineText == null && !cancelled) {
                    delay(200L)
                    offlineText = tryOfflineSpeechRecognizer(languageHint, onAmplitude)
                }
                if (!offlineText.isNullOrBlank()) {
                    val cleanOffline = WakeWordDetector.stripWakePrefix(offlineText.trim())
                    if (cleanOffline.isNotEmpty()) {
                        return SpeechCaptureResult.Transcript(
                            text = cleanOffline,
                            provider = "android-offline",
                            detectedLanguage = languageHint,
                        )
                    }
                }
            }

            val errMsg = cloudStt.exceptionOrNull()?.message
            if (!errMsg.isNullOrBlank()) {
                SpeechCaptureResult.Error(errMsg)
            } else {
                SpeechCaptureResult.Empty
            }
        } finally {
            micCoordinator.releaseCommandMic()
        }
    }

    override fun cancelCapture() {
        cancelled = true
        runCatching {
            activeOfflineRecognizer?.cancel()
            activeOfflineRecognizer?.destroy()
        }
        activeOfflineRecognizer = null
    }

    @SuppressLint("MissingPermission")
    private suspend fun recordWithVadEndpoint(
        postWakePcm: ByteArray?,
        onAmplitude: (Float) -> Unit,
    ): RecordedAudioResult = withContext(Dispatchers.IO) {
        val sampleRate = PcmWavUtil.SAMPLE_RATE_HZ
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(sampleRate / 2)

        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2,
        )

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            return@withContext RecordedAudioResult(ByteArray(0), speechDetected = false)
        }

        val frameSamples = 640 // 40ms at 16kHz
        val frameMs = 40L
        val shortBuf = ShortArray(frameSamples)
        val pcmStream = ByteArrayOutputStream(32_000)
        val hasPrebufferedSpeech = postWakePcm != null && postWakePcm.size >= 1600
        if (postWakePcm != null && postWakePcm.isNotEmpty()) {
            pcmStream.write(postWakePcm)
        }

        val tracker = VadEndpointTracker(
            trailingSilenceStopMs = 1100L,
            preSpeechTimeoutMs = 4500L,
            maxCaptureMs = 15_000L,
            initiallyHasSpeech = hasPrebufferedSpeech,
        )

        try {
            record.startRecording()
            while (coroutineContext.isActive && !cancelled) {
                val read = record.read(shortBuf, 0, frameSamples)
                if (read <= 0) break

                val (rms, norm) = PcmWavUtil.computeRmsAndNorm(shortBuf, read)
                onAmplitude(norm)
                pcmStream.write(PcmWavUtil.shortsToLittleEndianBytes(shortBuf, read))

                val decision = tracker.onFrame(rms, frameMs)
                if (decision != VadDecision.CONTINUE) {
                    break
                }
            }
        } finally {
            runCatching {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    record.stop()
                }
            }
            runCatching { record.release() }
        }

        RecordedAudioResult(
            pcmBytes = pcmStream.toByteArray(),
            speechDetected = tracker.hasDetectedSpeech,
        )
    }

    private suspend fun tryOfflineSpeechRecognizer(
        languageHint: String,
        onAmplitude: (Float) -> Unit,
    ): String? {
        return withTimeoutOrNull(8_000L) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
                    activeOfflineRecognizer = recognizer

                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                        val localeTag = when (languageHint) {
                            "hi" -> "hi-IN"
                            "hinglish" -> "en-IN"
                            else -> "en-IN"
                        }
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                    }

                    recognizer.setRecognitionListener(
                        object : RecognitionListener {
                            override fun onReadyForSpeech(params: Bundle?) = Unit
                            override fun onBeginningOfSpeech() = Unit
                            override fun onRmsChanged(rmsdB: Float) {
                                // Map Android rmsdB (-2..10 dB typical) to smooth 0f..1f for orb feedback.
                                val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                                micCoordinator.updateLiveRms(norm)
                                onAmplitude(norm)
                            }
                            override fun onBufferReceived(buffer: ByteArray?) = Unit
                            override fun onEndOfSpeech() = Unit
                            override fun onEvent(eventType: Int, params: Bundle?) = Unit
                            override fun onPartialResults(partialResults: Bundle?) = Unit

                            override fun onError(error: Int) {
                                activeOfflineRecognizer = null
                                runCatching { recognizer.destroy() }
                                if (cont.isActive) cont.resume(null)
                            }

                            override fun onResults(results: Bundle?) {
                                val text = results
                                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                    ?.firstOrNull()
                                activeOfflineRecognizer = null
                                runCatching { recognizer.destroy() }
                                if (cont.isActive) cont.resume(text)
                            }
                        },
                    )

                    cont.invokeOnCancellation {
                        activeOfflineRecognizer = null
                        runCatching {
                            recognizer.cancel()
                            recognizer.destroy()
                        }
                    }

                    recognizer.startListening(intent)
                }
            }
        }
    }

    private data class RecordedAudioResult(
        val pcmBytes: ByteArray,
        val speechDetected: Boolean,
    )

    companion object {
        // 160ms of 16kHz 16-bit mono PCM (~5.1KB) minimum to treat as real utterance
        private const val MIN_VALID_PCM_BYTES = 5_120
    }
}
