package com.mimore.app.brain

import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.SocketTimeoutException

data class ModelRequest(
    val goal: String,
    val step: Int,
    val maxSteps: Int,
    val prunedScreenText: String,
    val previousActionSummary: String = "",
    val screenshotJpegBytes: ByteArray? = null,
    val requiresPlanning: Boolean = false,
    val isLoopRecovery: Boolean = false,
) {
    val hasScreenshot: Boolean get() = screenshotJpegBytes != null && screenshotJpegBytes.isNotEmpty()
}

data class RoutedModelResult(
    val decision: AgentDecision,
    val providerUsed: String,
    val escalatedToVision: Boolean,
    val failoverReason: String? = null,
)

sealed class ProviderException(
    val providerName: String,
    override val message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    class RateLimited(providerName: String, val statusCode: Int = 429, message: String = "HTTP 429 rate limited") :
        ProviderException(providerName, message)

    class Timeout(providerName: String, message: String = "Provider request timed out", cause: Throwable? = null) :
        ProviderException(providerName, message, cause)

    class Unauthorized(providerName: String, val statusCode: Int, message: String) :
        ProviderException(providerName, message)

    class NotImplemented(providerName: String, message: String = "Provider not implemented in Phase 1") :
        ProviderException(providerName, message)

    class NetworkOrParse(providerName: String, message: String, cause: Throwable? = null) :
        ProviderException(providerName, message, cause)
}

interface ModelProvider {
    val providerName: String
    val supportsVision: Boolean
    suspend fun generateNextStep(request: ModelRequest): Result<AgentDecision>
}

interface HttpTransport {
    suspend fun postJson(
        url: String,
        headers: Map<String, String> = emptyMap(),
        jsonBody: String,
    ): HttpResult
}

data class HttpResult(
    val statusCode: Int,
    val body: String,
)

object AgentPromptBuilder {
    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    const val SYSTEM_PROMPT = """You are Mimore, a calm, deterministic Android OS operator.
You observe a pruned accessibility UI tree (where sensitive PII is already redacted) and output ONE strict JSON action per step.
Rules:
1. Output ONLY valid JSON matching this schema:
{"thought":"1 short sentence","action":"tap|type|scroll|back|home|open_app|share_file|ask_user|done","node_id":12,"text":"optional","direction":"up|down","summary_cards":[]}
2. If an unwanted promo modal, cookie prompt, or rating dialog blocks the target app, dismiss it first (tap Skip/Close/Not Now/Maybe Later or action "back").
3. Never tap final Pay/Order/Send/Delete buttons without verifying context; Mimore's permission guard handles confirmation.
4. For open_app, put the app name or Android package name in "text".
5. For tap/type, supply the integer "node_id" from the current screen.
6. When the goal is complete, return action "done" and populate "summary_cards" with concise comparison rows if applicable:
[{"title":"Name","subtitle":"Details","meta":"Price · ETA","action_label":"Open","target_package":"com.package"}]"""

    fun buildUserPrompt(request: ModelRequest): String {
        return buildString {
            append("GOAL: ").append(request.goal).append('\n')
            append("STEP: ").append(request.step).append('/').append(request.maxSteps).append('\n')
            if (request.previousActionSummary.isNotBlank()) {
                append("LAST_ACTION: ").append(request.previousActionSummary).append('\n')
            }
            if (request.isLoopRecovery) {
                append("WARNING: Previous action produced no screen change. Pick an alternative element, dismiss any overlay, or scroll.\n")
            }
            append("SCREEN:\n").append(request.prunedScreenText)
        }
    }

    fun parseDecision(rawText: String, providerName: String): AgentDecision {
        val cleaned = rawText.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val jsonPayload = if (cleaned.startsWith("{")) {
            cleaned
        } else {
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start >= 0 && end > start) {
                cleaned.substring(start, end + 1)
            } else {
                throw ProviderException.NetworkOrParse(providerName, "No JSON object found in model output")
            }
        }

        return runCatching {
            json.decodeFromString<AgentDecision>(jsonPayload)
        }.getOrElse { err ->
            throw ProviderException.NetworkOrParse(providerName, "Failed to parse AgentDecision JSON: ${err.message}", err)
        }
    }

    fun mapThrowable(providerName: String, throwable: Throwable): ProviderException {
        return when (throwable) {
            is ProviderException -> throwable
            is SocketTimeoutException -> ProviderException.Timeout(providerName, "Socket timeout", throwable)
            is IOException -> ProviderException.NetworkOrParse(providerName, throwable.message ?: "I/O error", throwable)
            else -> ProviderException.NetworkOrParse(providerName, throwable.message ?: "Unexpected error", throwable)
        }
    }
}
