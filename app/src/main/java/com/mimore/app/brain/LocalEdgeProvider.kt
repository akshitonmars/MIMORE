package com.mimore.app.brain

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Phase 3 placeholder for on-device 3B–4B quantized LLM inference (e.g., MediaPipe / llama.cpp).
 * Deliberately returns NotImplemented so ModelRouter falls back cleanly to cloud providers in Phase 1.
 */
@Singleton
class LocalEdgeProvider @Inject constructor() : ModelProvider {

    override val providerName: String = "LocalEdge (Phase 3 Stub)"
    override val supportsVision: Boolean = false

    override suspend fun generateNextStep(request: ModelRequest): Result<AgentDecision> {
        return Result.failure(
            ProviderException.NotImplemented(
                providerName = providerName,
                message = "On-device 3B–4B inference is reserved for Phase 3; falling back to cloud router.",
            ),
        )
    }
}
