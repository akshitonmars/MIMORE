package com.mimore.app.desk

import com.mimore.app.brain.OkHttpTransport
import com.mimore.app.data.auth.NeonAuthClient
import com.mimore.app.data.prefs.SecurePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DeskApiClient @Inject constructor(
    private val securePreferences: SecurePreferences,
    private val authClient: NeonAuthClient,
) {
    private val client = OkHttpTransport.sharedClient
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    suspend fun chat(
        threadId: Long,
        turnId: String,
        messages: List<DeskChatMessageWire>,
        activeUrl: String = "",
        activeTitle: String = "",
        domNodes: String = "",
        visibleText: String = "",
        openTabs: List<Pair<Long, Pair<String, String>>> = emptyList(),
        stepHistory: List<String> = emptyList(),
    ): Result<DeskChatResponse> = withContext(Dispatchers.IO) {
        val (baseUrl, token, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Sign in to chat with Desk."))
        val tz = ZoneId.systemDefault().id
        val payload = buildJsonObject {
            put("threadId", threadId)
            put("turnId", turnId)
            put("timezone", tz)
            put(
                "messages",
                JsonArray(
                    messages.takeLast(16).map { m ->
                        buildJsonObject {
                            put("role", m.role)
                            put("content", m.content)
                        }
                    },
                ),
            )
            if (openTabs.isNotEmpty()) {
                put(
                    "openTabs",
                    JsonArray(
                        openTabs.take(8).map { (id, pair) ->
                            buildJsonObject {
                                put("id", id)
                                put("title", pair.first)
                                put("url", pair.second)
                            }
                        },
                    ),
                )
            }
            if (stepHistory.isNotEmpty()) {
                put("stepHistory", JsonArray(stepHistory.takeLast(10).map { JsonPrimitive(it) }))
            }
            if (activeUrl.isNotBlank() || domNodes.isNotBlank() || visibleText.isNotBlank()) {
                put(
                    "activeTab",
                    buildJsonObject {
                        put("url", activeUrl)
                        put("title", activeTitle)
                        put("domNodes", domNodes.take(5000))
                        put("visibleText", visibleText.take(3500))
                    },
                )
            }
        }
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/desk/chat")
                .addHeader("Authorization", "Bearer $token")
                .addHeader("X-Mimore-Timezone", tz)
                .apply {
                    if (clientToken.isNotEmpty()) {
                        addHeader("X-Mimore-Client-Token", clientToken)
                        addHeader("X-Mimore-Client-Key", clientToken)
                    }
                }
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = runCatching {
                        json.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull
                    }.getOrNull()
                    throw IllegalStateException(err ?: "Desk request failed (HTTP ${resp.code})")
                }
                json.decodeFromString<DeskChatResponse>(body)
            }
        }
    }

    suspend fun act(
        runId: String,
        goal: String,
        url: String,
        title: String,
        domNodes: String,
        visibleText: String,
        historySteps: List<String>,
        openTabsSummary: String = "",
    ): Result<DeskActResponse> = withContext(Dispatchers.IO) {
        val (baseUrl, token, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Sign in to run Desk."))
        val tz = ZoneId.systemDefault().id
        val payload = buildJsonObject {
            put("run_id", runId)
            put("goal", goal)
            put("url", url)
            put("title", title)
            put("domNodes", domNodes.take(6000))
            put("visibleText", visibleText.take(4500))
            put("historySteps", JsonArray(historySteps.takeLast(8).map { JsonPrimitive(it) }))
            if (openTabsSummary.isNotBlank()) put("openTabsSummary", openTabsSummary.take(5000))
            put("timezone", tz)
        }
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/desk/act")
                .addHeader("Authorization", "Bearer $token")
                .addHeader("X-Mimore-Timezone", tz)
                .apply {
                    if (clientToken.isNotEmpty()) {
                        addHeader("X-Mimore-Client-Token", clientToken)
                        addHeader("X-Mimore-Client-Key", clientToken)
                    }
                }
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = runCatching {
                        json.parseToJsonElement(body).jsonObject["error"]?.jsonPrimitive?.contentOrNull
                    }.getOrNull()
                    throw IllegalStateException(err ?: "Desk request failed (HTTP ${resp.code})")
                }
                json.decodeFromString<DeskActResponse>(body)
            }
        }
    }

    suspend fun evaluateWatch(
        condition: String,
        url: String,
        previousExcerpt: String,
        currentExcerpt: String,
    ): Result<DeskWatchEvalResponse> = withContext(Dispatchers.IO) {
        val (baseUrl, token, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Sign in required."))
        val tz = ZoneId.systemDefault().id
        val payload = buildJsonObject {
            put("condition", condition)
            put("url", url)
            put("previousExcerpt", previousExcerpt.take(2000))
            put("currentExcerpt", currentExcerpt.take(2500))
        }
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/desk/evaluate-watch")
                .addHeader("Authorization", "Bearer $token")
                .addHeader("X-Mimore-Timezone", tz)
                .apply {
                    if (clientToken.isNotEmpty()) {
                        addHeader("X-Mimore-Client-Token", clientToken)
                        addHeader("X-Mimore-Client-Key", clientToken)
                    }
                }
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Watch evaluation failed (HTTP ${resp.code})")
                }
                json.decodeFromString<DeskWatchEvalResponse>(body)
            }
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
