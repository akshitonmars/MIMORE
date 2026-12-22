package com.mimore.app.brain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Detailed per-step execution trace kept strictly on-device in memory for
 * thorough debugging via the Settings -> Debug Benchmark copy-log tool.
 */
data class StepDebugTrace(
    val step: Int,
    val stepMs: Long = 0L,
    val packageName: String = "",
    val navState: String = "",
    val perceptionMode: String = "",
    val nodeCount: Int = 0,
    val clickableCount: Int = 0,
    val ocrEnrichedCount: Int = 0,
    val screenshotBytes: Int = 0,
    val estimatedTokens: Int = 0,
    val providerUsed: String = "",
    val failoverReason: String = "",
    val backendLatencyMs: Long = 0L,
    val backendMaxTokens: Int = 0,
    val backendAttempts: List<ProviderAttemptTelemetry> = emptyList(),
    val blockedActions: List<String> = emptyList(),
    val actionSignature: String = "",
    val shortLabel: String = "",
    val thought: String = "",
    val expectedOutcome: String = "",
    val executionDetail: String = "",
    val verificationStatus: String = "",
    val verificationSummary: String = "",
    val loopGuardNote: String = "",
)

/**
 * Per-run execution summary & deep step trace stored strictly on-device.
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
    val goal: String = "",
    val forcedModeOverride: String? = null,
    val steps: List<StepDebugTrace> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis(),
) {
    fun formatDebugReport(appVersion: String = ""): String = buildString {
        val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(timestampMs))
        appendLine("=== MIMORE DEBUG LOG #${taskId % 10000} ===")
        if (appVersion.isNotBlank()) appendLine("App: $appVersion")
        appendLine("Time: $dateStr")
        if (goal.isNotBlank()) appendLine("Goal: $goal")
        appendLine("Outcome: $outcome")
        appendLine("Mode: $perceptionMode (override=${forcedModeOverride ?: "AUTO"})")
        appendLine("Final Provider: $providerUsed")
        appendLine("Stats: steps=$stepCount | avgStep=${avgStepMs}ms | total=${totalMs}ms | loops=$loopGuardTriggers")
        if (failoverReason.isNotBlank()) {
            appendLine("Failover Chain: $failoverReason")
        }
        if (steps.isEmpty()) {
            appendLine("Steps: (none recorded)")
        } else {
            appendLine("--- STEPS (${steps.size}) ---")
            for (s in steps) {
                appendLine()
                appendLine("[Step ${s.step}] ${s.perceptionMode} | ${s.stepMs}ms | pkg=${s.packageName.ifBlank { "-" }} | nav=${s.navState.ifBlank { "-" }}")
                appendLine("  Tree: nodes=${s.nodeCount} clickable=${s.clickableCount} ocr=${s.ocrEnrichedCount} tokens~${s.estimatedTokens} screenshot=${s.screenshotBytes}B")
                appendLine("  Provider: ${s.providerUsed.ifBlank { "-" }} (backend=${s.backendLatencyMs}ms, maxTok=${s.backendMaxTokens})")
                if (s.failoverReason.isNotBlank()) {
                    appendLine("  Failover: ${s.failoverReason}")
                }
                if (s.backendAttempts.isNotEmpty()) {
                    appendLine("  Attempts (${s.backendAttempts.size}):")
                    s.backendAttempts.forEachIndexed { idx, a ->
                        val statusTag = if (a.ok) "OK" else "FAIL HTTP ${a.status ?: "?"}${if (a.permanent) " [PERM]" else ""}"
                        val errPart = if (a.error.isNotBlank()) " | err=${a.error.take(120)}" else ""
                        appendLine("    ${idx + 1}. ${a.provider} (${a.model}) try#${a.attempt + 1} -> $statusTag | ${a.latencyMs}ms | maxTok=${a.maxTokens}$errPart")
                    }
                }
                if (s.blockedActions.isNotEmpty()) {
                    appendLine("  Blocked: ${s.blockedActions.joinToString(", ")}")
                }
                if (s.actionSignature.isNotBlank()) {
                    appendLine("  Action: ${s.actionSignature}${if (s.shortLabel.isNotBlank()) " (${s.shortLabel})" else ""}")
                }
                if (s.thought.isNotBlank()) {
                    appendLine("  Thought: ${s.thought}")
                }
                if (s.expectedOutcome.isNotBlank()) {
                    appendLine("  Expected: ${s.expectedOutcome}")
                }
                if (s.loopGuardNote.isNotBlank()) {
                    appendLine("  LoopGuard: ${s.loopGuardNote}")
                }
                if (s.executionDetail.isNotBlank()) {
                    appendLine("  Exec: ${s.executionDetail}")
                }
                if (s.verificationStatus.isNotBlank() || s.verificationSummary.isNotBlank()) {
                    appendLine("  Verify: [${s.verificationStatus}] ${s.verificationSummary}")
                }
            }
        }
        appendLine("=== END LOG #${taskId % 10000} ===")
    }
}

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

    fun formatAllReports(appVersion: String = ""): String {
        val runs = _recentRuns.value
        if (runs.isEmpty()) return "No Mimore debug logs recorded yet."
        return runs.joinToString("\n\n") { it.formatDebugReport(appVersion) }
    }

    fun clear() {
        _recentRuns.value = emptyList()
    }

    companion object {
        private const val MAX_STORED_RUNS = 30
    }
}
