package com.mimore.app.data.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.mimore.app.BuildConfig
import com.google.firebase.auth.FirebaseAuth
import com.mimore.app.ui.theme.ThemeMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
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

enum class VoiceProfile(
    val wireValue: String,
    val label: String,
    val tagline: String,
    val sampleLine: String,
    val localeTag: String,
) {
    ARIA(
        wireValue = "aria",
        label = "Aria",
        tagline = "Warm, calm & effortless",
        sampleLine = "Hey, I'm Aria. Calm, warm, and ready whenever you need a hand.",
        localeTag = "en-IN",
    ),
    ROHAN(
        wireValue = "rohan",
        label = "Rohan",
        tagline = "Grounded, confident & steady",
        sampleLine = "Hey, I'm Rohan. Tell me what you need and I'll handle it.",
        localeTag = "en-IN",
    ),
    MEERA(
        wireValue = "meera",
        label = "Meera",
        tagline = "Breezy, bright & articulate",
        sampleLine = "Hi, I'm Meera. Let's get things done cleanly on your phone.",
        localeTag = "en-IN",
    ),
    KIAN(
        wireValue = "kian",
        label = "Kian",
        tagline = "Sharp, expressive & quick",
        sampleLine = "Hey, I'm Kian. Fast, clear, and ready when you are.",
        localeTag = "en-IN",
    ),
    NOOR(
        wireValue = "noor",
        label = "Noor",
        tagline = "Gentle, soft-spoken & poised",
        sampleLine = "Hello, I'm Noor. Calm and clear whenever you want to talk.",
        localeTag = "en-IN",
    ),
    SAGE(
        wireValue = "sage",
        label = "Sage",
        tagline = "Neutral, crisp & balanced",
        sampleLine = "Hi, I'm Sage. Clear and steady, let's get started.",
        localeTag = "en-US",
    ),
    ;

    companion object {
        fun fromWire(value: String?): VoiceProfile {
            return when (value?.trim()?.lowercase()) {
                "aria", "calm_female" -> ARIA
                "rohan", "warm_male" -> ROHAN
                "meera", "indian_english" -> MEERA
                "kian" -> KIAN
                "noor" -> NOOR
                "sage", "crisp_neutral" -> SAGE
                else -> ARIA
            }
        }
    }
}

enum class VoiceProviderPreference(val wireValue: String, val label: String, val subtitle: String) {
    AUTO("auto", "Auto (Gemini Live)", "Best real-time neural conversation & streaming voice"),
    GEMINI_LIVE("gemini_live", "Gemini Live + TTS", "Native Gemini 4 Live S2S & Gemini 3.8 TTS"),
    OPENAI_REALTIME("openai_realtime", "OpenAI Realtime", "GPT Realtime & GPT-4o Mini TTS (when configured)"),
    ELEVENLABS("elevenlabs", "ElevenLabs", "Eleven v4 Turbo neural streaming (when configured)"),
    CARTESIA("cartesia", "Cartesia Sonic", "Sonic 3.6 ultra-low latency (when configured)"),
    SARVAM("sarvam", "Sarvam Bulbul", "Indian English & Hinglish specialized (when configured)"),
    DEVICE_TTS("device_tts", "Device Offline", "Android built-in offline Text-to-Speech"),
    ;

