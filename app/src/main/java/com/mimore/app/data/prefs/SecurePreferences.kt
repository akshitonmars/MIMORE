package com.mimore.app.data.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.mimore.app.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

enum class VoicePersona(val wireValue: String, val label: String, val subtitle: String) {
    SHARP_BRIEF("sharp_brief", "Sharp & Brief", "Max 12 words, fast and direct"),
    WARM_FRIEND("warm_friend", "Warm Friend", "Calm, plain-spoken phone companion"),
    QUIET_MODE("quiet_mode", "Quiet Mode", "Visual HUD only unless asked"),
    ;

    companion object {
        fun fromWire(value: String?): VoicePersona =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: WARM_FRIEND
    }
}

enum class VoiceLanguageStyle(val wireValue: String, val sttHint: String, val label: String) {
    ENGLISH("english", "en", "English"),
    HINDI("hindi", "hi", "Hindi"),
    HINGLISH("hinglish", "hinglish", "Hinglish Auto"),
    ;

    companion object {
        fun fromWire(value: String?): VoiceLanguageStyle =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: ENGLISH
    }
}

enum class VoiceProfile(val wireValue: String, val label: String, val localeTag: String) {
    CALM_FEMALE("calm_female", "Calm Female", "en-IN"),
    WARM_MALE("warm_male", "Warm Male", "en-IN"),
    CRISP_NEUTRAL("crisp_neutral", "Crisp Neutral", "en-US"),
    INDIAN_ENGLISH("indian_english", "Indian English", "en-IN"),
    ;

    companion object {
        fun fromWire(value: String?): VoiceProfile =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: CALM_FEMALE
    }
}

enum class WakeWordMode(val wireValue: String, val label: String) {
    ALWAYS_ON("always_on", "Always on (incl. lock screen)"),
    SCREEN_ON_ONLY("screen_on", "Only when screen is on"),
    CHARGING_ONLY("charging", "Only while charging"),
    OFF("off", "Off (Shortcut button only)"),
    ;

    companion object {
        fun fromWire(value: String?): WakeWordMode =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: SCREEN_ON_ONLY
    }
}

enum class VoiceMatchStrictness(val wireValue: String, val threshold: Float, val label: String) {
    STRICT("strict", 0.72f, "Strict"),
    BALANCED("balanced", 0.62f, "Balanced"),
    RELAXED("relaxed", 0.52f, "Relaxed"),
    ;

    companion object {
        fun fromWire(value: String?): VoiceMatchStrictness =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: BALANCED
    }
}

data class AppPreferencesState(
    val backendBaseUrl: String = BuildConfig.MIMORE_BACKEND_URL,
    val clientAccessToken: String = "",
    val useLocalEdgeStub: Boolean = false,
    val allowLibraryCapture: Boolean = true,
    val allowCaptureComparisons: Boolean = true,
    val allowCaptureFacts: Boolean = true,
    val askBeforeSavingToLibrary: Boolean = false,
    val maxStepsCap: Int = 15,
    val strictLevel3Confirm: Boolean = true,
    val voicePersona: VoicePersona = VoicePersona.WARM_FRIEND,
    val voiceLanguageStyle: VoiceLanguageStyle = VoiceLanguageStyle.ENGLISH,
    val voiceProfile: VoiceProfile = VoiceProfile.CALM_FEMALE,
    val speechRate: Float = 1.0f,
    val earconsEnabled: Boolean = true,
    val cloudTtsEnabled: Boolean = false,
    val wakeWordMode: WakeWordMode = WakeWordMode.OFF,
    val wakeSensitivity: Float = 0.62f,
    val voiceMatchEnabled: Boolean = true,
    val voiceMatchStrictness: VoiceMatchStrictness = VoiceMatchStrictness.BALANCED,
    val proximityPocketGuard: Boolean = true,
    val hasVoiceprint: Boolean = false,
    val voiceOnboardingCompleted: Boolean = false,
) {
    val hasBackendUrl: Boolean get() = backendBaseUrl.isNotBlank()
}

interface BackendConfigSource {
    val configFlow: StateFlow<AppPreferencesState>
    fun currentConfig(): AppPreferencesState
    fun updateConfig(transform: (AppPreferencesState) -> AppPreferencesState)
}

