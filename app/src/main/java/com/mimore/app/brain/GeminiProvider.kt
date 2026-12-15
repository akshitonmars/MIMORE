package com.mimore.app.brain

import com.mimore.app.data.prefs.RouterConfigSource
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GeminiProvider @Inject constructor(
    private val httpTransport: HttpTransport,
    private val configSource: RouterConfigSource,
) : ModelProvider {

    override val providerName: String = "Gemini"
    override val supportsVision: Boolean = true

    override suspend fun generateNextStep(request: ModelRequest): Result<AgentDecision> {
        val config = configSource.currentConfig()
        val apiKey = config.geminiApiKey.trim()
        if (apiKey.isEmpty()) {
            return Result.failure(
                ProviderException.Unauthorized(providerName, 401, "Gemini API key not configured"),
            )
        }

        val model = config.geminiModel.trim().ifEmpty { "gemini-2.5-flash" }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"

        val parts = buildList {
            add(GeminiPart(text = AgentPromptBuilder.buildUserPrompt(request)))
            request.screenshotJpegBytes?.takeIf { it.isNotEmpty() }?.let { bytes ->
                add(
                    GeminiPart(
                        inlineData = GeminiInlineData(
                            mimeType = "image/jpeg",
                            data = Base64.getEncoder().encodeToString(bytes),
                        ),
                    ),
                )
            }
        }

        val payload = GeminiRequest(
            systemInstruction = GeminiContent(
                parts = listOf(GeminiPart(text = AgentPromptBuilder.SYSTEM_PROMPT)),
            ),
            contents = listOf(
                GeminiContent(role = "user", parts = parts),
            ),
            generationConfig = GeminiGenerationConfig(
                temperature = 0.1,
                responseMimeType = "application/json",
            ),
        )

        return runCatching {
            val body = AgentPromptBuilder.json.encodeToString(payload)
            val response = httpTransport.postJson(url = url, jsonBody = body)
            when (response.statusCode) {
                in 200..299 -> {
                    val parsed = AgentPromptBuilder.json.decodeFromString<GeminiResponse>(response.body)
                    val text = parsed.candidates
                        .firstOrNull()
                        ?.content
                        ?.parts
                        ?.firstOrNull { !it.text.isNullOrBlank() }
                        ?.text
                        ?: throw ProviderException.NetworkOrParse(providerName, "Empty Gemini response")
                    AgentPromptBuilder.parseDecision(text, providerName)
                }
                429 -> throw ProviderException.RateLimited(providerName, 429, "Gemini 429 rate limit")
                401, 403 -> throw ProviderException.Unauthorized(providerName, response.statusCode, "Gemini auth failed (${response.statusCode})")
                408, 504 -> throw ProviderException.Timeout(providerName, "Gemini HTTP ${response.statusCode} timeout")
                else -> throw ProviderException.NetworkOrParse(providerName, "Gemini HTTP ${response.statusCode}: ${response.body.take(200)}")
            }
        }.recoverCatching { throw AgentPromptBuilder.mapThrowable(providerName, it) }
    }

    @Serializable
    private data class GeminiRequest(
        @SerialName("system_instruction")
        val systemInstruction: GeminiContent,
        val contents: List<GeminiContent>,
        val generationConfig: GeminiGenerationConfig,
    )

    @Serializable
    private data class GeminiContent(
        val role: String? = null,
        val parts: List<GeminiPart>,
    )

    @Serializable
    private data class GeminiPart(
        val text: String? = null,
        @SerialName("inline_data")
        val inlineData: GeminiInlineData? = null,
    )

    @Serializable
    private data class GeminiInlineData(
        @SerialName("mime_type")
        val mimeType: String,
        val data: String,
    )

    @Serializable
    private data class GeminiGenerationConfig(
        val temperature: Double,
        val responseMimeType: String,
    )

    @Serializable
    private data class GeminiResponse(
        val candidates: List<GeminiCandidate> = emptyList(),
    )

    @Serializable
    private data class GeminiCandidate(
        val content: GeminiContent? = null,
    )
}
