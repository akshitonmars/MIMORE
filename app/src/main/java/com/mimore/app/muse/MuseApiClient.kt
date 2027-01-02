package com.mimore.app.muse

import com.mimore.app.brain.OkHttpTransport
import com.mimore.app.data.auth.NeonAuthClient
import com.mimore.app.data.prefs.SecurePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class BrowserProfileStatus(
    val connected: Boolean = false,
    val status: String = "none", // ready | uploading | none
    @SerialName("account_hint") val accountHint: String = "",
    @SerialName("last_used_at") val lastUsedAt: String? = null,
)

data class BrowserProfileSession(
    val sessionId: String,
    val liveUrl: String,
    val provider: String = "e2b",
)

@Serializable
data class MonitorItem(
    @SerialName("monitor_id") val monitorId: String = "",
    val title: String = "",
    val prompt: String = "",
    val frequency: String = "daily", // 6h | daily | weekly
    @SerialName("last_run_at") val lastRunAt: String? = null,
    @SerialName("last_summary") val lastSummary: String = "",
    @SerialName("is_active") val isActive: Boolean = true,
)

@Serializable
data class ApprovalSummaryField(
    val label: String = "",
    val value: String = "",
)

@Serializable
data class DeskApprovalCard(
    @SerialName("approval_id") val approvalId: String,
    val provider: String = "",
    @SerialName("action_title") val actionTitle: String = "",
    @SerialName("summary_fields") val summaryFields: List<ApprovalSummaryField> = emptyList(),
    val status: String = "pending", // pending | approved | cancelled
)

