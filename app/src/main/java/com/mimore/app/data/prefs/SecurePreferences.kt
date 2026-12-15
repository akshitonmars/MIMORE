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

    private fun readConfig(): AppPreferencesState {
        val storedUrl = prefs.getString(KEY_BACKEND_URL, "")?.trim().orEmpty()
        val effectiveUrl = storedUrl.ifEmpty { BuildConfig.MIMORE_BACKEND_URL.trim() }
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
    }
}
