package com.mimore.app.brain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

data class OpenAiEndpointConfig(
    val label: String,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val visionEnabled: Boolean = false,
)

/**
 * Reusable OpenAI-compatible chat-completions provider supporting Groq,
 * NVIDIA NIM, Together, OpenRouter, or self-hosted endpoints via config.
 */
class OpenAiCompatibleProvider(
    private val httpTransport: HttpTransport,
    private val configProvider: () -> OpenAiEndpointConfig?,
) : ModelProvider {

    override val providerName: String
        get() = configProvider()?.label ?: "OpenAI-Compatible"

    override val supportsVision: Boolean
        get() = configProvider()?.visionEnabled == true

    override suspend fun generateNextStep(request: ModelRequest): Result<AgentDecision> {
        val cfg = configProvider()
            ?: return Result.failure(
                ProviderException.Unauthorized(providerName, 401, "Endpoint config missing"),
            )

        val apiKey = cfg.apiKey.trim()
        val baseUrl = cfg.baseUrl.trim().trimEnd('/')
        val model = cfg.model.trim()
        if (apiKey.isEmpty() || baseUrl.isEmpty() || model.isEmpty()) {
            return Result.failure(
                ProviderException.Unauthorized(cfg.label, 401, "${cfg.label} API key/URL/model not configured"),
            )
        }

        val endpointUrl = if (baseUrl.endsWith("/chat/completions")) {
            baseUrl
        } else {
            "$baseUrl/chat/completions"
        }

        val payload = ChatCompletionsRequest(
            model = model,
            temperature = 0.1,
            responseFormat = ResponseFormat(type = "json_object"),
            messages = listOf(
                ChatMessage(role = "system", content = AgentPromptBuilder.SYSTEM_PROMPT),
                ChatMessage(role = "user", content = AgentPromptBuilder.buildUserPrompt(request)),
            ),
        )

        return runCatching {
            val body = AgentPromptBuilder.json.encodeToString(payload)
            val response = httpTransport.postJson(
                url = endpointUrl,
                headers = mapOf("Authorization" to "Bearer $apiKey"),
                jsonBody = body,
            )
            when (response.statusCode) {
                in 200..299 -> {
                    val parsed = AgentPromptBuilder.json.decodeFromString<ChatCompletionsResponse>(response.body)
                    val content = parsed.choices.firstOrNull()?.message?.content
                        ?: throw ProviderException.NetworkOrParse(cfg.label, "Empty chat completion choices")
                    AgentPromptBuilder.parseDecision(content, cfg.label)
                }
                429 -> throw ProviderException.RateLimited(cfg.label, 429, "${cfg.label} HTTP 429 rate limited")
                401, 403 -> throw ProviderException.Unauthorized(cfg.label, response.statusCode, "${cfg.label} auth failed (${response.statusCode})")
                408, 504 -> throw ProviderException.Timeout(cfg.label, "${cfg.label} HTTP ${response.statusCode} timeout")
                else -> throw ProviderException.NetworkOrParse(cfg.label, "${cfg.label} HTTP ${response.statusCode}: ${response.body.take(200)}")
            }
        }.recoverCatching { throw AgentPromptBuilder.mapThrowable(cfg.label, it) }
    }

    @Serializable
    private data class ChatCompletionsRequest(
        val model: String,
        val temperature: Double,
        @SerialName("response_format")
        val responseFormat: ResponseFormat,
        val messages: List<ChatMessage>,
    )

    @Serializable
    private data class ResponseFormat(
        val type: String,
    )

    @Serializable
    private data class ChatMessage(
        val role: String,
        val content: String,
    )

    @Serializable
    private data class ChatCompletionsResponse(
        val choices: List<Choice> = emptyList(),
    )

    @Serializable
    private data class Choice(
        val message: ChatMessage? = null,
    )
}
