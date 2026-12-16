package com.mimore.app.brain

import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class Tier0ActionOutcome(
    val success: Boolean,
    val detail: String,
)

/**
 * Decouples AgentOrchestrator from Tier 0 OS shortcuts.
 */
interface Tier0Gateway {
    fun resolvePackageHint(goalOrAppName: String): String?
    suspend fun launchApp(appNameOrPackage: String): Tier0ActionOutcome
    suspend fun openSettings(target: String): Tier0ActionOutcome
    suspend fun shareLocalFile(keywordOrPath: String, targetPackage: String?, caption: String?): Tier0ActionOutcome
}

/**
 * Decouples AgentOrchestrator from the Floating Monochrome HUD.
 */
interface HudGateway {
    fun showHud()
    fun hideHud()
    fun publishState(state: AgentRuntimeState)
    suspend fun requestUserConfirmation(prompt: String, detail: String, decision: AgentDecision): Boolean
}

/**
 * Decouples AgentOrchestrator from Room action history persistence.
 */
interface TaskLogSink {
    suspend fun startTask(goal: String): Long
    suspend fun recordStep(
        taskId: Long,
        step: Int,
        packageName: String,
        shortLabel: String,
        thought: String,
        action: String,
        result: String,
        provider: String,
    )
    suspend fun finishTask(taskId: Long, status: String, summary: String)
}

/**
 * Stores AI-captured knowledge/comparisons into Library ONLY when user permission allows.
 */
interface LibrarySink {
    suspend fun saveCapturedItems(
        goal: String,
        items: List<CapturedMemoryCandidate>,
        summaryCards: List<SummaryCard>,
    ): Int
}

@Singleton
class StubLibrarySink @Inject constructor() : LibrarySink {
    override suspend fun saveCapturedItems(
        goal: String,
        items: List<CapturedMemoryCandidate>,
        summaryCards: List<SummaryCard>,
    ): Int = 0
}
