package com.mimore.app.brain

import com.mimore.app.intelligence.retrieval.IntelligencePromptContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException

data class ModelRequest(
    val goal: String,
    val step: Int,
    val maxSteps: Int,
    val prunedScreenText: String,
    val previousActionSummary: String = "",
    val stepHistory: List<String> = emptyList(),
    val blockedActions: List<String> = emptyList(),
    val deviceContext: DeviceContextSnapshot? = null,
    val screenshotJpegBytes: ByteArray? = null,
    val requiresPlanning: Boolean = false,
    val isLoopRecovery: Boolean = false,
    val isDeviceLocked: Boolean = false,
    val voicePersona: String = "warm_friend",
    val languageStyle: String = "english",
    val inputMode: String = "text",
    val intelligenceContext: IntelligencePromptContext? = null,
    val taskState: String = "",
    val idempotencyKey: String = "",
    val isCompletionCheck: Boolean = false,
    val perceptionMode: String = "XML_ONLY",
    val discoveredDeepLinks: List<String> = emptyList(),
) {
    val hasScreenshot: Boolean get() = screenshotJpegBytes != null && screenshotJpegBytes.isNotEmpty()
}

@Serializable
data class ProviderAttemptTelemetry(
    val provider: String = "",
    val model: String = "",
    val attempt: Int = 0,
    val ok: Boolean = false,
    val status: Int? = null,
    val permanent: Boolean = false,
    val latencyMs: Long = 0L,
    val maxTokens: Int = 0,
    val error: String = "",
)

@Serializable
data class BackendStepTelemetry(
    val latencyMs: Long = 0L,
    val maxTokens: Int = 0,
    val attempts: List<ProviderAttemptTelemetry> = emptyList(),
)

data class RoutedModelResult(
    val decision: AgentDecision,
    val providerUsed: String,
    val escalatedToVision: Boolean,
    val failoverReason: String? = null,
    val stepTelemetry: BackendStepTelemetry? = null,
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
    suspend fun generateNextStep(request: ModelRequest): Result<RoutedModelResult>
}

interface HttpTransport {
    suspend fun getJson(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): HttpResult

    suspend fun postJson(
        url: String,
        headers: Map<String, String> = emptyMap(),
        jsonBody: String,
    ): HttpResult

    suspend fun postMultipartAudio(
        url: String,
        headers: Map<String, String> = emptyMap(),
        audioBytes: ByteArray,
        filename: String = "command.wav",
        mimeType: String = "audio/wav",
        fields: Map<String, String> = emptyMap(),
    ): HttpResult = HttpResult(501, """{"error":"Multipart upload not implemented"}""")

    suspend fun postBinary(
        url: String,
        headers: Map<String, String> = emptyMap(),
        jsonBody: String,
    ): HttpBinaryResult = HttpBinaryResult(501, "", ByteArray(0), "")

    suspend fun openBinaryStream(
        url: String,
        headers: Map<String, String> = emptyMap(),
        jsonBody: String,
    ): HttpStreamResult = HttpStreamResult(
        statusCode = 501,
        contentType = "",
        voiceProvider = "",
        stream = null,
        errorText = "Binary streaming not implemented",
    )
}

data class HttpResult(
    val statusCode: Int,
    val body: String,
)

data class HttpBinaryResult(
    val statusCode: Int,
    val contentType: String,
    val bytes: ByteArray,
    val errorText: String = "",
)

data class HttpStreamResult(
    val statusCode: Int,
    val contentType: String,
    val voiceProvider: String = "",
    val stream: InputStream? = null,
    val errorText: String = "",
    val cancelAndClose: () -> Unit = {},
)

object AgentPromptBuilder {
    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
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
