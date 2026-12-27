package com.mimore.app.brain

import com.mimore.app.data.prefs.BackendConfigSource
import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates between the Phase 3 LocalEdgeProvider stub and Mimore's BackendProvider
 * (which manages Gemini, Groq, NVIDIA NIM, and OpenRouter server-side).
 */
@Singleton
class ModelRouter @Inject constructor(
    private val configSource: BackendConfigSource,
    private val backendProvider: BackendProvider,
    private val localEdgeProvider: LocalEdgeProvider,
) : InferenceGateway {
    override suspend fun routeAndInfer(request: ModelRequest): Result<RoutedModelResult> {
        val cfg = configSource.currentConfig()
        val requiresCloud = request.requiresPlanning ||
            request.hasScreenshot ||
            request.isLoopRecovery ||
            request.isCompletionCheck ||
            request.step <= 1

        var failoverReason: String? = null
        if (cfg.useLocalEdgeStub && !requiresCloud) {
            val localAttempt = localEdgeProvider.generateNextStep(request)
            if (localAttempt.isSuccess) {
                return localAttempt
            }
            failoverReason = "${localEdgeProvider.providerName}: ${localAttempt.exceptionOrNull()?.message}"
        }

        var backendResult = backendProvider.generateNextStep(request)
        if (backendResult.isFailure && isTransientDnsError(backendResult.exceptionOrNull())) {
            delay(600L)
            backendResult = backendProvider.generateNextStep(request)
        }
        return backendResult.map { routed ->
            val combinedFailover = listOfNotNull(failoverReason, routed.failoverReason).joinToString(" -> ").ifBlank { null }
            routed.copy(failoverReason = combinedFailover)
        }
    }

    private fun isTransientDnsError(error: Throwable?): Boolean {
        val msg = error?.message.orEmpty().lowercase()
        return msg.contains("unable to resolve host") ||
            msg.contains("no address associated with hostname") ||
            error?.cause is java.net.UnknownHostException
    }
}
