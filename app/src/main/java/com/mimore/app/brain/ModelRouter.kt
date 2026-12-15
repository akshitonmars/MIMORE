package com.mimore.app.brain

import com.mimore.app.data.prefs.RouterConfigSource
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Routes fast XML steps to the configured fast text provider, escalates multimodal
 * planning/screenshot/loop-recovery steps to Gemini, and automatically fails over
 * on HTTP 429 or timeouts.
 */
@Singleton
class ModelRouter @Inject constructor(
    private val configSource: RouterConfigSource,
    private val geminiProvider: GeminiProvider,
    private val localEdgeProvider: LocalEdgeProvider,
    private val httpTransport: HttpTransport,
) {
    private val fastOpenAiProvider = OpenAiCompatibleProvider(httpTransport) {
        val cfg = configSource.currentConfig()
        if (cfg.hasFastProvider) {
            OpenAiEndpointConfig(
                label = "FastText (${cfg.fastModel})",
                baseUrl = cfg.fastBaseUrl,
                apiKey = cfg.fastApiKey,
                model = cfg.fastModel,
            )
        } else {
            null
        }
    }

    private val backupOpenAiProvider = OpenAiCompatibleProvider(httpTransport) {
        val cfg = configSource.currentConfig()
        if (cfg.hasBackupProvider) {
            OpenAiEndpointConfig(
                label = "BackupText (${cfg.backupModel})",
                baseUrl = cfg.backupBaseUrl,
                apiKey = cfg.backupApiKey,
                model = cfg.backupModel,
            )
        } else {
            null
        }
    }

    suspend fun routeAndInfer(request: ModelRequest): Result<RoutedModelResult> {
        val cfg = configSource.currentConfig()
        val requiresMultimodalOrPlanning = request.requiresPlanning ||
            request.hasScreenshot ||
            request.isLoopRecovery ||
            request.step <= 1

        val orderedProviders = buildProviderChain(cfg, requiresMultimodalOrPlanning)
        if (orderedProviders.isEmpty()) {
            return Result.failure(
                ProviderException.Unauthorized("ModelRouter", 401, "No API key configured. Open Settings to add a Gemini or Fast provider key."),
            )
        }

        var failoverReason: String? = null
        var lastError: Throwable? = null

        for ((index, provider) in orderedProviders.withIndex()) {
            val result = provider.generateNextStep(request)
            if (result.isSuccess) {
                return Result.success(
                    RoutedModelResult(
                        decision = result.getOrThrow(),
                        providerUsed = provider.providerName,
                        escalatedToVision = request.hasScreenshot && provider.supportsVision,
                        failoverReason = if (index > 0) failoverReason else null,
                    ),
                )
            }

            val err = result.exceptionOrNull()
            lastError = err
            val shouldFailover = err is ProviderException.RateLimited ||
                err is ProviderException.Timeout ||
                err is ProviderException.NotImplemented ||
                err is ProviderException.NetworkOrParse

            if (shouldFailover && index < orderedProviders.lastIndex) {
                failoverReason = "${provider.providerName}: ${err?.message}"
                continue
            }
            break
        }

        return Result.failure(
            lastError ?: ProviderException.NetworkOrParse("ModelRouter", "All providers failed"),
        )
    }

    private fun buildProviderChain(
        cfg: com.mimore.app.data.prefs.ModelRouterConfig,
        requiresMultimodalOrPlanning: Boolean,
    ): List<ModelProvider> {
        val chain = mutableListOf<ModelProvider>()

        if (cfg.useLocalEdgeStub && !requiresMultimodalOrPlanning) {
            chain += localEdgeProvider
        }

        if (requiresMultimodalOrPlanning) {
            if (cfg.hasGeminiKey) chain += geminiProvider
            if (cfg.hasFastProvider && !cfg.preferFastTextProvider.not()) chain += fastOpenAiProvider
            if (cfg.hasBackupProvider) chain += backupOpenAiProvider
        } else {
            if (cfg.preferFastTextProvider && cfg.hasFastProvider) {
                chain += fastOpenAiProvider
                if (cfg.hasBackupProvider) chain += backupOpenAiProvider
                if (cfg.hasGeminiKey) chain += geminiProvider
            } else {
                if (cfg.hasGeminiKey) chain += geminiProvider
                if (cfg.hasFastProvider) chain += fastOpenAiProvider
                if (cfg.hasBackupProvider) chain += backupOpenAiProvider
            }
        }

        return chain.distinctBy { it.providerName }
    }
}
