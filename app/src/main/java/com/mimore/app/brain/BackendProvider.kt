package com.mimore.app.brain

import com.mimore.app.data.prefs.BackendConfigSource
import kotlinx.serialization.SerialName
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
    @SerialName("voice_stt_ready")
    val voiceSttReady: Boolean = false,
    @SerialName("voice_tts_cloud_ready")
    val voiceTtsCloudReady: Boolean = false,
    val providers: BackendProvidersStatus = BackendProvidersStatus(),
)

enum class IntentExecutionTier {
    TIER_A_LOCKSCREEN_SAFE,
    TIER_B_REQUIRES_UNLOCK,
    ;

    companion object {
        fun fromWire(value: String?): IntentExecutionTier {
            return if (value.equals("TIER_A_LOCKSCREEN_SAFE", ignoreCase = true)) {
                TIER_A_LOCKSCREEN_SAFE
            } else {
                TIER_B_REQUIRES_UNLOCK
            }
        }
    }
}

data class IntentPlanResult(
    val executionTier: IntentExecutionTier,
    val targetApp: String?,
    val spokenAck: String,
    val spokenResult: String,
    val providerUsed: String,
)

@Serializable
data class VoiceTranscribeResult(
    val text: String = "",
    @SerialName("detected_language")
    val detectedLanguage: String = "en",
    val provider: String = "",
    @SerialName("latency_ms")
    val latencyMs: Long = 0L,
)