@Singleton
class SecurePreferences @Inject constructor(
    @ApplicationContext private val context: Context,
) : BackendConfigSource {

    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()

        EncryptedSharedPreferences.create(
            context,
            PREFS_FILE_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    private val _configFlow = MutableStateFlow(readConfig())
    override val configFlow: StateFlow<AppPreferencesState> = _configFlow.asStateFlow()

    override fun currentConfig(): AppPreferencesState = _configFlow.value

    override fun updateConfig(transform: (AppPreferencesState) -> AppPreferencesState) {
        val updated = transform(_configFlow.value)
        writeConfig(updated)
        _configFlow.value = updated
    }

    fun getSafTreeUri(): String? = prefs.getString(KEY_SAF_TREE_URI, null)

    fun setSafTreeUri(uriString: String?) {
        prefs.edit().putString(KEY_SAF_TREE_URI, uriString).apply()
    }

    fun getVoiceprintEmbedding(): FloatArray? {
        val raw = prefs.getString(KEY_VOICEPRINT_VECTOR, null)?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return runCatching {
            val arr = raw.split(',').mapNotNull { it.trim().toFloatOrNull() }.toFloatArray()
            arr.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    fun saveVoiceprintEmbedding(embedding: FloatArray) {
        val serialized = embedding.joinToString(",")
        prefs.edit().putString(KEY_VOICEPRINT_VECTOR, serialized).apply()
        updateConfig { it.copy(hasVoiceprint = embedding.isNotEmpty()) }
    }

    fun clearVoiceprintEmbedding() {
        prefs.edit().remove(KEY_VOICEPRINT_VECTOR).apply()
        updateConfig { it.copy(hasVoiceprint = false) }
    }

    private fun readConfig(): AppPreferencesState {
        val storedUrl = prefs.getString(KEY_BACKEND_URL, "")?.trim().orEmpty()
        val effectiveUrl = storedUrl.ifEmpty { BuildConfig.MIMORE_BACKEND_URL.trim() }
        val hasVoiceprint = !prefs.getString(KEY_VOICEPRINT_VECTOR, null).isNullOrBlank()
        return AppPreferencesState(
            backendBaseUrl = effectiveUrl,
            clientAccessToken = prefs.getString(KEY_CLIENT_TOKEN, "") ?: "",
            useLocalEdgeStub = prefs.getBoolean(KEY_USE_LOCAL_STUB, false),
            allowLibraryCapture = prefs.getBoolean(KEY_ALLOW_LIBRARY_CAPTURE, true),
            allowCaptureComparisons = prefs.getBoolean(KEY_ALLOW_CAPTURE_COMPARISONS, true),
            allowCaptureFacts = prefs.getBoolean(KEY_ALLOW_CAPTURE_FACTS, true),
            askBeforeSavingToLibrary = prefs.getBoolean(KEY_ASK_BEFORE_LIBRARY_SAVE, false),
            maxStepsCap = prefs.getInt(KEY_MAX_STEPS_CAP, 15).coerceIn(5, 20),
            strictLevel3Confirm = prefs.getBoolean(KEY_STRICT_LEVEL3_CONFIRM, true),
            voicePersona = VoicePersona.fromWire(prefs.getString(KEY_VOICE_PERSONA, null)),
            voiceLanguageStyle = VoiceLanguageStyle.fromWire(prefs.getString(KEY_VOICE_LANG_STYLE, null)),
            voiceProfile = VoiceProfile.fromWire(prefs.getString(KEY_VOICE_PROFILE, null)),
            speechRate = prefs.getFloat(KEY_SPEECH_RATE, 1.0f).coerceIn(0.85f, 1.35f),
            earconsEnabled = prefs.getBoolean(KEY_EARCONS_ENABLED, true),
            cloudTtsEnabled = prefs.getBoolean(KEY_CLOUD_TTS_ENABLED, false),
            wakeWordMode = WakeWordMode.fromWire(prefs.getString(KEY_WAKE_WORD_MODE, WakeWordMode.OFF.wireValue)),
            wakeSensitivity = prefs.getFloat(KEY_WAKE_SENSITIVITY, 0.62f).coerceIn(0.30f, 0.90f),
            voiceMatchEnabled = prefs.getBoolean(KEY_VOICE_MATCH_ENABLED, true),
            voiceMatchStrictness = VoiceMatchStrictness.fromWire(prefs.getString(KEY_VOICE_MATCH_STRICTNESS, null)),
            proximityPocketGuard = prefs.getBoolean(KEY_PROXIMITY_POCKET_GUARD, true),
            hasVoiceprint = hasVoiceprint,
            voiceOnboardingCompleted = prefs.getBoolean(KEY_VOICE_ONBOARDING_DONE, false),
        )
    }

    private fun writeConfig(config: AppPreferencesState) {
        prefs.edit()
            .putString(KEY_BACKEND_URL, config.backendBaseUrl.trim().trimEnd('/'))
            .putString(KEY_CLIENT_TOKEN, config.clientAccessToken.trim())
            .putBoolean(KEY_USE_LOCAL_STUB, config.useLocalEdgeStub)
            .putBoolean(KEY_ALLOW_LIBRARY_CAPTURE, config.allowLibraryCapture)
            .putBoolean(KEY_ALLOW_CAPTURE_COMPARISONS, config.allowCaptureComparisons)
            .putBoolean(KEY_ALLOW_CAPTURE_FACTS, config.allowCaptureFacts)
            .putBoolean(KEY_ASK_BEFORE_LIBRARY_SAVE, config.askBeforeSavingToLibrary)
            .putInt(KEY_MAX_STEPS_CAP, config.maxStepsCap.coerceIn(5, 20))
            .putBoolean(KEY_STRICT_LEVEL3_CONFIRM, config.strictLevel3Confirm)
            .putString(KEY_VOICE_PERSONA, config.voicePersona.wireValue)
            .putString(KEY_VOICE_LANG_STYLE, config.voiceLanguageStyle.wireValue)
            .putString(KEY_VOICE_PROFILE, config.voiceProfile.wireValue)
            .putFloat(KEY_SPEECH_RATE, config.speechRate.coerceIn(0.85f, 1.35f))
            .putBoolean(KEY_EARCONS_ENABLED, config.earconsEnabled)
            .putBoolean(KEY_CLOUD_TTS_ENABLED, config.cloudTtsEnabled)
            .putString(KEY_WAKE_WORD_MODE, config.wakeWordMode.wireValue)
            .putFloat(KEY_WAKE_SENSITIVITY, config.wakeSensitivity.coerceIn(0.30f, 0.90f))
            .putBoolean(KEY_VOICE_MATCH_ENABLED, config.voiceMatchEnabled)
            .putString(KEY_VOICE_MATCH_STRICTNESS, config.voiceMatchStrictness.wireValue)
            .putBoolean(KEY_PROXIMITY_POCKET_GUARD, config.proximityPocketGuard)
            .putBoolean(KEY_VOICE_ONBOARDING_DONE, config.voiceOnboardingCompleted)
            .apply()
    }

    companion object {
        private const val PREFS_FILE_NAME = "mimore_secure_prefs"
        private const val KEY_BACKEND_URL = "backend_base_url"
        private const val KEY_CLIENT_TOKEN = "client_access_token"
        private const val KEY_USE_LOCAL_STUB = "use_local_edge_stub"
        private const val KEY_ALLOW_LIBRARY_CAPTURE = "allow_library_capture"
        private const val KEY_ALLOW_CAPTURE_COMPARISONS = "allow_capture_comparisons"
        private const val KEY_ALLOW_CAPTURE_FACTS = "allow_capture_facts"
        private const val KEY_ASK_BEFORE_LIBRARY_SAVE = "ask_before_library_save"
        private const val KEY_MAX_STEPS_CAP = "max_steps_cap"
        private const val KEY_STRICT_LEVEL3_CONFIRM = "strict_level3_confirm"
        private const val KEY_SAF_TREE_URI = "saf_tree_uri"
        private const val KEY_VOICE_PERSONA = "voice_persona"
        private const val KEY_VOICE_LANG_STYLE = "voice_lang_style"
        private const val KEY_VOICE_PROFILE = "voice_profile"
        private const val KEY_SPEECH_RATE = "speech_rate"
        private const val KEY_EARCONS_ENABLED = "earcons_enabled"
        private const val KEY_CLOUD_TTS_ENABLED = "cloud_tts_enabled"
        private const val KEY_WAKE_WORD_MODE = "wake_word_mode"
        private const val KEY_WAKE_SENSITIVITY = "wake_sensitivity"
        private const val KEY_VOICE_MATCH_ENABLED = "voice_match_enabled"
        private const val KEY_VOICE_MATCH_STRICTNESS = "voice_match_strictness"
        private const val KEY_PROXIMITY_POCKET_GUARD = "proximity_pocket_guard"
        private const val KEY_VOICEPRINT_VECTOR = "voiceprint_embedding_vec"
        private const val KEY_VOICE_ONBOARDING_DONE = "voice_onboarding_completed"
    }
}
