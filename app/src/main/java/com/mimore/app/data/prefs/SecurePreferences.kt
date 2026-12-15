package com.mimore.app.data.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class ModelRouterConfig(
    val geminiApiKey: String = "",
    val geminiModel: String = DEFAULT_GEMINI_MODEL,
    val fastBaseUrl: String = DEFAULT_FAST_BASE_URL,
    val fastApiKey: String = "",
    val fastModel: String = DEFAULT_FAST_MODEL,
    val backupBaseUrl: String = "",
    val backupApiKey: String = "",
    val backupModel: String = "",
    val preferFastTextProvider: Boolean = true,
    val useLocalEdgeStub: Boolean = false,
) {
    val hasGeminiKey: Boolean get() = geminiApiKey.isNotBlank()
    val hasFastProvider: Boolean get() = fastBaseUrl.isNotBlank() && fastApiKey.isNotBlank() && fastModel.isNotBlank()
    val hasBackupProvider: Boolean get() = backupBaseUrl.isNotBlank() && backupApiKey.isNotBlank() && backupModel.isNotBlank()

    companion object {
        const val DEFAULT_GEMINI_MODEL = "gemini-2.5-flash"
        const val DEFAULT_FAST_BASE_URL = "https://api.groq.com/openai/v1/"
        const val DEFAULT_FAST_MODEL = "openai/gpt-oss-120b"
    }
}

interface RouterConfigSource {
    val configFlow: StateFlow<ModelRouterConfig>
    fun currentConfig(): ModelRouterConfig
    fun updateConfig(transform: (ModelRouterConfig) -> ModelRouterConfig)
}

@Singleton
class SecurePreferences @Inject constructor(
    @ApplicationContext private val context: Context,
) : RouterConfigSource {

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
    override val configFlow: StateFlow<ModelRouterConfig> = _configFlow.asStateFlow()

    override fun currentConfig(): ModelRouterConfig = _configFlow.value

    override fun updateConfig(transform: (ModelRouterConfig) -> ModelRouterConfig) {
        val updated = transform(_configFlow.value)
        writeConfig(updated)
        _configFlow.value = updated
    }

    fun getSafTreeUri(): String? = prefs.getString(KEY_SAF_TREE_URI, null)

    fun setSafTreeUri(uriString: String?) {
        prefs.edit().putString(KEY_SAF_TREE_URI, uriString).apply()
    }

    private fun readConfig(): ModelRouterConfig {
        return ModelRouterConfig(
            geminiApiKey = prefs.getString(KEY_GEMINI_API_KEY, "") ?: "",
            geminiModel = prefs.getString(KEY_GEMINI_MODEL, ModelRouterConfig.DEFAULT_GEMINI_MODEL)
                ?: ModelRouterConfig.DEFAULT_GEMINI_MODEL,
            fastBaseUrl = prefs.getString(KEY_FAST_BASE_URL, ModelRouterConfig.DEFAULT_FAST_BASE_URL)
                ?: ModelRouterConfig.DEFAULT_FAST_BASE_URL,
            fastApiKey = prefs.getString(KEY_FAST_API_KEY, "") ?: "",
            fastModel = prefs.getString(KEY_FAST_MODEL, ModelRouterConfig.DEFAULT_FAST_MODEL)
                ?: ModelRouterConfig.DEFAULT_FAST_MODEL,
            backupBaseUrl = prefs.getString(KEY_BACKUP_BASE_URL, "") ?: "",
            backupApiKey = prefs.getString(KEY_BACKUP_API_KEY, "") ?: "",
            backupModel = prefs.getString(KEY_BACKUP_MODEL, "") ?: "",
            preferFastTextProvider = prefs.getBoolean(KEY_PREFER_FAST, true),
            useLocalEdgeStub = prefs.getBoolean(KEY_USE_LOCAL_STUB, false),
        )
    }

    private fun writeConfig(config: ModelRouterConfig) {
        prefs.edit()
            .putString(KEY_GEMINI_API_KEY, config.geminiApiKey.trim())
            .putString(KEY_GEMINI_MODEL, config.geminiModel.trim().ifEmpty { ModelRouterConfig.DEFAULT_GEMINI_MODEL })
            .putString(KEY_FAST_BASE_URL, config.fastBaseUrl.trim())
            .putString(KEY_FAST_API_KEY, config.fastApiKey.trim())
            .putString(KEY_FAST_MODEL, config.fastModel.trim())
            .putString(KEY_BACKUP_BASE_URL, config.backupBaseUrl.trim())
            .putString(KEY_BACKUP_API_KEY, config.backupApiKey.trim())
            .putString(KEY_BACKUP_MODEL, config.backupModel.trim())
            .putBoolean(KEY_PREFER_FAST, config.preferFastTextProvider)
            .putBoolean(KEY_USE_LOCAL_STUB, config.useLocalEdgeStub)
            .apply()
    }

    companion object {
        private const val PREFS_FILE_NAME = "mimore_secure_prefs"
        private const val KEY_GEMINI_API_KEY = "gemini_api_key"
        private const val KEY_GEMINI_MODEL = "gemini_model"
        private const val KEY_FAST_BASE_URL = "fast_base_url"
        private const val KEY_FAST_API_KEY = "fast_api_key"
        private const val KEY_FAST_MODEL = "fast_model"
        private const val KEY_BACKUP_BASE_URL = "backup_base_url"
        private const val KEY_BACKUP_API_KEY = "backup_api_key"
        private const val KEY_BACKUP_MODEL = "backup_model"
        private const val KEY_PREFER_FAST = "prefer_fast_text_provider"
        private const val KEY_USE_LOCAL_STUB = "use_local_edge_stub"
        private const val KEY_SAF_TREE_URI = "saf_tree_uri"
    }
}
