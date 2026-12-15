package com.mimore.app.brain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class Tier0ActionOutcome(
    val success: Boolean,
    val detail: String,
)

/**
 * Decouples AgentOrchestrator from Tier 0 OS shortcuts (implemented in Step 4).
 */
interface Tier0Gateway {
    fun resolvePackageHint(goalOrAppName: String): String?
    suspend fun launchApp(appNameOrPackage: String): Tier0ActionOutcome
    suspend fun shareLocalFile(keywordOrPath: String, targetPackage: String?, caption: String?): Tier0ActionOutcome
}

/**
 * Decouples AgentOrchestrator from the Floating Monochrome HUD (implemented in Step 5).
 */
interface HudGateway {
    fun showHud()
    fun hideHud()
    fun publishState(state: AgentRuntimeState)
    suspend fun requestUserConfirmation(prompt: String, detail: String, decision: AgentDecision): Boolean
}

/**
 * Decouples AgentOrchestrator from Room persistence (implemented in Step 4).
 */
interface TaskLogSink {
    suspend fun startTask(goal: String): Long
    suspend fun recordStep(
        taskId: Long,
        step: Int,
        packageName: String,
        thought: String,
        action: String,
        result: String,
        provider: String,
    )
    suspend fun finishTask(taskId: Long, status: String, summary: String)
}

@Singleton
class StubTier0Gateway @Inject constructor() : Tier0Gateway {
    override fun resolvePackageHint(goalOrAppName: String): String? = null
    override suspend fun launchApp(appNameOrPackage: String): Tier0ActionOutcome =
        Tier0ActionOutcome(false, "Tier 0 gateway not wired yet")
    override suspend fun shareLocalFile(keywordOrPath: String, targetPackage: String?, caption: String?): Tier0ActionOutcome =
        Tier0ActionOutcome(false, "Tier 0 file sharing not wired yet")
}

@Singleton
class StubHudGateway @Inject constructor() : HudGateway {
    val latestState = MutableStateFlow<AgentRuntimeState>(AgentRuntimeState.Idle)
    override fun showHud() = Unit
    override fun hideHud() = Unit
    override fun publishState(state: AgentRuntimeState) {
        latestState.value = state
    }
    override suspend fun requestUserConfirmation(prompt: String, detail: String, decision: AgentDecision): Boolean = false
}

@Singleton
class StubTaskLogSink @Inject constructor() : TaskLogSink {
    override suspend fun startTask(goal: String): Long = System.currentTimeMillis()
    override suspend fun recordStep(
        taskId: Long,
        step: Int,
        packageName: String,
        thought: String,
        action: String,
        result: String,
        provider: String,
    ) = Unit
    override suspend fun finishTask(taskId: Long, status: String, summary: String) = Unit
}