@Singleton
class MuseApiClient @Inject constructor(
    private val securePreferences: SecurePreferences,
    private val authClient: NeonAuthClient,
) {
    private val client = OkHttpTransport.sharedClient
    private val saveProfileClient by lazy {
        OkHttpTransport.sharedClient.newBuilder()
            .readTimeout(65, TimeUnit.SECONDS)
            .callTimeout(70, TimeUnit.SECONDS)
            .build()
    }
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    suspend fun registerFcmToken(token: String): Result<Unit> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        val payload = buildJsonObject {
            put("token", token)
            put("platform", "android")
        }
        runCatching {
            val req = authedBuilder("$baseUrl/users/fcm-token", authToken, clientToken)
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            }
        }
    }

    suspend fun stopDeskJob(jobId: String = "", threadId: String = ""): Result<Unit> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        val payload = buildJsonObject {
            if (jobId.isNotBlank()) put("job_id", jobId)
            if (threadId.isNotBlank()) put("thread_id", threadId)
        }
        runCatching {
            val req = authedBuilder("$baseUrl/desk/job/stop", authToken, clientToken)
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            }
        }
    }

    suspend fun decideApproval(approvalId: String, decision: String): Result<Unit> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        val payload = buildJsonObject {
            put("decision", decision)
        }
        runCatching {
            val req = authedBuilder("$baseUrl/desk/approval/$approvalId", authToken, clientToken)
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            }
        }
    }

    suspend fun submitReport(
        threadId: String,
        messageId: String,
        reason: String,
        note: String,
        excerpt: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        val payload = buildJsonObject {
            put("thread_id", threadId)
            put("message_id", messageId)
            put("reason", reason)
            put("note", note)
            put("excerpt", excerpt.take(400))
        }
        runCatching {
            val req = authedBuilder("$baseUrl/feedback/report", authToken, clientToken)
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            }
        }
    }

    suspend fun getBrowserProfile(): Result<BrowserProfileStatus> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Sign in to manage browser sign-in"))
        runCatching {
            val req = authedBuilder("$baseUrl/browser-profile", authToken, clientToken).get().build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                val obj = json.parseToJsonElement(raw).jsonObject
                BrowserProfileStatus(
                    connected = obj["connected"]?.jsonPrimitive?.booleanOrNull ?: false,
                    status = obj["status"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "none",
                    accountHint = obj["account_hint"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    lastUsedAt = obj["last_used_at"]?.jsonPrimitive?.contentOrNull,
                )
            }
        }
    }

    suspend fun startBrowserProfileSession(
        startUrl: String = "https://accounts.google.com",
    ): Result<BrowserProfileSession> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Sign in to open secure browser"))
        val payload = buildJsonObject {
            put("start_url", startUrl.trim().ifBlank { "https://accounts.google.com" })
        }
        runCatching {
            val req = authedBuilder("$baseUrl/browser-profile/session", authToken, clientToken)
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            saveProfileClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                if (!resp.isSuccessful) {
                    val err = obj?.get("error")?.jsonPrimitive?.contentOrNull ?: "Could not open secure browser"
                    throw IllegalStateException(err)
                }
                val sessionId = obj?.get("session_id")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val liveUrl = obj?.get("live_url")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    .ifBlank { obj?.get("interactive_url")?.jsonPrimitive?.contentOrNull?.trim().orEmpty() }
                val provider = obj?.get("provider")?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "e2b" }
                if (sessionId.isEmpty() || !liveUrl.startsWith("http")) {
                    throw IllegalStateException("Incomplete browser session response")
                }
                BrowserProfileSession(sessionId, liveUrl, provider)
            }
        }
    }

    suspend fun saveBrowserProfile(
        sessionId: String,
    ): Result<BrowserProfileStatus> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        val payload = buildJsonObject {
            put("session_id", sessionId.trim())
        }
        runCatching {
            val req = authedBuilder("$baseUrl/browser-profile/save", authToken, clientToken)
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            saveProfileClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                if (!resp.isSuccessful) {
                    val err = obj?.get("error")?.jsonPrimitive?.contentOrNull ?: "Could not save browser login"
                    throw IllegalStateException(err)
                }
                BrowserProfileStatus(
                    connected = obj?.get("connected")?.jsonPrimitive?.booleanOrNull ?: (obj?.get("status")?.jsonPrimitive?.contentOrNull == "ready"),
                    status = obj?.get("status")?.jsonPrimitive?.contentOrNull?.lowercase() ?: "ready",
                    accountHint = "Google & saved sites",
                    lastUsedAt = obj?.get("last_used_at")?.jsonPrimitive?.contentOrNull,
                )
            }
        }
    }

    suspend fun cancelBrowserProfileSession(sessionId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        val payload = buildJsonObject {
            put("session_id", sessionId.trim())
        }
        runCatching {
            val req = authedBuilder("$baseUrl/browser-profile/cancel", authToken, clientToken)
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            }
        }
    }

    suspend fun keepAliveBrowserProfileSession(sessionId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        val payload = buildJsonObject {
            put("session_id", sessionId.trim())
        }
        runCatching {
            val req = authedBuilder("$baseUrl/browser-profile/keepalive", authToken, clientToken)
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            }
        }
    }

    suspend fun sendBrowserProfileInput(
        sessionId: String,
        text: String = "",
        pressEnter: Boolean = false,
        key: String = "",
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        val payload = buildJsonObject {
            put("session_id", sessionId.trim())
            if (text.isNotEmpty()) put("text", text)
            if (pressEnter) put("press_enter", true)
            if (key.isNotBlank()) put("key", key.trim())
        }
        runCatching {
            val req = authedBuilder("$baseUrl/browser-profile/input", authToken, clientToken)
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            }
        }
    }

    suspend fun deleteBrowserProfile(): Result<Unit> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        runCatching {
            val req = authedBuilder("$baseUrl/browser-profile", authToken, clientToken).delete().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            }
        }
    }

    suspend fun listMonitors(): Result<List<MonitorItem>> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Sign in to manage monitors"))
        runCatching {
            val req = authedBuilder("$baseUrl/monitors", authToken, clientToken).get().build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                val arr = json.parseToJsonElement(raw).jsonObject["monitors"]?.jsonArray.orEmpty()
                arr.map { json.decodeFromJsonElement(MonitorItem.serializer(), it) }
            }
        }
    }

    suspend fun createMonitor(title: String, prompt: String, frequency: String): Result<MonitorItem> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        val payload = buildJsonObject {
            put("title", title.trim().ifBlank { prompt.take(60) })
            put("prompt", prompt.trim())
            put("frequency", frequency)
        }
        runCatching {
            val req = authedBuilder("$baseUrl/monitors", authToken, clientToken)
                .post(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                val mon = json.parseToJsonElement(raw).jsonObject["monitor"]
                    ?: throw IllegalStateException("Missing monitor response")
                json.decodeFromJsonElement(MonitorItem.serializer(), mon)
            }
        }
    }

    suspend fun toggleMonitor(monitorId: String, isActive: Boolean): Result<MonitorItem> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        val payload = buildJsonObject { put("is_active", isActive) }
        runCatching {
            val req = authedBuilder("$baseUrl/monitors/$monitorId", authToken, clientToken)
                .patch(payload.toString().toRequestBody(jsonType))
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                val mon = json.parseToJsonElement(raw).jsonObject["monitor"]
                    ?: throw IllegalStateException("Missing monitor response")
                json.decodeFromJsonElement(MonitorItem.serializer(), mon)
            }
        }
    }

    suspend fun deleteMonitor(monitorId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val (baseUrl, authToken, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Not signed in"))
        runCatching {
            val req = authedBuilder("$baseUrl/monitors/$monitorId", authToken, clientToken).delete().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            }
        }
    }

    private fun authedBuilder(url: String, token: String, clientToken: String): Request.Builder =
        Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer $token")
            .apply {
                if (clientToken.isNotEmpty()) {
                    addHeader("X-Mimore-Client-Token", clientToken)
                    addHeader("X-Mimore-Client-Key", clientToken)
                }
            }

    private suspend fun resolveAuth(): Triple<String, String, String>? {
        val cfg = securePreferences.currentConfig()
        val baseUrl = cfg.backendBaseUrl.trim().trimEnd('/')
        if (baseUrl.isEmpty()) return null
        val token = authClient.ensureFreshAccessToken()?.trim().orEmpty()
        if (token.isEmpty()) return null
        return Triple(baseUrl, token, cfg.clientAccessToken.trim())
    }
}
