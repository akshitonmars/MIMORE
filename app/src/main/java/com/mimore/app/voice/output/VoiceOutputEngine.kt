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
import com.mimore.app.brain.StreamingSpeechResponse
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.data.prefs.VoiceLanguageStyle
import com.mimore.app.data.prefs.VoicePersona
import com.mimore.app.data.prefs.VoiceProfile
import com.mimore.app.data.prefs.VoiceProviderPreference
import com.mimore.app.voice.VoiceSpeechGateway
import com.mimore.app.voice.VoiceTelemetryTracker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * Streaming neural speech synthesis coordinator:
 * 1) Real-time progressive PCM streaming (/v1/voice/speak?stream=1) -> AudioTrack (Gemini 3.8 TTS, ElevenLabs, Cartesia, OpenAI, Sarvam)
 * 2) Optional Local Sherpa-ONNX neural TTS (when model assets are installed)
 * 3) Clean Android system TextToSpeech fallback when offline/unavailable or DEVICE_TTS selected.
 * Includes duplicate-speech suppression, sentence-level pipelining, TTFA telemetry, and instant barge-in stop.
 */
@Singleton
class VoiceOutputEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val configSource: BackendConfigSource,
    private val backendProvider: BackendProvider,
    private val localTtsEngine: LocalTtsEngine,
    private val streamingPlayer: StreamingAudioPlayer,
    private val telemetry: VoiceTelemetryTracker,
) : VoiceSpeechGateway {

    private val audioManager: AudioManager?
        get() = context.getSystemService(AudioManager::class.java)

    private val speakMutex = Mutex()
    private val ttsInitDeferred = CompletableDeferred<Boolean>()
    private var tts: TextToSpeech? = null

    @Volatile
    private var activeMediaPlayer: MediaPlayer? = null

    @Volatile
    private var activeStreamCancel: (() -> Unit)? = null

    @Volatile
    private var activeFocusRequest: AudioFocusRequest? = null

    @Volatile
    private var speechCancelled: Boolean = false

    @Volatile
    private var lastSpokenNormalized: String = ""

    @Volatile
    private var lastSpokenTimestampMs: Long = 0L

    private val _previewingProfile = MutableStateFlow<VoiceProfile?>(null)
    val previewingProfile: StateFlow<VoiceProfile?> = _previewingProfile.asStateFlow()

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
        speakWithAmplitude(text = text, forceSpeak = forceSpeak, onAmplitude = {})
    }

    override suspend fun speakWithAmplitude(
        text: String,
        forceSpeak: Boolean,
        onAmplitude: (Float) -> Unit,
    ) {
        speakInternal(
            text = text,
            forceSpeak = forceSpeak,
            overrideProfile = null,
            onAmplitude = onAmplitude,
        )
    }

    private suspend fun speakInternal(
        text: String,
        forceSpeak: Boolean,
        overrideProfile: VoiceProfile?,
        onAmplitude: (Float) -> Unit,
    ) {
        val clean = formatForNaturalSpeech(text)
        if (clean.isEmpty()) return

        val prefs = configSource.currentConfig()
        val effectiveProfile = overrideProfile ?: prefs.voiceProfile
        if (prefs.voicePersona == VoicePersona.QUIET_MODE && !forceSpeak) {
            return
        }

        val now = System.currentTimeMillis()
        val dedupeKey = "${effectiveProfile.wireValue}:${clean.lowercase()}"
        if (!forceSpeak && dedupeKey == lastSpokenNormalized && now - lastSpokenTimestampMs < DUPLICATE_WINDOW_MS) {
            return
        }
        lastSpokenNormalized = dedupeKey
        lastSpokenTimestampMs = now

        speakMutex.withLock {
            speechCancelled = false
            stopActivePlayersOnly()

            try {
                if (speechCancelled) return

                val useCloud = prefs.cloudTtsEnabled &&
                    prefs.voiceProvider != VoiceProviderPreference.DEVICE_TTS &&
                    prefs.hasBackendUrl

                if (useCloud && !speechCancelled) {
                    val streamed = speakStreamingCloud(
                        text = clean,
                        voiceProfile = effectiveProfile,
                        voicePersona = prefs.voicePersona,
                        languageStyle = prefs.voiceLanguageStyle,
                        speechRate = prefs.speechRate,
                        providerWire = prefs.voiceProvider.ttsProviderWire(),
                        onAmplitude = onAmplitude,
                    )
                    if (streamed || speechCancelled) return
                }

                if (localTtsEngine.isModelReady() && !speechCancelled) {
                    requestDuckingFocus()
                    val spokeLocal = runCatching {
                        localTtsEngine.speak(clean, effectiveProfile, prefs.speechRate)
                    }.getOrDefault(false)
                    abandonDuckingFocus()
                    if (spokeLocal || speechCancelled) return
                }

                if (!speechCancelled) {
                    telemetry.recordFallback(
                        fallbackProvider = "android_tts",
                        reason = if (useCloud) "Cloud streaming unavailable" else "Device TTS selected",
                    )
                    requestDuckingFocus()
                    speakWithAndroidTts(
                        text = clean,
                        profile = effectiveProfile,
                        languageStyle = prefs.voiceLanguageStyle,
                        speechRate = prefs.speechRate,
                    )
                    abandonDuckingFocus()
                }
            } finally {
                activeStreamCancel = null
                abandonDuckingFocus()
            }
        }
    }

    suspend fun previewVoice(profile: VoiceProfile = configSource.currentConfig().voiceProfile) {
        if (_previewingProfile.value == profile) {
            stopSpeaking()
            return
        }
        if (_previewingProfile.value != null) {
            stopSpeaking()
        }
        _previewingProfile.value = profile
        try {
            speakInternal(
                text = profile.sampleLine,
                forceSpeak = true,
                overrideProfile = profile,
                onAmplitude = {},
            )
        } finally {
            if (_previewingProfile.value == profile) {
                _previewingProfile.value = null
            }
        }
    }

    override fun stopSpeaking() {
        speechCancelled = true
        _previewingProfile.value = null
        stopActivePlayersOnly()
        abandonDuckingFocus()
    }

    private fun stopActivePlayersOnly() {
        runCatching { activeStreamCancel?.invoke() }
        activeStreamCancel = null
        runCatching { streamingPlayer.stopImmediate() }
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

    private suspend fun speakStreamingCloud(
        text: String,
        voiceProfile: VoiceProfile,
        voicePersona: VoicePersona,
        languageStyle: VoiceLanguageStyle,
        speechRate: Float,
        providerWire: String,
        onAmplitude: (Float) -> Unit,
    ): Boolean = coroutineScope {
        val segments = splitForProgressiveStreaming(text)
        var anyAudioPlayed = false
        val startedOverallMs = System.currentTimeMillis()
        var recordedTtfa = false

        var prefetchedNext = async(Dispatchers.IO) {
            backendProvider.openCloudSpeechStream(
                text = segments.first(),
                voiceProfile = voiceProfile.wireValue,
                speechRate = speechRate,
                languageStyle = languageStyle.wireValue,
                voicePersona = voicePersona.wireValue,
                voiceProvider = providerWire,
            )
        }

        for (index in segments.indices) {
            if (speechCancelled) {
                prefetchedNext.cancel()
                break
            }

            val currentResult = prefetchedNext.await()
            if (index + 1 < segments.size && !speechCancelled) {
                val nextSentence = segments[index + 1]
                prefetchedNext = async(Dispatchers.IO) {
                    backendProvider.openCloudSpeechStream(
                        text = nextSentence,
                        voiceProfile = voiceProfile.wireValue,
                        speechRate = speechRate,
                        languageStyle = languageStyle.wireValue,
                        voicePersona = voicePersona.wireValue,
                        voiceProvider = providerWire,
                    )
                }
            }

            val streamResp = currentResult.getOrNull()
            if (streamResp == null) {
                if (!anyAudioPlayed) {
                    val reason = currentResult.exceptionOrNull()?.message ?: "Stream open failed"
                    telemetry.recordError(reason)
                    return@coroutineScope false
                }
                continue
            }

            val playedChunk = playStreamingResponse(
                response = streamResp,
                onAmplitude = onAmplitude,
                onFirstByte = {
                    if (!recordedTtfa) {
                        recordedTtfa = true
                        telemetry.recordTtfa(
                            provider = streamResp.voiceProvider,
                            ttfaMs = System.currentTimeMillis() - startedOverallMs,
                        )
                    }
                },
            )
            if (playedChunk) {
                anyAudioPlayed = true
            } else if (!anyAudioPlayed) {
                return@coroutineScope false
            }
        }

        if (anyAudioPlayed && !speechCancelled) {
            streamingPlayer.waitForDrain()
        }
        streamingPlayer.releaseSession()
        anyAudioPlayed
    }

    private suspend fun playStreamingResponse(
        response: StreamingSpeechResponse,
        onAmplitude: (Float) -> Unit,
        onFirstByte: () -> Unit,
    ): Boolean = withContext(Dispatchers.IO) {
        activeStreamCancel = response.cancelAndClose
        if (response.contentType.contains("mpeg", ignoreCase = true) ||
            response.contentType.contains("mp3", ignoreCase = true)
        ) {
            val allBytes = runCatching { response.stream.use { it.readBytes() } }.getOrNull()
            activeStreamCancel = null
            if (allBytes == null || allBytes.isEmpty() || speechCancelled) return@withContext false
            onFirstByte()
            requestDuckingFocus()
            val ok = playAudioBytes(allBytes)
            abandonDuckingFocus()
            return@withContext ok
        }

        val started = streamingPlayer.startSession(
            sampleRateHz = response.sampleRateHz,
            onAmplitude = onAmplitude,
            onAudioFocusLost = { stopSpeaking() },
        )
        if (!started) {
            runCatching { response.cancelAndClose() }
            activeStreamCancel = null
            return@withContext false
        }

        var gotFirst = false
        var residual: Byte? = null
        val buffer = ByteArray(STREAM_CHUNK_BYTES)

        return@withContext try {
            response.stream.use { input ->
                while (!speechCancelled) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    if (!gotFirst) {
                        gotFirst = true
                        onFirstByte()
                    }
                    val (pcmAligned, nextRes) = StreamingAudioPlayer.alignEvenPcmChunk(buffer, read, residual)
                    residual = nextRes
                    if (pcmAligned.isNotEmpty() && !streamingPlayer.writePcm(pcmAligned)) {
                        break
                    }
                }
            }
            gotFirst
        } catch (_: Throwable) {
            gotFirst
        } finally {
            runCatching { response.cancelAndClose() }
            activeStreamCancel = null
        }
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
            profile == VoiceProfile.SAGE -> Locale.US
            else -> Locale("en", "IN")
        }

        withContext(Dispatchers.Main) {
            runCatching {
                engine.setAudioAttributes(assistantAudioAttributes())
                engine.language = desiredLocale
                engine.setSpeechRate(speechRate.coerceIn(0.85f, 1.35f))
                engine.setPitch(
                    when (profile) {
                        VoiceProfile.ROHAN, VoiceProfile.KIAN -> 0.94f
                        VoiceProfile.ARIA, VoiceProfile.MEERA -> 1.02f
                        VoiceProfile.NOOR -> 0.98f
                        VoiceProfile.SAGE -> 1.0f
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

        val preferMale = profile == VoiceProfile.ROHAN || profile == VoiceProfile.KIAN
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

    private fun assistantAudioAttributes(): AudioAttributes = StreamingAudioPlayer.assistantAudioAttributes()

    companion object {
        private const val STREAM_CHUNK_BYTES = 2_048
        private const val DUPLICATE_WINDOW_MS = 1_800L
        private const val MAX_SINGLE_STREAM_CHARS = 220

        private fun VoiceProviderPreference.ttsProviderWire(): String = when (this) {
            VoiceProviderPreference.GEMINI_LIVE -> "gemini_tts"
            VoiceProviderPreference.OPENAI_REALTIME -> "openai"
            VoiceProviderPreference.ELEVENLABS -> "elevenlabs"
            VoiceProviderPreference.CARTESIA -> "cartesia"
            VoiceProviderPreference.SARVAM -> "sarvam"
            else -> "auto"
        }

        internal fun sanitizeForSpeech(raw: String): String {
            return raw
                .replace(Regex("""https?://\S+"""), "")
                .replace(Regex("""[*_`~#>\[\]]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        internal fun formatForNaturalSpeech(raw: String): String {
            return sanitizeForSpeech(raw)
                .replace(Regex("""₹\s*(\d+(?:,\d+)*(?:\.\d+)?)"""), "$1 rupees")
                .replace(Regex("""\bRs\.?\s*(\d+(?:,\d+)*(?:\.\d+)?)""", RegexOption.IGNORE_CASE), "$1 rupees")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        internal fun splitForProgressiveStreaming(text: String, maxChars: Int = MAX_SINGLE_STREAM_CHARS): List<String> {
            val clean = text.trim()
            if (clean.length <= maxChars) return listOf(clean)

            val sentences = clean.split(Regex("""(?<=[.!?])\s+""")).filter { it.isNotBlank() }
            if (sentences.size <= 1) return listOf(clean)

            val grouped = mutableListOf<String>()
            val current = StringBuilder()
            for (s in sentences) {
                if (current.isEmpty()) {
                    current.append(s)
                } else if (current.length + 1 + s.length <= maxChars) {
                    current.append(' ').append(s)
                } else {
                    grouped += current.toString()
                    current.clear()
                    current.append(s)
                }
            }
            if (current.isNotEmpty()) {
                grouped += current.toString()
            }
            return grouped.ifEmpty { listOf(clean) }
        }
    }
}
