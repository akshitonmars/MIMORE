package com.mimore.app.brain

import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.intelligence.retrieval.IntelligencePromptContext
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
    val cloudflare: Boolean = false,
    val nvidia: Boolean = false,
    val openrouter: Boolean = false,
)

@Serializable
data class VoiceProvidersCapability(
    @SerialName("gemini_live")
    val geminiLive: Boolean = false,
    @SerialName("gemini_tts")
    val geminiTts: Boolean = false,
    @SerialName("openai_realtime")
    val openaiRealtime: Boolean = false,
    val elevenlabs: Boolean = false,
    val cartesia: Boolean = false,
    val sarvam: Boolean = false,
)

@Serializable
data class BackendHealthResponse(
    val ok: Boolean = false,
    val version: String = "",
    @SerialName("neon_auth_ready")
    val neonAuthReady: Boolean = false,
    @SerialName("neon_database_ready")
    val neonDatabaseReady: Boolean = false,
    @SerialName("google_auth_ready")
    val googleAuthReady: Boolean = false,
    @SerialName("waitlist_ready")
    val waitlistReady: Boolean = false,
    @SerialName("voice_stt_ready")
    val voiceSttReady: Boolean = false,
    @SerialName("voice_live_ready")
    val voiceLiveReady: Boolean = false,
    @SerialName("voice_tts_cloud_ready")
    val voiceTtsCloudReady: Boolean = false,
    @SerialName("voice_provider_primary")
    val voiceProviderPrimary: String = "",
    @SerialName("voice_providers")
    val voiceProviders: VoiceProvidersCapability = VoiceProvidersCapability(),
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

@Serializable
data class ConversationTurnPayload(
    val role: String,
    val text: String,
)

@Serializable
data class LiveSessionConfig(
    val provider: String = "gemini_live",
    val model: String = "",
    @SerialName("voice_name")
    val voiceName: String = "",
    @SerialName("language_code")
    val languageCode: String = "en-IN",
    @SerialName("websocket_url")
    val websocketUrl: String = "",
    @SerialName("ephemeral_token")
    val ephemeralToken: String = "",
    @SerialName("expires_at")
    val expiresAt: String = "",
    @SerialName("sample_rate_in")
    val sampleRateIn: Int = 16_000,
    @SerialName("sample_rate_out")
    val sampleRateOut: Int = 24_000,
    @SerialName("system_instruction")
    val systemInstruction: String = "",
)

data class StreamingSpeechResponse(
    val contentType: String,
    val voiceProvider: String,
    val sampleRateHz: Int,
    val stream: java.io.InputStream,
    val cancelAndClose: () -> Unit,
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

    @Volatile
    var onServerUsageReceived: ((uid: String, snapshot: com.mimore.app.data.usage.UsageSnapshot) -> Unit)? = null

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
            intelligenceContext = request.intelligenceContext,
            taskState = request.taskState,
            idempotencyKey = request.idempotencyKey,
            isCompletionCheck = request.isCompletionCheck,
            perceptionMode = request.perceptionMode,
            discoveredDeepLinks = request.discoveredDeepLinks,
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
                    parsed.usage?.let { flat ->
                        val parsedSnapshot = com.mimore.app.data.usage.UsageSnapshot(
                            plan = flat.tier,
                            dailyUsed = flat.used,
                            dailyLimit = flat.limit,
                            hourlyUsed = flat.hourlyUsed,
                            hourlyLimit = flat.hourlyLimit,
                            maxStepsPerTask = flat.maxStepsPerTask,
                            dailyResetAtMs = runCatching {
                                java.time.Instant.parse(flat.resetsAt).toEpochMilli()
                            }.getOrElse {
                                com.mimore.app.data.usage.UsagePolicy.nextLocalMidnightMs(System.currentTimeMillis())
                            },
                            nextEligibleAtMs = flat.nextEligibleAt?.let {
                                runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull()
                            },
                            limitReason = when (flat.limitReason) {
                                "daily_limit" -> com.mimore.app.data.usage.LimitReason.DAILY_LIMIT
                                "hourly_limit" -> com.mimore.app.data.usage.LimitReason.HOURLY_LIMIT
                                else -> null
                            },
                            syncedWithServer = true,
                        )
                        onServerUsageReceived?.invoke(flat.uid, parsedSnapshot)
                    }
                    val mergedDecision = parsed.decision.copy(
                        spokenAck = parsed.decision.spokenAck.ifBlank { parsed.spokenAck },
                        spokenResult = parsed.decision.spokenResult.ifBlank { parsed.spokenResult },
                    )
                    RoutedModelResult(
                        decision = mergedDecision,
                        providerUsed = parsed.providerUsed.ifBlank { providerName },
                        escalatedToVision = parsed.escalatedToVision,
                        failoverReason = parsed.failoverReason,
                        stepTelemetry = parsed.telemetry,
                    )
                }
                429 -> {
                    val detail = runCatching {
                        AgentPromptBuilder.json.decodeFromString<BackendErrorBody>(response.body).error
                    }.getOrNull()
                    throw ProviderException.RateLimited(providerName, 429, detail?.ifBlank { null } ?: "Backend rate limited (429)")
                }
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
        conversationHistory: List<ConversationTurnPayload> = emptyList(),
        intelligenceContext: IntelligencePromptContext? = null,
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
            conversationHistory = conversationHistory,
            intelligenceContext = intelligenceContext,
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
                429 -> {
                    val detail = runCatching {
                        AgentPromptBuilder.json.decodeFromString<BackendErrorBody>(response.body).error
                    }.getOrNull()
                    throw ProviderException.RateLimited(providerName, 429, detail?.ifBlank { null } ?: "Backend rate limited (429)")
                }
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
        languageStyle: String = "english",
        voicePersona: String = "warm_friend",
        voiceProvider: String = "auto",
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
            languageStyle = languageStyle,
            voicePersona = voicePersona,
            voiceProvider = voiceProvider,
            stream = false,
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

    suspend fun openCloudSpeechStream(
        text: String,
        voiceProfile: String = "calm_female",
        speechRate: Float = 1.0f,
        languageStyle: String = "english",
        voicePersona: String = "warm_friend",
        voiceProvider: String = "auto",
    ): Result<StreamingSpeechResponse> {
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
            languageStyle = languageStyle,
            voicePersona = voicePersona,
            voiceProvider = voiceProvider,
            stream = true,
        )
        return runCatching {
            val response = httpTransport.openBinaryStream(
                url = "$baseUrl/v1/voice/speak?stream=1",
                headers = headers,
                jsonBody = AgentPromptBuilder.json.encodeToString(payload),
            )
            when (response.statusCode) {
                in 200..299 -> {
                    val stream = response.stream
                        ?: throw ProviderException.NetworkOrParse(providerName, "Empty audio stream")
                    val rateMatch = Regex("""rate=(\d+)""", RegexOption.IGNORE_CASE).find(response.contentType)
                    val sr = rateMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 24_000
                    StreamingSpeechResponse(
                        contentType = response.contentType,
                        voiceProvider = response.voiceProvider.ifBlank { "cloud_tts" },
                        sampleRateHz = sr,
                        stream = stream,
                        cancelAndClose = response.cancelAndClose,
                    )
                }
                204 -> throw ProviderException.NotImplemented(providerName, "Quiet mode suppressed audio")
                501 -> throw ProviderException.NotImplemented(providerName, "Cloud TTS not configured")
                429 -> throw ProviderException.RateLimited(providerName, 429, "Cloud TTS rate limited")
                401, 403 -> throw ProviderException.Unauthorized(providerName, response.statusCode, "Backend auth rejected")
                else -> throw ProviderException.NetworkOrParse(
                    providerName,
                    response.errorText.ifBlank { "Cloud TTS stream HTTP ${response.statusCode}" },
                )
            }
        }.recoverCatching { throw AgentPromptBuilder.mapThrowable(providerName, it) }
    }

    suspend fun createLiveVoiceSession(
        voiceProfile: String = "calm_female",
        voicePersona: String = "warm_friend",
        languageStyle: String = "english",
        voiceProvider: String = "auto",
        isDeviceLocked: Boolean = false,
        libraryHints: List<LibraryHintPayload> = emptyList(),
        conversationHistory: List<ConversationTurnPayload> = emptyList(),
    ): Result<LiveSessionConfig> {
        val cfg = configSource.currentConfig()
        val baseUrl = cfg.backendBaseUrl.trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            return Result.failure(ProviderException.Unauthorized(providerName, 400, "Backend URL not configured"))
        }
        val headers = buildHeaders(cfg.clientAccessToken)
        val payload = BackendLiveSessionRequest(
            voiceProfile = voiceProfile,
            voicePersona = voicePersona,
            languageStyle = languageStyle,
            voiceProvider = voiceProvider,
            isDeviceLocked = isDeviceLocked,
            libraryHints = libraryHints,
            conversationHistory = conversationHistory,
        )
        return runCatching {
            val response = httpTransport.postJson(
                url = "$baseUrl/v1/voice/live-session",
                headers = headers,
                jsonBody = AgentPromptBuilder.json.encodeToString(payload),
            )
            when (response.statusCode) {
                in 200..299 -> AgentPromptBuilder.json.decodeFromString<LiveSessionConfig>(response.body)
                501 -> throw ProviderException.NotImplemented(providerName, "Live voice not configured")
                429 -> throw ProviderException.RateLimited(providerName, 429, "Live session rate limited")
                401, 403 -> throw ProviderException.Unauthorized(providerName, response.statusCode, "Backend auth rejected")
                else -> {
                    val detail = runCatching {
                        AgentPromptBuilder.json.decodeFromString<BackendErrorBody>(response.body).error
                    }.getOrNull()
                    throw ProviderException.NetworkOrParse(providerName, detail ?: "Live session HTTP ${response.statusCode}")
                }
            }
        }.recoverCatching { throw AgentPromptBuilder.mapThrowable(providerName, it) }
    }

    private suspend fun buildHeaders(token: String): Map<String, String> {
        val headers = linkedMapOf<String, String>()
        val trimmed = token.trim()
        if (trimmed.isNotEmpty()) {
            headers["X-Mimore-Client-Token"] = trimmed
            headers["X-Mimore-Client-Key"] = trimmed
        }
        headers["X-Mimore-Timezone"] = java.time.ZoneId.systemDefault().id
        val bearer = configSource.getFreshBearerAuthToken().trim()
        if (bearer.isNotEmpty()) {
            headers["Authorization"] = "Bearer $bearer"
        }
        return headers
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
        @SerialName("intelligence_context")
        val intelligenceContext: IntelligencePromptContext? = null,
        @SerialName("task_state")
        val taskState: String = "",
        @SerialName("idempotency_key")
        val idempotencyKey: String = "",
        @SerialName("is_completion_check")
        val isCompletionCheck: Boolean = false,
        @SerialName("perception_mode")
        val perceptionMode: String = "XML_ONLY",
        @SerialName("discovered_deep_links")
        val discoveredDeepLinks: List<String> = emptyList(),
    )

    @Serializable
    private data class InlineUsageDto(
        val uid: String = "",
        val used: Int = 0,
        val limit: Int = 10,
        val remaining: Int = 10,
        val hourlyUsed: Int = 0,
        val hourlyLimit: Int = 3,
        val maxStepsPerTask: Int = 15,
        val tier: String = "free",
        @SerialName("resets_at") val resetsAt: String = "",
        @SerialName("next_eligible_at") val nextEligibleAt: String? = null,
        @SerialName("limit_reason") val limitReason: String? = null,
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
        val telemetry: BackendStepTelemetry? = null,
        val usage: InlineUsageDto? = null,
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
        @SerialName("conversation_history")
        val conversationHistory: List<ConversationTurnPayload> = emptyList(),
        @SerialName("intelligence_context")
        val intelligenceContext: IntelligencePromptContext? = null,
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
        @SerialName("language_style")
        val languageStyle: String = "english",
        @SerialName("voice_persona")
        val voicePersona: String = "warm_friend",
        @SerialName("voice_provider")
        val voiceProvider: String = "auto",
        val stream: Boolean = false,
    )

    @Serializable
    private data class BackendLiveSessionRequest(
        @SerialName("voice_profile")
        val voiceProfile: String = "calm_female",
        @SerialName("voice_persona")
        val voicePersona: String = "warm_friend",
        @SerialName("language_style")
        val languageStyle: String = "english",
        @SerialName("voice_provider")
        val voiceProvider: String = "auto",
        @SerialName("is_device_locked")
        val isDeviceLocked: Boolean = false,
        @SerialName("library_hints")
        val libraryHints: List<LibraryHintPayload> = emptyList(),
        @SerialName("conversation_history")
        val conversationHistory: List<ConversationTurnPayload> = emptyList(),
    )

    @Serializable
    private data class BackendErrorBody(
        val error: String = "",
    )
}
