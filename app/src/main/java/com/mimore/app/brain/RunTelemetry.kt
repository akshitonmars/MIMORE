package com.mimore.app.brain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Privacy-safe per-run telemetry metadata ONLY.
 * Never records raw screenshots, user prompts, screen text, or PII.
 */
data class RunTelemetrySummary(
    val taskId: Long,
    val perceptionMode: String,
    val providerUsed: String,
    val stepCount: Int,
    val avgStepMs: Long,
    val totalMs: Long,
    val loopGuardTriggers: Int,
    val outcome: String,
    val failoverReason: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
)

@Singleton
class RunTelemetryCollector @Inject constructor() {
    private val _recentRuns = MutableStateFlow<List<RunTelemetrySummary>>(emptyList())
    val recentRuns: StateFlow<List<RunTelemetrySummary>> = _recentRuns.asStateFlow()

    @Volatile
    var forcedPerceptionModeOverride: String? = null // null = AUTO, "XML_ONLY", "SOM_VISION"

    fun record(summary: RunTelemetrySummary) {
        val current = _recentRuns.value
        _recentRuns.value = (listOf(summary) + current).take(MAX_STORED_RUNS)
    }

    fun clear() {
        _recentRuns.value = emptyList()
    }

    companion object {
        private const val MAX_STORED_RUNS = 30
    }
}