@Serializable
data class LibraryHintPayload(
    val title: String,
    val content: String,
    val category: String = "fact",
    @SerialName("source_app")
    val sourceApp: String = "",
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
            isDeviceLocked = request.isDeviceLocked,
            voicePersona = request.voicePersona,
            languageStyle = request.languageStyle,
            inputMode = request.inputMode,
            isCompletionCheck = request.isCompletionCheck,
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
                    val mergedDecision = parsed.decision.copy(
                        spokenAck = parsed.decision.spokenAck.ifBlank { parsed.spokenAck },
                        spokenResult = parsed.decision.spokenResult.ifBlank { parsed.spokenResult },
                    )
                    RoutedModelResult(
                        decision = mergedDecision,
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

    suspend fun planIntent(
        goal: String,
        isDeviceLocked: Boolean,
        voicePersona: String,
        languageStyle: String,
        inputMode: String = "voice",
        libraryHints: List<LibraryHintPayload> = emptyList(),
        deviceContext: DeviceContextSnapshot? = null,
    ): Result<IntentPlanResult> {
        val cfg = configSource.currentConfig()
        val baseUrl = cfg.backendBaseUrl.trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            return Result.failure(ProviderException.Unauthorized(providerName, 400, "Backend URL not configured"))
        }
        val headers = buildHeaders(cfg.clientAccessToken)
        val payload = BackendPlanRequest(
            goal = goal,
            isDeviceLocked = isDeviceLocked,
            voicePersona = voicePersona,
            languageStyle = languageStyle,
            inputMode = inputMode,
            libraryHints = libraryHints,
            deviceContext = deviceContext,
        )
        return runCatching {
            val response = httpTransport.postJson(
                url = "$baseUrl/v1/agent/plan",
                headers = headers,
                jsonBody = AgentPromptBuilder.json.encodeToString(payload),
            )
            when (response.statusCode) {
                in 200..299 -> {
                    val parsed = AgentPromptBuilder.json.decodeFromString<BackendPlanResponse>(response.body)
                    IntentPlanResult(
                        executionTier = IntentExecutionTier.fromWire(parsed.executionTier),
                        targetApp = parsed.targetApp,
                        spokenAck = parsed.spokenAck,
                        spokenResult = parsed.spokenResult,
                        providerUsed = parsed.providerUsed.ifBlank { providerName },
                    )
                }
                429 -> throw ProviderException.RateLimited(providerName, 429, "Backend rate limited (429)")
                401, 403 -> throw ProviderException.Unauthorized(providerName, response.statusCode, "Backend auth rejected (${response.statusCode})")
                else -> {
                    val detail = runCatching {
                        AgentPromptBuilder.json.decodeFromString<BackendErrorBody>(response.body).error
                    }.getOrNull()
                    throw ProviderException.NetworkOrParse(providerName, detail ?: "Plan HTTP ${response.statusCode}")
                }
            }
        }.recoverCatching { throw AgentPromptBuilder.mapThrowable(providerName, it) }
    }

    suspend fun transcribeAudio(
        wavBytes: ByteArray,
        languageHint: String = "auto",
        mimeType: String = "audio/wav",
        filename: String = "command.wav",
    ): Result<VoiceTranscribeResult> {
        val cfg = configSource.currentConfig()
        val baseUrl = cfg.backendBaseUrl.trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            return Result.failure(ProviderException.Unauthorized(providerName, 400, "Backend URL not configured"))
        }
        val headers = buildHeaders(cfg.clientAccessToken)
        return runCatching {
            val response = httpTransport.postMultipartAudio(
                url = "$baseUrl/v1/voice/transcribe",
                headers = headers,
                audioBytes = wavBytes,
                filename = filename,
                mimeType = mimeType,
                fields = mapOf("language_hint" to languageHint),
            )
            when (response.statusCode) {
                in 200..299 -> AgentPromptBuilder.json.decodeFromString<VoiceTranscribeResult>(response.body)
                429 -> throw ProviderException.RateLimited(providerName, 429, "Voice STT rate limited (429)")
                401, 403 -> throw ProviderException.Unauthorized(providerName, response.statusCode, "Backend auth rejected (${response.statusCode})")
                else -> {
                    val detail = runCatching {
                        AgentPromptBuilder.json.decodeFromString<BackendErrorBody>(response.body).error
                    }.getOrNull()
                    throw ProviderException.NetworkOrParse(providerName, detail ?: "STT HTTP ${response.statusCode}")
                }
            }
        }.recoverCatching { throw AgentPromptBuilder.mapThrowable(providerName, it) }
    }

    suspend fun synthesizeCloudSpeech(
        text: String,
        voiceProfile: String = "calm_female",
        speechRate: Float = 1.0f,
    ): Result<ByteArray> {
        val cfg = configSource.currentConfig()
        val baseUrl = cfg.backendBaseUrl.trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            return Result.failure(ProviderException.Unauthorized(providerName, 400, "Backend URL not configured"))
        }
        val headers = buildHeaders(cfg.clientAccessToken)
        val payload = BackendSpeakRequest(
            text = text,
            voiceProfile = voiceProfile,
            speechRate = speechRate,
        )
        return runCatching {
            val response = httpTransport.postBinary(
                url = "$baseUrl/v1/voice/speak",
                headers = headers,
                jsonBody = AgentPromptBuilder.json.encodeToString(payload),
            )
            when (response.statusCode) {
                in 200..299 -> response.bytes
                501 -> throw ProviderException.NotImplemented(providerName, "Cloud TTS not configured")
                401, 403 -> throw ProviderException.Unauthorized(providerName, response.statusCode, "Backend auth rejected")
                else -> throw ProviderException.NetworkOrParse(providerName, "Cloud TTS HTTP ${response.statusCode}")
            }
        }.recoverCatching { throw AgentPromptBuilder.mapThrowable(providerName, it) }
    }

    private fun buildHeaders(token: String): Map<String, String> {
        val trimmed = token.trim()
        return if (trimmed.isNotEmpty()) {
            mapOf(
                "X-Mimore-Client-Token" to trimmed,
                "X-Mimore-Client-Key" to trimmed,
            )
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
        @SerialName("is_device_locked")
        val isDeviceLocked: Boolean = false,
        @SerialName("voice_persona")
        val voicePersona: String = "warm_friend",
        @SerialName("language_style")
        val languageStyle: String = "english",
        @SerialName("input_mode")
        val inputMode: String = "text",
        @SerialName("is_completion_check")
        val isCompletionCheck: Boolean = false,
    )

    @Serializable
    private data class BackendStepResponse(
        val decision: AgentDecision,
        val providerUsed: String = "",
        val escalatedToVision: Boolean = false,
        val failoverReason: String? = null,
        @SerialName("spoken_ack")
        val spokenAck: String = "",
        @SerialName("spoken_result")
        val spokenResult: String = "",
    )

    @Serializable
    private data class BackendPlanRequest(
        val goal: String,
        @SerialName("is_device_locked")
        val isDeviceLocked: Boolean = false,
        @SerialName("voice_persona")
        val voicePersona: String = "warm_friend",
        @SerialName("language_style")
        val languageStyle: String = "english",
        @SerialName("input_mode")
        val inputMode: String = "voice",
        @SerialName("library_hints")
        val libraryHints: List<LibraryHintPayload> = emptyList(),
        val deviceContext: DeviceContextSnapshot? = null,
    )

    @Serializable
    private data class BackendPlanResponse(
        @SerialName("execution_tier")
        val executionTier: String = "TIER_B_REQUIRES_UNLOCK",
        @SerialName("target_app")
        val targetApp: String? = null,
        @SerialName("spoken_ack")
        val spokenAck: String = "",
        @SerialName("spoken_result")
        val spokenResult: String = "",
        val providerUsed: String = "",
    )

    @Serializable
    private data class BackendSpeakRequest(
        val text: String,
        @SerialName("voice_profile")
        val voiceProfile: String = "calm_female",
        @SerialName("speech_rate")
        val speechRate: Float = 1.0f,
    )

    @Serializable
    private data class BackendErrorBody(
        val error: String = "",
    )
}
