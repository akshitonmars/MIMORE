package com.mimore.app.brain

import com.mimore.app.data.prefs.BackendConfigSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class BackendProvidersStatus(
    val gemini: Boolean = false,
    val groq: Boolean = false,
    val nvidia: Boolean = false,
    val openrouter: Boolean = false,
)

@Serializable
data class BackendHealthResponse(
    val ok: Boolean = false,
    val version: String = "",
    val providers: BackendProvidersStatus = BackendProvidersStatus(),
)

/**
 * Delegates all LLM routing, API key handling, and 429 failover across
 * Gemini, Groq, NVIDIA NIM, and OpenRouter to Mimore's backend gateway.
 */
@Singleton
class BackendProvider @Inject constructor(
    private val httpTransport: HttpTransport,
    private val configSource: BackendConfigSource,
) : ModelProvider {

    override val providerName: String = "Mimore Backend"
    override val supportsVision: Boolean = true

    suspend fun checkHealth(): Result<BackendHealthResponse> {
        val cfg = configSource.currentConfig()
        val baseUrl = cfg.backendBaseUrl.trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            return Result.failure(
                ProviderException.Unauthorized(providerName, 400, "Backend URL is not configured"),
            )
        }

        val headers = buildHeaders(cfg.clientAccessToken)
        return runCatching {
            val response = httpTransport.getJson("$baseUrl/api/v1/health", headers)
            when (response.statusCode) {
                in 200..299 -> AgentPromptBuilder.json.decodeFromString<BackendHealthResponse>(response.body)
                401, 403 -> throw ProviderException.Unauthorized(providerName, response.statusCode, "Invalid backend client token")
                else -> throw ProviderException.NetworkOrParse(providerName, "Health check HTTP ${response.statusCode}")
            }
        }.recoverCatching { throw AgentPromptBuilder.mapThrowable(providerName, it) }
    }

    override suspend fun generateNextStep(request: ModelRequest): Result<RoutedModelResult> {
        val cfg = configSource.currentConfig()
        val baseUrl = cfg.backendBaseUrl.trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            return Result.failure(
                ProviderException.Unauthorized(
                    providerName,
                    400,
                    "Backend service URL is missing. Configure it in Settings -> Backend Service.",
                ),
            )
        }

        val payload = BackendStepRequest(
            goal = request.goal,
            step = request.step,
            maxSteps = request.maxSteps,
            prunedScreenText = request.prunedScreenText,
            previousActionSummary = request.previousActionSummary,
            stepHistory = request.stepHistory,
            blockedActions = request.blockedActions,
            deviceContext = request.deviceContext,
            screenshotBase64 = request.screenshotJpegBytes
                ?.takeIf { it.isNotEmpty() }
                ?.let { Base64.getEncoder().encodeToString(it) },
            requiresPlanning = request.requiresPlanning,
            isLoopRecovery = request.isLoopRecovery,
        )

        val headers = buildHeaders(cfg.clientAccessToken)

        return runCatching {
            val body = AgentPromptBuilder.json.encodeToString(payload)
            val response = httpTransport.postJson(
                url = "$baseUrl/api/v1/agent-step",
                headers = headers,
                jsonBody = body,
            )
            when (response.statusCode) {
                in 200..299 -> {
                    val parsed = AgentPromptBuilder.json.decodeFromString<BackendStepResponse>(response.body)
                    RoutedModelResult(
                        decision = parsed.decision,
                        providerUsed = parsed.providerUsed.ifBlank { providerName },
                        escalatedToVision = parsed.escalatedToVision,
                        failoverReason = parsed.failoverReason,
                    )
                }
                429 -> throw ProviderException.RateLimited(providerName, 429, "Backend rate limited (429)")
                401, 403 -> throw ProviderException.Unauthorized(providerName, response.statusCode, "Backend auth rejected (${response.statusCode})")
                408, 504 -> throw ProviderException.Timeout(providerName, "Backend timeout (${response.statusCode})")
                else -> {
                    val detail = runCatching {
                        AgentPromptBuilder.json.decodeFromString<BackendErrorBody>(response.body).error
                    }.getOrNull()
                    throw ProviderException.NetworkOrParse(
                        providerName,
                        detail ?: "Backend HTTP ${response.statusCode}: ${response.body.take(180)}",
                    )
                }
            }
        }.recoverCatching { throw AgentPromptBuilder.mapThrowable(providerName, it) }
    }

    private fun buildHeaders(token: String): Map<String, String> {
        val trimmed = token.trim()
        return if (trimmed.isNotEmpty()) {
            mapOf("X-Mimore-Client-Token" to trimmed)
        } else {
            emptyMap()
        }
    }

    @Serializable
    private data class BackendStepRequest(
        val goal: String,
        val step: Int,
        val maxSteps: Int,
        val prunedScreenText: String,
        val previousActionSummary: String = "",
        val stepHistory: List<String> = emptyList(),
        val blockedActions: List<String> = emptyList(),
        val deviceContext: DeviceContextSnapshot? = null,
        val screenshotBase64: String? = null,
        val requiresPlanning: Boolean = false,
        val isLoopRecovery: Boolean = false,
    )

    @Serializable
    private data class BackendStepResponse(
        val decision: AgentDecision,
        val providerUsed: String = "",
        val escalatedToVision: Boolean = false,
        val failoverReason: String? = null,
    )

    @Serializable
    private data class BackendErrorBody(
        val error: String = "",
    )
}