    companion object {
        fun fromWire(value: String?): VoiceProviderPreference =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: AUTO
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

enum class SensitiveTapLevel(val wireValue: String, val label: String, val subtitle: String) {
    OFF("off", "Off", "Skip tap confirmations (not recommended)"),
    STANDARD("standard", "Standard", "Payments, orders, deletes, and messages"),
    STRICT("strict", "Strict", "Also confirms logins, settings, and shares"),
    PARANOID("paranoid", "Maximum", "Confirms every state-changing tap"),
    ;

    companion object {
        fun fromWire(value: String?): SensitiveTapLevel =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: STANDARD
    }
}

data class AppPreferencesState(
    val backendBaseUrl: String = BuildConfig.MIMORE_BACKEND_URL,
    val clientAccessToken: String = "",
    val useLocalEdgeStub: Boolean = false,
    val allowLibraryCapture: Boolean = true,
    val saveVisualTraceHtml: Boolean = false,
    val allowCaptureComparisons: Boolean = true,
    val allowCaptureFacts: Boolean = true,
    val askBeforeSavingToLibrary: Boolean = false,
    val maxStepsCap: Int = 15,
    val strictLevel3Confirm: Boolean = true,
    val sensitiveTapLevel: SensitiveTapLevel = SensitiveTapLevel.STANDARD,
    val confirmPaymentsAndOrders: Boolean = true,
    val confirmMessagesAndPosts: Boolean = true,
    val confirmDeleteAndRemove: Boolean = true,
    val confirmPermissionsAndSettings: Boolean = false,
    val confirmLoginsAndAccounts: Boolean = false,
    val confirmFileShares: Boolean = true,
    val protectedAppPackages: Set<String> = emptySet(),
    val voicePersona: VoicePersona = VoicePersona.WARM_FRIEND,
    val voiceLanguageStyle: VoiceLanguageStyle = VoiceLanguageStyle.ENGLISH,
    val voiceProfile: VoiceProfile = VoiceProfile.ARIA,
    val speechRate: Float = 1.0f,
    val earconsEnabled: Boolean = true,
    val cloudTtsEnabled: Boolean = true,
    val liveVoiceEnabled: Boolean = true,
    val continuousConversationEnabled: Boolean = true,
    val voiceProvider: VoiceProviderPreference = VoiceProviderPreference.AUTO,
    val wakeWordMode: WakeWordMode = WakeWordMode.OFF,
    val wakeSensitivity: Float = 0.62f,
    val voiceMatchEnabled: Boolean = true,
    val voiceMatchStrictness: VoiceMatchStrictness = VoiceMatchStrictness.BALANCED,
    val proximityPocketGuard: Boolean = true,
    val hasVoiceprint: Boolean = false,
    val voiceOnboardingCompleted: Boolean = false,
    val appOnboardingCompleted: Boolean = false,
    // Redesign: Theme, Profile, Auth, Pro Waitlist & Notifications
    val themeMode: ThemeMode = ThemeMode.WARM_DARK,
    val deskTaskMode: String = "quick",
    val notificationsEnabled: Boolean = true,
    val proBannerDismissed: Boolean = false,
    val profileDisplayName: String = "",
    val profileUsername: String = "",
    val profileEmail: String = "",
    val profilePhotoUri: String = "",
    val authUserId: String = "",
    val authProvider: String = "",
    val authCreatedAt: String = "",
    val neonAuthUrl: String = "",
    val proWaitlistJoined: Boolean = false,
    val proWaitlistStatus: String = "",
    val proWaitlistJoinedAt: String = "",
) {
    val hasBackendUrl: Boolean get() = backendBaseUrl.isNotBlank()
    val hasFirebaseAuthConfig: Boolean get() = BuildConfig.FIREBASE_PROJECT_ID.isNotBlank()
    val hasNeonAuthConfig: Boolean get() = hasFirebaseAuthConfig
    val isSignedIn: Boolean get() = authUserId.isNotBlank()
    val activeSensitiveGuardCount: Int
        get() = listOf(
            confirmPaymentsAndOrders,
            confirmMessagesAndPosts,
            confirmDeleteAndRemove,
            confirmPermissionsAndSettings,
            confirmLoginsAndAccounts,
            confirmFileShares,
        ).count { it }
    val effectiveDisplayName: String
        get() = profileDisplayName.ifBlank {
            profileEmail.substringBefore('@').replaceFirstChar { it.uppercase() }.ifBlank { "Mimore User" }
        }
}

interface BackendConfigSource {
    val configFlow: StateFlow<AppPreferencesState>
    fun currentConfig(): AppPreferencesState
    fun updateConfig(transform: (AppPreferencesState) -> AppPreferencesState)
    fun getBearerAuthToken(): String = ""
    suspend fun getFreshBearerAuthToken(forceRefresh: Boolean = false): String = getBearerAuthToken()
}

@Singleton
class SecurePreferences @Inject constructor(
    @ApplicationContext private val context: Context,
) : BackendConfigSource {

    // Device-scoped store: NEVER wiped on sign-out or account switch.
    private val devicePrefs: SharedPreferences by lazy {
        context.getSharedPreferences(DEVICE_PREFS_FILE_NAME, Context.MODE_PRIVATE)
    }

    // Account-scoped encrypted store: session tokens, active profile, and per-uid usage cache.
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

    private val _configFlow: MutableStateFlow<AppPreferencesState>

    init {
        migrateLegacyDeviceKeysIfNeeded()
        _configFlow = MutableStateFlow(readConfig())
    }

    override val configFlow: StateFlow<AppPreferencesState> = _configFlow.asStateFlow()

    override fun currentConfig(): AppPreferencesState = _configFlow.value

    override fun updateConfig(transform: (AppPreferencesState) -> AppPreferencesState) {
        val updated = transform(_configFlow.value)
        writeConfig(updated)
        _configFlow.value = updated
    }

    fun getSafTreeUri(): String? = devicePrefs.getString(KEY_SAF_TREE_URI, null)

    fun setSafTreeUri(uriString: String?) {
        devicePrefs.edit().putString(KEY_SAF_TREE_URI, uriString).apply()
    }

    fun getVoiceprintEmbedding(): FloatArray? {
        val raw = devicePrefs.getString(KEY_VOICEPRINT_VECTOR, null)?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return runCatching {
            val arr = raw.split(',').mapNotNull { it.trim().toFloatOrNull() }.toFloatArray()
            arr.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    fun saveVoiceprintEmbedding(embedding: FloatArray) {
        val serialized = embedding.joinToString(",")
        devicePrefs.edit().putString(KEY_VOICEPRINT_VECTOR, serialized).apply()
        updateConfig { it.copy(hasVoiceprint = embedding.isNotEmpty()) }
    }

    fun clearVoiceprintEmbedding() {
        devicePrefs.edit().remove(KEY_VOICEPRINT_VECTOR).apply()
        updateConfig { it.copy(hasVoiceprint = false) }
    }

    override fun getBearerAuthToken(): String = getAuthAccessToken()

    override suspend fun getFreshBearerAuthToken(forceRefresh: Boolean): String {
        val user = FirebaseAuth.getInstance().currentUser ?: return ""
        return runCatching {
            val tokenResult = user.getIdToken(forceRefresh).await()
            val token = tokenResult.token?.takeIf { it.isNotBlank() } ?: return@runCatching ""
            val config = currentConfig()
            saveAuthSession(
                accessToken = token,
                refreshToken = "",
                expiresAtMs = tokenResult.expirationTimestamp,
                userId = user.uid,
                email = user.email.orEmpty(),
                provider = config.authProvider.ifBlank { "firebase_email" },
                createdAt = config.authCreatedAt,
                displayName = user.displayName ?: config.profileDisplayName,
                avatarUrl = user.photoUrl?.toString(),
            )
            token
        }.getOrElse { if (forceRefresh) "" else getAuthAccessToken() }
    }

    /**
     * Read-only display cache for server-authoritative usage, strictly keyed by Firebase uid.
     */
    fun saveCachedUsageJson(uid: String, jsonPayload: String) {
        val id = uid.trim()
        if (id.isEmpty()) return
        prefs.edit().putString(KEY_USAGE_CACHE_PREFIX + id, jsonPayload).apply()
    }

    fun getCachedUsageJson(uid: String): String? {
        val id = uid.trim()
        if (id.isEmpty()) return null
        return prefs.getString(KEY_USAGE_CACHE_PREFIX + id, null)?.takeIf { it.isNotBlank() }
    }

    fun saveCachedUsageTier(uid: String, tier: String) {
        val id = uid.trim()
        if (id.isEmpty()) return
        val cleanTier = if (tier.equals("pro", ignoreCase = true)) "pro" else "free"
        prefs.edit().putString(KEY_USAGE_TIER_PREFIX + id, cleanTier).apply()
    }

    fun getCachedUsageTier(uid: String): String? {
        val id = uid.trim()
        if (id.isEmpty()) return null
        return prefs.getString(KEY_USAGE_TIER_PREFIX + id, null)?.takeIf { it.isNotBlank() }
    }

    fun getAuthAccessToken(): String = prefs.getString(KEY_AUTH_ACCESS_TOKEN, "") ?: ""
    fun getAuthRefreshToken(): String = prefs.getString(KEY_AUTH_REFRESH_TOKEN, "") ?: ""
    fun getAuthExpiresAtMs(): Long = prefs.getLong(KEY_AUTH_EXPIRES_AT_MS, 0L)
    fun getPkceCodeVerifier(): String = prefs.getString(KEY_AUTH_PKCE_VERIFIER, "") ?: ""

    fun savePkceCodeVerifier(verifier: String) {
        prefs.edit().putString(KEY_AUTH_PKCE_VERIFIER, verifier).apply()
    }

    fun getUsageOwnerUserId(): String = prefs.getString(KEY_USAGE_OWNER_USER_ID, "") ?: ""

    fun setUsageOwnerUserId(userId: String) {
        prefs.edit().putString(KEY_USAGE_OWNER_USER_ID, userId.trim()).apply()
    }

    fun saveUserLocalProfile(
        userId: String,
        displayName: String? = null,
        username: String? = null,
        photoUri: String? = null,
    ) {
        val id = userId.trim()
        if (id.isEmpty()) return
        val editor = prefs.edit()
        if (displayName != null) editor.putString(KEY_PROFILE_NAME_PREFIX + id, displayName.trim())
        if (username != null) editor.putString(KEY_PROFILE_USERNAME_PREFIX + id, username.trim())
        if (photoUri != null) editor.putString(KEY_PROFILE_PHOTO_PREFIX + id, photoUri.trim())
        editor.apply()
    }

    fun getUserLocalPhotoUri(userId: String): String {
        val id = userId.trim()
        if (id.isEmpty()) return ""
        return prefs.getString(KEY_PROFILE_PHOTO_PREFIX + id, "") ?: ""
    }

    fun getUserLocalDisplayName(userId: String): String {
        val id = userId.trim()
        if (id.isEmpty()) return ""
        return prefs.getString(KEY_PROFILE_NAME_PREFIX + id, "") ?: ""
    }

    fun getUserLocalUsername(userId: String): String {
        val id = userId.trim()
        if (id.isEmpty()) return ""
        return prefs.getString(KEY_PROFILE_USERNAME_PREFIX + id, "") ?: ""
    }

    fun clearUserLocalProfile(userId: String) {
        val id = userId.trim()
        if (id.isEmpty()) return
        prefs.edit()
            .remove(KEY_PROFILE_NAME_PREFIX + id)
            .remove(KEY_PROFILE_USERNAME_PREFIX + id)
            .remove(KEY_PROFILE_PHOTO_PREFIX + id)
            .apply()
    }

    fun saveAuthSession(
        accessToken: String,
        refreshToken: String,
        expiresAtMs: Long,
        userId: String,
        email: String,
        provider: String,
        createdAt: String = "",
        displayName: String? = null,
        avatarUrl: String? = null,
    ) {
        val cleanUserId = userId.trim()
        if (cleanUserId.isEmpty()) return
        prefs.edit()
            .putString(KEY_AUTH_ACCESS_TOKEN, accessToken)
            .putString(KEY_AUTH_REFRESH_TOKEN, refreshToken)
            .putLong(KEY_AUTH_EXPIRES_AT_MS, expiresAtMs)
            .remove(KEY_AUTH_PKCE_VERIFIER)
            .apply()
        updateConfig { current ->
            val switchedAccount = current.authUserId != cleanUserId
            val userLocalName = getUserLocalDisplayName(cleanUserId)
            val userLocalUsername = getUserLocalUsername(cleanUserId)
            val userLocalPhoto = com.mimore.app.data.auth.AvatarUtils.normalizePhotoUrl(
                getUserLocalPhotoUri(cleanUserId),
            ).orEmpty()
            val normalizedIncomingAvatar = com.mimore.app.data.auth.AvatarUtils.normalizePhotoUrl(avatarUrl).orEmpty()
            val resolvedName = displayName?.trim()?.takeIf { it.isNotBlank() }
                ?: userLocalName.ifBlank { if (switchedAccount) "" else current.profileDisplayName }
            val resolvedUsername = if (switchedAccount) userLocalUsername else current.profileUsername.ifBlank { userLocalUsername }
            // Prefer explicit local gallery photo override; otherwise accept latest remote photo from auth/backend.
            // Never leak a previous account's avatar when switching accounts.
            val resolvedPhoto = when {
                com.mimore.app.data.auth.AvatarUtils.isLocalDeviceUri(userLocalPhoto) -> userLocalPhoto
                normalizedIncomingAvatar.isNotBlank() -> normalizedIncomingAvatar
                userLocalPhoto.isNotBlank() -> userLocalPhoto
                switchedAccount -> ""
                else -> com.mimore.app.data.auth.AvatarUtils.normalizePhotoUrl(current.profilePhotoUri).orEmpty()
            }
            if (resolvedName.isNotBlank() && userLocalName.isBlank()) {
                saveUserLocalProfile(cleanUserId, displayName = resolvedName)
            }
            if (resolvedPhoto.isNotBlank() && !com.mimore.app.data.auth.AvatarUtils.isLocalDeviceUri(userLocalPhoto)) {
                saveUserLocalProfile(cleanUserId, photoUri = resolvedPhoto)
            }
            current.copy(
                authUserId = cleanUserId,
                profileEmail = if (switchedAccount) email.trim() else email.trim().ifBlank { current.profileEmail },
                authProvider = if (switchedAccount) provider.trim() else provider.trim().ifBlank { current.authProvider },
                authCreatedAt = if (switchedAccount) createdAt.trim() else createdAt.trim().ifBlank { current.authCreatedAt },
                profileDisplayName = resolvedName,
                profileUsername = resolvedUsername,
                profilePhotoUri = resolvedPhoto,
                proWaitlistJoined = if (switchedAccount) false else current.proWaitlistJoined,
                proWaitlistStatus = if (switchedAccount) "" else current.proWaitlistStatus,
                proWaitlistJoinedAt = if (switchedAccount) "" else current.proWaitlistJoinedAt,
                proBannerDismissed = if (switchedAccount) false else current.proBannerDismissed,
            )
        }
    }

    fun clearAuthSession() {
        val previousUserId = currentConfig().authUserId
        if (previousUserId.isNotBlank()) {
            // Preserve the departing user's own local profile overrides strictly under their uid.
            val cur = currentConfig()
            saveUserLocalProfile(
                userId = previousUserId,
                displayName = cur.profileDisplayName,
                username = cur.profileUsername,
                photoUri = com.mimore.app.data.auth.AvatarUtils.normalizePhotoUrl(cur.profilePhotoUri).orEmpty(),
            )
        }
        prefs.edit()
            .remove(KEY_AUTH_ACCESS_TOKEN)
            .remove(KEY_AUTH_REFRESH_TOKEN)
            .remove(KEY_AUTH_EXPIRES_AT_MS)
            .remove(KEY_AUTH_PKCE_VERIFIER)
            .remove(KEY_AUTH_USER_ID)
            .remove(KEY_AUTH_PROVIDER)
            .remove(KEY_AUTH_CREATED_AT)
            .remove(KEY_PROFILE_DISPLAY_NAME)
            .remove(KEY_PROFILE_USERNAME)
            .remove(KEY_PROFILE_EMAIL)
            .remove(KEY_PROFILE_PHOTO_URI)
            .remove(KEY_PRO_WAITLIST_JOINED)
            .remove(KEY_PRO_WAITLIST_STATUS)
            .remove(KEY_PRO_WAITLIST_JOINED_AT)
            .remove(KEY_PRO_BANNER_DISMISSED)
            .remove(KEY_ALLOW_LIBRARY_CAPTURE)
            .remove(KEY_ALLOW_CAPTURE_COMPARISONS)
            .remove(KEY_ALLOW_CAPTURE_FACTS)
            .remove(KEY_ASK_BEFORE_LIBRARY_SAVE)
            .apply()
        updateConfig {
            it.copy(
                authUserId = "",
                authProvider = "",
                authCreatedAt = "",
                profileEmail = "",
                profileDisplayName = "",
                profileUsername = "",
                profilePhotoUri = "",
                proWaitlistJoined = false,
                proWaitlistStatus = "",
                proWaitlistJoinedAt = "",
                proBannerDismissed = false,
                allowLibraryCapture = true,
                allowCaptureComparisons = true,
                allowCaptureFacts = true,
                askBeforeSavingToLibrary = false,
            )
        }
    }

    private fun migrateLegacyDeviceKeysIfNeeded() {
        if (devicePrefs.getBoolean(KEY_DEVICE_MIGRATED_V1, false)) return
        val editor = devicePrefs.edit()
        for (key in DEVICE_STRING_KEYS) {
            if (!devicePrefs.contains(key) && prefs.contains(key)) {
                editor.putString(key, prefs.getString(key, null))
            }
        }
        for (key in DEVICE_BOOL_KEYS) {
            if (!devicePrefs.contains(key) && prefs.contains(key)) {
                editor.putBoolean(key, prefs.getBoolean(key, false))
            }
        }
        for (key in DEVICE_INT_KEYS) {
            if (!devicePrefs.contains(key) && prefs.contains(key)) {
                editor.putInt(key, prefs.getInt(key, 0))
            }
        }
        for (key in DEVICE_FLOAT_KEYS) {
            if (!devicePrefs.contains(key) && prefs.contains(key)) {
                editor.putFloat(key, prefs.getFloat(key, 0f))
            }
        }
        editor.putBoolean(KEY_DEVICE_MIGRATED_V1, true).apply()
    }

    private fun readConfig(): AppPreferencesState {
        val storedUrl = devicePrefs.getString(KEY_BACKEND_URL, "")?.trim().orEmpty()
        val effectiveUrl = storedUrl.ifEmpty { BuildConfig.MIMORE_BACKEND_URL.trim() }
        val hasVoiceprint = !devicePrefs.getString(KEY_VOICEPRINT_VECTOR, null).isNullOrBlank()
        val migratedV2 = devicePrefs.getBoolean(KEY_VOICE_V2_DEFAULT_APPLIED, false)
        val cloudTts = if (!migratedV2) {
            devicePrefs.edit()
                .putBoolean(KEY_CLOUD_TTS_ENABLED, true)
                .putBoolean(KEY_LIVE_VOICE_ENABLED, true)
                .putBoolean(KEY_VOICE_V2_DEFAULT_APPLIED, true)
                .apply()
            true
        } else {
            devicePrefs.getBoolean(KEY_CLOUD_TTS_ENABLED, true)
        }
        return AppPreferencesState(
            backendBaseUrl = effectiveUrl,
            clientAccessToken = devicePrefs.getString(KEY_CLIENT_TOKEN, "") ?: "",
            useLocalEdgeStub = devicePrefs.getBoolean(KEY_USE_LOCAL_STUB, false),
            allowLibraryCapture = prefs.getBoolean(KEY_ALLOW_LIBRARY_CAPTURE, true),
            saveVisualTraceHtml = devicePrefs.getBoolean(KEY_SAVE_VISUAL_TRACE_HTML, false),
            allowCaptureComparisons = prefs.getBoolean(KEY_ALLOW_CAPTURE_COMPARISONS, true),
            allowCaptureFacts = prefs.getBoolean(KEY_ALLOW_CAPTURE_FACTS, true),
            askBeforeSavingToLibrary = prefs.getBoolean(KEY_ASK_BEFORE_LIBRARY_SAVE, false),
            maxStepsCap = devicePrefs.getInt(KEY_MAX_STEPS_CAP, 15).coerceIn(5, 30),
            strictLevel3Confirm = devicePrefs.getBoolean(KEY_STRICT_LEVEL3_CONFIRM, true),
            sensitiveTapLevel = SensitiveTapLevel.fromWire(
                devicePrefs.getString(
                    KEY_SENSITIVE_TAP_LEVEL,
                    if (devicePrefs.getBoolean(KEY_STRICT_LEVEL3_CONFIRM, true)) SensitiveTapLevel.STANDARD.wireValue else SensitiveTapLevel.OFF.wireValue,
                ),
            ),
            confirmPaymentsAndOrders = devicePrefs.getBoolean(KEY_CONFIRM_PAYMENTS, true),
            confirmMessagesAndPosts = devicePrefs.getBoolean(KEY_CONFIRM_MESSAGES, true),
            confirmDeleteAndRemove = devicePrefs.getBoolean(KEY_CONFIRM_DELETES, true),
            confirmPermissionsAndSettings = devicePrefs.getBoolean(KEY_CONFIRM_PERMISSIONS, false),
            confirmLoginsAndAccounts = devicePrefs.getBoolean(KEY_CONFIRM_LOGINS, false),
            confirmFileShares = devicePrefs.getBoolean(KEY_CONFIRM_FILE_SHARES, true),
            protectedAppPackages = devicePrefs.getString(KEY_PROTECTED_APP_PACKAGES, "")
                .orEmpty()
                .split('\n', ',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toSet(),
            voicePersona = VoicePersona.fromWire(devicePrefs.getString(KEY_VOICE_PERSONA, null)),
            voiceLanguageStyle = VoiceLanguageStyle.fromWire(devicePrefs.getString(KEY_VOICE_LANG_STYLE, null)),
            voiceProfile = VoiceProfile.fromWire(devicePrefs.getString(KEY_VOICE_PROFILE, null)),
            speechRate = devicePrefs.getFloat(KEY_SPEECH_RATE, 1.0f).coerceIn(0.85f, 1.35f),
            earconsEnabled = devicePrefs.getBoolean(KEY_EARCONS_ENABLED, true),
            cloudTtsEnabled = cloudTts,
            liveVoiceEnabled = devicePrefs.getBoolean(KEY_LIVE_VOICE_ENABLED, true),
            continuousConversationEnabled = devicePrefs.getBoolean(KEY_CONTINUOUS_CONVERSATION, true),
            voiceProvider = VoiceProviderPreference.fromWire(devicePrefs.getString(KEY_VOICE_PROVIDER, null)),
            wakeWordMode = WakeWordMode.fromWire(devicePrefs.getString(KEY_WAKE_WORD_MODE, WakeWordMode.OFF.wireValue)),
            wakeSensitivity = devicePrefs.getFloat(KEY_WAKE_SENSITIVITY, 0.62f).coerceIn(0.30f, 0.90f),
            voiceMatchEnabled = devicePrefs.getBoolean(KEY_VOICE_MATCH_ENABLED, true),
            voiceMatchStrictness = VoiceMatchStrictness.fromWire(devicePrefs.getString(KEY_VOICE_MATCH_STRICTNESS, null)),
            proximityPocketGuard = devicePrefs.getBoolean(KEY_PROXIMITY_POCKET_GUARD, true),
            hasVoiceprint = hasVoiceprint,
            voiceOnboardingCompleted = devicePrefs.getBoolean(KEY_VOICE_ONBOARDING_DONE, false),
            appOnboardingCompleted = devicePrefs.getBoolean(KEY_APP_ONBOARDING_DONE, false),
            themeMode = ThemeMode.fromWire(devicePrefs.getString(KEY_THEME_MODE, ThemeMode.WARM_DARK.wireValue)),
            deskTaskMode = devicePrefs.getString(KEY_DESK_TASK_MODE, "quick") ?: "quick",
            notificationsEnabled = devicePrefs.getBoolean(KEY_NOTIFICATIONS_ENABLED, true),
            proBannerDismissed = prefs.getBoolean(KEY_PRO_BANNER_DISMISSED, false),
            profileDisplayName = prefs.getString(KEY_PROFILE_DISPLAY_NAME, "") ?: "",
            profileUsername = prefs.getString(KEY_PROFILE_USERNAME, "") ?: "",
            profileEmail = prefs.getString(KEY_PROFILE_EMAIL, "") ?: "",
            profilePhotoUri = com.mimore.app.data.auth.AvatarUtils.normalizePhotoUrl(
                prefs.getString(KEY_PROFILE_PHOTO_URI, ""),
            ).orEmpty(),
            authUserId = prefs.getString(KEY_AUTH_USER_ID, "") ?: "",
            authProvider = prefs.getString(KEY_AUTH_PROVIDER, "") ?: "",
            authCreatedAt = prefs.getString(KEY_AUTH_CREATED_AT, "") ?: "",
            neonAuthUrl = "",
            proWaitlistJoined = prefs.getBoolean(KEY_PRO_WAITLIST_JOINED, false),
            proWaitlistStatus = prefs.getString(KEY_PRO_WAITLIST_STATUS, "") ?: "",
            proWaitlistJoinedAt = prefs.getString(KEY_PRO_WAITLIST_JOINED_AT, "") ?: "",
        )
    }

    private fun writeConfig(config: AppPreferencesState) {
        devicePrefs.edit()
            .putString(KEY_BACKEND_URL, config.backendBaseUrl.trim().trimEnd('/'))
            .putString(KEY_CLIENT_TOKEN, config.clientAccessToken.trim())
            .putBoolean(KEY_USE_LOCAL_STUB, config.useLocalEdgeStub)
            .putBoolean(KEY_SAVE_VISUAL_TRACE_HTML, config.saveVisualTraceHtml)
            .putInt(KEY_MAX_STEPS_CAP, config.maxStepsCap.coerceIn(5, 30))
            .putBoolean(KEY_STRICT_LEVEL3_CONFIRM, config.strictLevel3Confirm)
            .putString(KEY_SENSITIVE_TAP_LEVEL, config.sensitiveTapLevel.wireValue)
            .putBoolean(KEY_CONFIRM_PAYMENTS, config.confirmPaymentsAndOrders)
            .putBoolean(KEY_CONFIRM_MESSAGES, config.confirmMessagesAndPosts)
            .putBoolean(KEY_CONFIRM_DELETES, config.confirmDeleteAndRemove)
            .putBoolean(KEY_CONFIRM_PERMISSIONS, config.confirmPermissionsAndSettings)
            .putBoolean(KEY_CONFIRM_LOGINS, config.confirmLoginsAndAccounts)
            .putBoolean(KEY_CONFIRM_FILE_SHARES, config.confirmFileShares)
            .putString(KEY_PROTECTED_APP_PACKAGES, config.protectedAppPackages.sorted().joinToString("\n"))
            .putString(KEY_VOICE_PERSONA, config.voicePersona.wireValue)
            .putString(KEY_VOICE_LANG_STYLE, config.voiceLanguageStyle.wireValue)
            .putString(KEY_VOICE_PROFILE, config.voiceProfile.wireValue)
            .putFloat(KEY_SPEECH_RATE, config.speechRate.coerceIn(0.85f, 1.35f))
            .putBoolean(KEY_EARCONS_ENABLED, config.earconsEnabled)
            .putBoolean(KEY_CLOUD_TTS_ENABLED, config.cloudTtsEnabled)
            .putBoolean(KEY_LIVE_VOICE_ENABLED, config.liveVoiceEnabled)
            .putBoolean(KEY_CONTINUOUS_CONVERSATION, config.continuousConversationEnabled)
            .putString(KEY_VOICE_PROVIDER, config.voiceProvider.wireValue)
            .putBoolean(KEY_VOICE_V2_DEFAULT_APPLIED, true)
            .putString(KEY_WAKE_WORD_MODE, config.wakeWordMode.wireValue)
            .putFloat(KEY_WAKE_SENSITIVITY, config.wakeSensitivity.coerceIn(0.30f, 0.90f))
            .putBoolean(KEY_VOICE_MATCH_ENABLED, config.voiceMatchEnabled)
            .putString(KEY_VOICE_MATCH_STRICTNESS, config.voiceMatchStrictness.wireValue)
            .putBoolean(KEY_PROXIMITY_POCKET_GUARD, config.proximityPocketGuard)
            .putBoolean(KEY_VOICE_ONBOARDING_DONE, config.voiceOnboardingCompleted)
            .putBoolean(KEY_APP_ONBOARDING_DONE, config.appOnboardingCompleted)
            .putString(KEY_THEME_MODE, config.themeMode.wireValue)
            .putString(KEY_DESK_TASK_MODE, if (config.deskTaskMode.equals("deep", ignoreCase = true)) "deep" else "quick")
            .putBoolean(KEY_NOTIFICATIONS_ENABLED, config.notificationsEnabled)
            .apply()

        prefs.edit()
            .putBoolean(KEY_ALLOW_LIBRARY_CAPTURE, config.allowLibraryCapture)
            .putBoolean(KEY_ALLOW_CAPTURE_COMPARISONS, config.allowCaptureComparisons)
            .putBoolean(KEY_ALLOW_CAPTURE_FACTS, config.allowCaptureFacts)
            .putBoolean(KEY_ASK_BEFORE_LIBRARY_SAVE, config.askBeforeSavingToLibrary)
            .putBoolean(KEY_PRO_BANNER_DISMISSED, config.proBannerDismissed)
            .putString(KEY_PROFILE_DISPLAY_NAME, config.profileDisplayName.trim())
            .putString(KEY_PROFILE_USERNAME, config.profileUsername.trim())
            .putString(KEY_PROFILE_EMAIL, config.profileEmail.trim())
            .putString(KEY_PROFILE_PHOTO_URI, com.mimore.app.data.auth.AvatarUtils.normalizePhotoUrl(config.profilePhotoUri).orEmpty())
            .putString(KEY_AUTH_USER_ID, config.authUserId.trim())
            .putString(KEY_AUTH_PROVIDER, config.authProvider.trim())
            .putString(KEY_AUTH_CREATED_AT, config.authCreatedAt.trim())
            .putBoolean(KEY_PRO_WAITLIST_JOINED, config.proWaitlistJoined)
            .putString(KEY_PRO_WAITLIST_STATUS, config.proWaitlistStatus.trim())
            .putString(KEY_PRO_WAITLIST_JOINED_AT, config.proWaitlistJoinedAt.trim())
            .apply()
    }

    companion object {
        private const val DEVICE_PREFS_FILE_NAME = "device_prefs"
        private const val PREFS_FILE_NAME = "mimore_secure_prefs"
        private const val KEY_DEVICE_MIGRATED_V1 = "device_prefs_migrated_v1"
        private const val KEY_BACKEND_URL = "backend_base_url"
        private const val KEY_CLIENT_TOKEN = "client_access_token"
        private const val KEY_USE_LOCAL_STUB = "use_local_edge_stub"
        private const val KEY_ALLOW_LIBRARY_CAPTURE = "allow_library_capture"
        private const val KEY_SAVE_VISUAL_TRACE_HTML = "save_visual_trace_html"
        private const val KEY_ALLOW_CAPTURE_COMPARISONS = "allow_capture_comparisons"
        private const val KEY_ALLOW_CAPTURE_FACTS = "allow_capture_facts"
        private const val KEY_ASK_BEFORE_LIBRARY_SAVE = "ask_before_library_save"
        private const val KEY_MAX_STEPS_CAP = "max_steps_cap"
        private const val KEY_STRICT_LEVEL3_CONFIRM = "strict_level3_confirm"
        private const val KEY_SENSITIVE_TAP_LEVEL = "sensitive_tap_level"
        private const val KEY_CONFIRM_PAYMENTS = "confirm_payments_orders"
        private const val KEY_CONFIRM_MESSAGES = "confirm_messages_posts"
        private const val KEY_CONFIRM_DELETES = "confirm_deletes_remove"
        private const val KEY_CONFIRM_PERMISSIONS = "confirm_permissions_settings"
        private const val KEY_CONFIRM_LOGINS = "confirm_logins_accounts"
        private const val KEY_CONFIRM_FILE_SHARES = "confirm_file_shares"
        private const val KEY_PROTECTED_APP_PACKAGES = "protected_app_packages"
        private const val KEY_SAF_TREE_URI = "saf_tree_uri"
        private const val KEY_VOICE_PERSONA = "voice_persona"
        private const val KEY_VOICE_LANG_STYLE = "voice_lang_style"
        private const val KEY_VOICE_PROFILE = "voice_profile"
        private const val KEY_SPEECH_RATE = "speech_rate"
        private const val KEY_EARCONS_ENABLED = "earcons_enabled"
        private const val KEY_CLOUD_TTS_ENABLED = "cloud_tts_enabled"
        private const val KEY_LIVE_VOICE_ENABLED = "live_voice_enabled"
        private const val KEY_CONTINUOUS_CONVERSATION = "continuous_conversation_enabled"
        private const val KEY_VOICE_PROVIDER = "voice_provider_preference"
        private const val KEY_VOICE_V2_DEFAULT_APPLIED = "voice_v2_default_applied"
        private const val KEY_WAKE_WORD_MODE = "wake_word_mode"
        private const val KEY_WAKE_SENSITIVITY = "wake_sensitivity"
        private const val KEY_VOICE_MATCH_ENABLED = "voice_match_enabled"
        private const val KEY_VOICE_MATCH_STRICTNESS = "voice_match_strictness"
        private const val KEY_PROXIMITY_POCKET_GUARD = "proximity_pocket_guard"
        private const val KEY_VOICEPRINT_VECTOR = "voiceprint_embedding_vec"
        private const val KEY_VOICE_ONBOARDING_DONE = "voice_onboarding_completed"
        private const val KEY_APP_ONBOARDING_DONE = "app_onboarding_completed"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DESK_TASK_MODE = "desk_task_mode"
        private const val KEY_NOTIFICATIONS_ENABLED = "notifications_enabled"
        private const val KEY_PRO_BANNER_DISMISSED = "pro_banner_dismissed"
        private const val KEY_PROFILE_DISPLAY_NAME = "profile_display_name"
        private const val KEY_PROFILE_USERNAME = "profile_username"
        private const val KEY_PROFILE_EMAIL = "profile_email"
        private const val KEY_PROFILE_PHOTO_URI = "profile_photo_uri"
        private const val KEY_AUTH_USER_ID = "auth_user_id"
        private const val KEY_AUTH_PROVIDER = "auth_provider"
        private const val KEY_AUTH_CREATED_AT = "auth_created_at"
        private const val KEY_AUTH_ACCESS_TOKEN = "auth_access_token"
        private const val KEY_AUTH_REFRESH_TOKEN = "auth_refresh_token"
        private const val KEY_AUTH_EXPIRES_AT_MS = "auth_expires_at_ms"
        private const val KEY_AUTH_PKCE_VERIFIER = "auth_pkce_verifier"
        private const val KEY_PRO_WAITLIST_JOINED = "pro_waitlist_joined"
        private const val KEY_PRO_WAITLIST_STATUS = "pro_waitlist_status"
        private const val KEY_PRO_WAITLIST_JOINED_AT = "pro_waitlist_joined_at"
        private const val KEY_USAGE_OWNER_USER_ID = "usage_owner_user_id"
        private const val KEY_USAGE_CACHE_PREFIX = "usage_"
        private const val KEY_USAGE_TIER_PREFIX = "usage_tier_"
        private const val KEY_PROFILE_NAME_PREFIX = "profile_name_uid_"
        private const val KEY_PROFILE_USERNAME_PREFIX = "profile_username_uid_"
        private const val KEY_PROFILE_PHOTO_PREFIX = "profile_photo_uid_"

        private val DEVICE_STRING_KEYS = listOf(
            KEY_BACKEND_URL, KEY_CLIENT_TOKEN, KEY_SENSITIVE_TAP_LEVEL, KEY_PROTECTED_APP_PACKAGES,
            KEY_SAF_TREE_URI, KEY_VOICE_PERSONA, KEY_VOICE_LANG_STYLE, KEY_VOICE_PROFILE,
            KEY_VOICE_PROVIDER, KEY_WAKE_WORD_MODE, KEY_VOICE_MATCH_STRICTNESS, KEY_VOICEPRINT_VECTOR,
            KEY_THEME_MODE,
        )
        private val DEVICE_BOOL_KEYS = listOf(
            KEY_USE_LOCAL_STUB, KEY_SAVE_VISUAL_TRACE_HTML, KEY_STRICT_LEVEL3_CONFIRM,
            KEY_CONFIRM_PAYMENTS, KEY_CONFIRM_MESSAGES, KEY_CONFIRM_DELETES, KEY_CONFIRM_PERMISSIONS,
            KEY_CONFIRM_LOGINS, KEY_CONFIRM_FILE_SHARES, KEY_EARCONS_ENABLED, KEY_CLOUD_TTS_ENABLED,
            KEY_LIVE_VOICE_ENABLED, KEY_CONTINUOUS_CONVERSATION, KEY_VOICE_V2_DEFAULT_APPLIED,
            KEY_VOICE_MATCH_ENABLED, KEY_PROXIMITY_POCKET_GUARD, KEY_VOICE_ONBOARDING_DONE,
            KEY_APP_ONBOARDING_DONE, KEY_NOTIFICATIONS_ENABLED,
        )
        private val DEVICE_INT_KEYS = listOf(KEY_MAX_STEPS_CAP)
        private val DEVICE_FLOAT_KEYS = listOf(KEY_SPEECH_RATE, KEY_WAKE_SENSITIVITY)
    }
}
