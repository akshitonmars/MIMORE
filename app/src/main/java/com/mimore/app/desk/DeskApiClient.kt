package com.mimore.app.desk

import com.mimore.app.brain.OkHttpTransport
import com.mimore.app.data.auth.NeonAuthClient
import com.mimore.app.data.prefs.SecurePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.InputStreamReader
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DeskApiClient @Inject constructor(
    private val securePreferences: SecurePreferences,
    private val authClient: NeonAuthClient,
) {
    private val client = OkHttpTransport.sharedClient
    private val streamClient by lazy {
        OkHttpTransport.sharedClient.newBuilder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .readTimeout(260, TimeUnit.SECONDS)
            .callTimeout(300, TimeUnit.SECONDS)
            .build()
    }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    /**
     * Streams server-side Cloudflare Browser Run turns over Server-Sent Events (POST /desk/chat/stream).
     * Emits: step | frame | tab_update | handoff | done
     */
    suspend fun streamChat(
        threadId: Long,
        turnId: String,
        messages: List<DeskChatMessageWire>,
        existingTabs: List<DeskVisitedTab> = emptyList(),
        seedUrl: String? = null,
        images: List<DeskAttachedImageWire> = emptyList(),
        taskMode: DeskTaskMode = DeskTaskMode.QUICK,
        isContinuation: Boolean = false,
        onCallCreated: (Call) -> Unit = {},
        onEvent: suspend (DeskStreamEvent) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val (baseUrl, token, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Sign in to chat with Desk."))
        val tz = ZoneId.systemDefault().id
        val payload = buildJsonObject {
            put("threadId", threadId)
            put("thread_id", threadId)
            put("turnId", turnId)
            put("task_mode", taskMode.wire)
            put("is_continuation", isContinuation)
            put("timezone", tz)
            if (!seedUrl.isNullOrBlank()) put("seedUrl", seedUrl)
            if (images.isNotEmpty()) {
                put(
                    "images",
                    JsonArray(
                        images.take(3).map { img ->
                            buildJsonObject {
                                put("name", img.name)
                                put("mime_type", img.mimeType)
                                put("data_base64", img.dataBase64)
                            }
                        },
                    ),
                )
            }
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
            if (existingTabs.isNotEmpty()) {
                put(
                    "existingTabs",
                    JsonArray(
                        existingTabs.takeLast(12).map { tab ->
                            buildJsonObject {
                                put("id", tab.id)
                                put("title", tab.title)
                                put("url", tab.url)
                            }
                        },
                    ),
                )
            }
        }

        val req = Request.Builder()
            .url("$baseUrl/desk/chat/stream")
            .addHeader("Authorization", "Bearer $token")
            .addHeader("Accept", "text/event-stream")
            .addHeader("Cache-Control", "no-cache")
            .addHeader("X-Mimore-Timezone", tz)
            .apply {
                if (clientToken.isNotEmpty()) {
                    addHeader("X-Mimore-Client-Token", clientToken)
                    addHeader("X-Mimore-Client-Key", clientToken)
                }
            }
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()

        val call = streamClient.newCall(req)
        if (!currentCoroutineContext().isActive) {
            call.cancel()
            throw CancellationException("Desk stream cancelled before start")
        }
        onCallCreated(call)

        val result = runCatching {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    val errMsg = runCatching {
                        json.parseToJsonElement(errBody).jsonObject["error"]?.jsonPrimitive?.contentOrNull
                    }.getOrNull()
                    throw IllegalStateException(errMsg ?: "Desk request failed (HTTP ${resp.code})")
                }
                val body = resp.body ?: throw IllegalStateException("Empty Desk stream response.")
                val reader = BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8))
                var currentEvent = ""
                val dataBuffer = StringBuilder()

                while (currentCoroutineContext().isActive && !call.isCanceled()) {
                    val line = reader.readLine() ?: break
                    when {
                        line.isEmpty() -> {
                            val eventName = currentEvent.trim()
                            val rawData = dataBuffer.toString().trim()
                            currentEvent = ""
                            dataBuffer.setLength(0)
                            if (eventName.isNotEmpty() && rawData.isNotEmpty()) {
                                parseStreamEvent(eventName, rawData)?.let { onEvent(it) }
                            }
                        }
                        line.startsWith(":") -> Unit // SSE comment/heartbeat
                        line.startsWith("event:") -> currentEvent = line.removePrefix("event:").trim()
                        line.startsWith("data:") -> {
                            if (dataBuffer.isNotEmpty()) dataBuffer.append('\n')
                            dataBuffer.append(line.removePrefix("data:").trimStart())
                        }
                    }
                }
                if (call.isCanceled() || !currentCoroutineContext().isActive) {
                    throw CancellationException("Desk stream stopped")
                }
                val trailingEvent = currentEvent.trim()
                val trailingData = dataBuffer.toString().trim()
                if (trailingEvent.isNotEmpty() && trailingData.isNotEmpty()) {
                    parseStreamEvent(trailingEvent, trailingData)?.let { onEvent(it) }
                }
            }
        }
        result.exceptionOrNull()?.let { ex ->
            if (ex is CancellationException || call.isCanceled() || !currentCoroutineContext().isActive) {
                throw CancellationException("Desk stream stopped")
            }
        }
        result
    }

    private fun parseStreamEvent(eventName: String, rawJson: String): DeskStreamEvent? = runCatching {
        val obj = json.parseToJsonElement(rawJson).jsonObject
        when (eventName) {
            "job" -> DeskStreamEvent.Job(
                jobId = obj["job_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                threadId = obj["thread_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                status = obj["status"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
            "approval_required" -> {
                val aid = obj["approval_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val provider = obj["provider"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val title = obj["action_title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val fields = obj["summary_fields"]?.takeIf { it is JsonArray }?.jsonArray?.mapNotNull { el ->
                    runCatching {
                        val fObj = el.jsonObject
                        com.mimore.app.muse.ApprovalSummaryField(
                            label = fObj["label"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            value = fObj["value"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        )
                    }.getOrNull()
                }.orEmpty()
                if (aid.isNotEmpty()) {
                    DeskStreamEvent.ApprovalRequired(
                        com.mimore.app.muse.DeskApprovalCard(
                            approvalId = aid,
                            provider = provider,
                            actionTitle = title.ifBlank { "Approve action" },
                            summaryFields = fields,
                        ),
                    )
                } else null
            }
            "step" -> DeskStreamEvent.Step(
                stepId = obj["step_id"]?.jsonPrimitive?.intOrNull ?: 0,
                statusText = obj["status_text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                url = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
            "live_session" -> {
                val sid = obj["session_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val viewOnly = obj["view_only_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val interactive = obj["interactive_url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (sid.isNotEmpty() && viewOnly.startsWith("http") && interactive.startsWith("http")) {
                    DeskStreamEvent.LiveSession(
                        sessionId = sid,
                        viewOnlyUrl = viewOnly,
                        interactiveUrl = interactive,
                    )
                } else null
            }
            "challenge_detected" -> {
                val sid = obj["session_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val domain = obj["domain"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val url = obj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val msg = obj["message"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?: "Tap Take control to pass the check, or wait to try another site"
                val windowMs = obj["window_ms"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 12_000L
                if (sid.isNotEmpty()) {
                    DeskStreamEvent.ChallengeDetected(
                        sessionId = sid,
                        domain = domain,
                        url = url,
                        message = msg,
                        windowMs = windowMs,
                    )
                } else null
            }
            "frame" -> DeskStreamEvent.Frame(
                url = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                screenshotBase64 = obj["screenshot_base64"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            )
            "tab_update" -> {
                val tabsArr = obj["tabs"]?.jsonArray.orEmpty()
                val tabs = tabsArr.mapNotNull { el ->
                    runCatching { json.decodeFromJsonElement<DeskVisitedTab>(el) }.getOrNull()
                }
                DeskStreamEvent.TabUpdate(tabs)
            }
            "handoff" -> DeskStreamEvent.Handoff(
                reason = obj["reason"]?.jsonPrimitive?.contentOrNull
                    ?: "Needs your browser — login or CAPTCHA detected.",
                url = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                sessionId = obj["session_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
            )
            "done" -> {
                val sources = obj["sources"]?.jsonArray?.mapNotNull { el ->
                    runCatching { json.decodeFromJsonElement<DeskSourceLink>(el) }.getOrNull()
                }.orEmpty()
                val steps = obj["steps_summary"]?.jsonArray?.mapNotNull { el ->
                    runCatching {
                        val sObj = el.jsonObject
                        val label = sObj["status_text"]?.jsonPrimitive?.contentOrNull
                            ?: sObj["label"]?.jsonPrimitive?.contentOrNull
                            ?: return@runCatching null
                        DeskStepRecord(
                            label = label,
                            url = sObj["url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        )
                    }.getOrNull()
                }.orEmpty()
                val handoff = obj["handoff"]?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.let {
                    runCatching { json.decodeFromJsonElement<DeskHandoffInfo>(it) }.getOrNull()
                }
                val watch = obj["watch"]?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.let {
                    runCatching { json.decodeFromJsonElement<DeskWatchSuggestion>(it) }.getOrNull()
                }
                val followUps = obj["follow_ups"]?.takeIf { it is JsonArray }?.jsonArray?.mapNotNull { el ->
                    el.jsonPrimitive.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                }.orEmpty()
                DeskStreamEvent.Done(
                    replyMarkdown = obj["reply_markdown"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    sources = sources,
                    stepsSummary = steps,
                    error = obj["error"]?.jsonPrimitive?.booleanOrNull ?: false,
                    handoff = handoff,
                    watch = watch,
                    quotaCharged = obj["quota_charged"]?.jsonPrimitive?.booleanOrNull ?: false,
                    threadTitle = obj["thread_title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() },
                    followUps = followUps,
                    taskMode = obj["task_mode"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "quick" },
                    elapsedMs = obj["elapsed_ms"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
                    sourcesCount = obj["sources_count"]?.jsonPrimitive?.intOrNull ?: sources.size,
                    livePagesCount = obj["live_pages_count"]?.jsonPrimitive?.intOrNull ?: 0,
                )
            }
            else -> null
        }
    }.getOrNull()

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

    suspend fun controlSession(
        sessionId: String,
        action: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanId = sessionId.trim()
        val cleanAction = action.trim().lowercase()
        if (cleanId.isEmpty() || cleanAction !in setOf("pause", "resume", "release")) {
            return@withContext Result.failure(IllegalArgumentException("Invalid session control request"))
        }
        val (baseUrl, token, clientToken) = resolveAuth()
            ?: return@withContext Result.failure(IllegalStateException("Sign in required."))
        val payload = buildJsonObject {
            put("session_id", cleanId)
            put("action", cleanAction)
        }
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/desk/session/control")
                .addHeader("Authorization", "Bearer $token")
                .apply {
                    if (clientToken.isNotEmpty()) {
                        addHeader("X-Mimore-Client-Token", clientToken)
                        addHeader("X-Mimore-Client-Key", clientToken)
                    }
                }
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Session control failed (HTTP ${resp.code})")
                }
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
