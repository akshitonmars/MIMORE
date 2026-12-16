package com.mimore.app.voice.output

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.mimore.app.brain.BackendProvider
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.data.prefs.VoiceLanguageStyle
import com.mimore.app.data.prefs.VoicePersona
import com.mimore.app.data.prefs.VoiceProfile
import com.mimore.app.voice.VoiceSpeechGateway
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

interface LocalTtsEngine {
    fun isModelReady(): Boolean
    suspend fun speak(text: String, profile: VoiceProfile, speechRate: Float): Boolean
    fun stop()
}

@Singleton
class NoOpLocalTtsEngine @Inject constructor() : LocalTtsEngine {
    override fun isModelReady(): Boolean = false
    override suspend fun speak(text: String, profile: VoiceProfile, speechRate: Float): Boolean = false
    override fun stop() = Unit
}

/**
 * Swappable speech synthesis coordinator:
 * 1) Local Sherpa-ONNX Kokoro/Piper neural TTS (when downloaded)
 * 2) Optional Backend Cloud Neural TTS (/v1/voice/speak when enabled)
 * 3) Clean Android system neural TextToSpeech fallback
 * Properly ducks media audio using AudioFocus and supports instant barge-in cancellation.
 */
@Singleton
class VoiceOutputEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val configSource: BackendConfigSource,
    private val backendProvider: BackendProvider,
    private val localTtsEngine: LocalTtsEngine,
) : VoiceSpeechGateway {

    private val audioManager: AudioManager?
        get() = context.getSystemService(AudioManager::class.java)

    private val speakMutex = Mutex()
    private val ttsInitDeferred = CompletableDeferred<Boolean>()
    private var tts: TextToSpeech? = null

    @Volatile
    private var activeMediaPlayer: MediaPlayer? = null

    @Volatile
    private var activeFocusRequest: AudioFocusRequest? = null

    @Volatile
    private var speechCancelled: Boolean = false

    init {
        initAndroidTts()
    }

    private fun initAndroidTts() {
        runCatching {
            var instance: TextToSpeech? = null
            instance = TextToSpeech(context) { status ->
                tts = if (status == TextToSpeech.SUCCESS) instance else null
                if (!ttsInitDeferred.isCompleted) {
                    ttsInitDeferred.complete(status == TextToSpeech.SUCCESS)
                }
            }
        }.onFailure {
            if (!ttsInitDeferred.isCompleted) {
                ttsInitDeferred.complete(false)
            }
        }
    }

    override suspend fun speak(text: String, forceSpeak: Boolean) {
        val clean = sanitizeForSpeech(text)
        if (clean.isEmpty()) return

        val prefs = configSource.currentConfig()
        if (prefs.voicePersona == VoicePersona.QUIET_MODE && !forceSpeak) {
            return
        }

        speakMutex.withLock {
            speechCancelled = false
            stopActivePlayersOnly()
            requestDuckingFocus()

            try {
                if (speechCancelled) return

                if (localTtsEngine.isModelReady()) {
                    val spokeLocal = runCatching {
                        localTtsEngine.speak(clean, prefs.voiceProfile, prefs.speechRate)
                    }.getOrDefault(false)
                    if (spokeLocal || speechCancelled) return
                }

                if (prefs.cloudTtsEnabled && !speechCancelled) {
                    val cloudAudio = backendProvider.synthesizeCloudSpeech(
                        text = clean,
                        voiceProfile = prefs.voiceProfile.wireValue,
                        speechRate = prefs.speechRate,
                    ).getOrNull()

                    if (cloudAudio != null && cloudAudio.isNotEmpty() && !speechCancelled) {
                        val played = playAudioBytes(cloudAudio)
                        if (played || speechCancelled) return
                    }
                }

                if (!speechCancelled) {
                    speakWithAndroidTts(
                        text = clean,
                        profile = prefs.voiceProfile,
                        languageStyle = prefs.voiceLanguageStyle,
                        speechRate = prefs.speechRate,
                    )
                }
            } finally {
                abandonDuckingFocus()
            }
        }
    }

    suspend fun previewVoice() {
        speak("Hey, I'm Mimore — ready when you are.", forceSpeak = true)
    }

    override fun stopSpeaking() {
        speechCancelled = true
        stopActivePlayersOnly()
        abandonDuckingFocus()
    }

    private fun stopActivePlayersOnly() {
        runCatching { localTtsEngine.stop() }
        runCatching {
            activeMediaPlayer?.let { mp ->
                if (mp.isPlaying) mp.stop()
                mp.release()
            }
        }
        activeMediaPlayer = null
        runCatching { tts?.stop() }
    }

    private suspend fun playAudioBytes(bytes: ByteArray): Boolean = withContext(Dispatchers.IO) {
        val tempFile = File(context.cacheDir, "tts_${UUID.randomUUID()}.mp3")
        return@withContext try {
            tempFile.writeBytes(bytes)
            withTimeoutOrNull(30_000L) {
                suspendCancellableCoroutine { cont ->
                    val mp = MediaPlayer().apply {
                        setAudioAttributes(assistantAudioAttributes())
                        setDataSource(tempFile.absolutePath)
                        setOnCompletionListener { player ->
                            activeMediaPlayer = null
                            runCatching { player.release() }
                            if (cont.isActive) cont.resume(true)
                        }
                        setOnErrorListener { player, _, _ ->
                            activeMediaPlayer = null
                            runCatching { player.release() }
                            if (cont.isActive) cont.resume(false)
                            true
                        }
                        prepare()
                        activeMediaPlayer = this
                        start()
                    }
                    cont.invokeOnCancellation {
                        activeMediaPlayer = null
                        runCatching {
                            if (mp.isPlaying) mp.stop()
                            mp.release()
                        }
                    }
                }
            } == true
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    private suspend fun speakWithAndroidTts(
        text: String,
        profile: VoiceProfile,
        languageStyle: VoiceLanguageStyle,
        speechRate: Float,
    ) {
        val ready = withTimeoutOrNull(2_500L) { ttsInitDeferred.await() } == true
        val engine = tts
        if (!ready || engine == null) return

        val desiredLocale = when {
            languageStyle == VoiceLanguageStyle.HINDI -> Locale("hi", "IN")
            profile == VoiceProfile.CRISP_NEUTRAL -> Locale.US
            else -> Locale("en", "IN")
        }

        withContext(Dispatchers.Main) {
            runCatching {
                engine.setAudioAttributes(assistantAudioAttributes())
                engine.language = desiredLocale
                engine.setSpeechRate(speechRate.coerceIn(0.85f, 1.35f))
                engine.setPitch(
                    when (profile) {
                        VoiceProfile.WARM_MALE -> 0.94f
                        VoiceProfile.CALM_FEMALE -> 1.02f
                        else -> 1.0f
                    },
                )
                pickBestVoice(engine, desiredLocale, profile)?.let { chosen ->
                    engine.voice = chosen
                }
            }
        }

        val utteranceId = "mimore_${UUID.randomUUID()}"
        withTimeoutOrNull(25_000L) {
            suspendCancellableCoroutine { cont ->
                engine.setOnUtteranceProgressListener(
                    object : UtteranceProgressListener() {
                        override fun onStart(id: String?) = Unit
                        override fun onDone(id: String?) {
                            if (id == utteranceId && cont.isActive) cont.resume(Unit)
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(id: String?) {
                            if (id == utteranceId && cont.isActive) cont.resume(Unit)
                        }
                        override fun onError(id: String?, errorCode: Int) {
                            if (id == utteranceId && cont.isActive) cont.resume(Unit)
                        }
                        override fun onStop(id: String?, interrupted: Boolean) {
                            if (id == utteranceId && cont.isActive) cont.resume(Unit)
                        }
                    },
                )
                cont.invokeOnCancellation {
                    runCatching { engine.stop() }
                }
                val params = Bundle()
                engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
            }
        }
    }

    private fun pickBestVoice(engine: TextToSpeech, desiredLocale: Locale, profile: VoiceProfile): Voice? {
        val voices = runCatching { engine.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        if (voices.isEmpty()) return null

        val langMatches = voices.filter { v ->
            v.locale.language.equals(desiredLocale.language, ignoreCase = true)
        }.ifEmpty {
            voices.filter { it.locale.language.equals("en", ignoreCase = true) }
        }
        if (langMatches.isEmpty()) return null

        val preferMale = profile == VoiceProfile.WARM_MALE
        return langMatches.maxByOrNull { v ->
            var score = 0
            if (v.locale.country.equals(desiredLocale.country, ignoreCase = true)) score += 30
            if (!v.isNetworkConnectionRequired) score += 20
            if (v.quality >= Voice.QUALITY_HIGH) score += 15
            val nameLower = v.name.lowercase()
            if (nameLower.contains("network").not() && (nameLower.contains("local") || nameLower.contains("multi"))) score += 10
            val looksMale = nameLower.contains("male") || nameLower.endsWith("-x-iom") || nameLower.contains("iom") || nameLower.contains("iod")
            val looksFemale = nameLower.contains("female") || nameLower.contains("iob") || nameLower.contains("iol")
            if (preferMale && looksMale) score += 18
            if (!preferMale && looksFemale) score += 12
            score
        }
    }

    private fun requestDuckingFocus() {
        val am = audioManager ?: return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(assistantAudioAttributes())
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    stopSpeaking()
                }
            }
            .build()
        activeFocusRequest = req
        runCatching { am.requestAudioFocus(req) }
    }

    private fun abandonDuckingFocus() {
        val am = audioManager ?: return
        val req = activeFocusRequest ?: return
        activeFocusRequest = null
        runCatching { am.abandonAudioFocusRequest(req) }
    }

    private fun assistantAudioAttributes(): AudioAttributes {
        return AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
    }

    companion object {
        internal fun sanitizeForSpeech(raw: String): String {
            return raw
                .replace(Regex("""https?://\S+"""), "")
                .replace(Regex("""[*_`~#>\[\]]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }
    }
}
