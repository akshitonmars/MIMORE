package com.mimore.app.brain

import com.mimore.app.perception.PrunedScreen

sealed interface LoopDecision {
    data object Proceed : LoopDecision
    data class ForceRecovery(val reason: String, val fallbackAction: AgentDecision?) : LoopDecision
    data class GracefulStop(val reason: String) : LoopDecision
}

/**
 * Pure execution-state tracker preventing repetitive action loops, stale promo
 * clicks, and unprogressing UI states.
 */
class ExecutionStateTracker {

    private val blockedActionsByScreen = LinkedHashMap<String, MutableSet<String>>()
    private val dismissedPromoFingerprints = HashSet<String>()
    private val recentSteps = ArrayDeque<String>()

    private var lastScreenHash: String? = null
    private var lastStructuralFingerprint: String? = null
    private var lastActionSignature: String? = null
    private var consecutiveStallCount: Int = 0
    private var consecutiveFailureCount: Int = 0
    private var recoveryAttemptCount: Int = 0

    val stepHistory: List<String> get() = recentSteps.toList()

    val isInStallOrLoop: Boolean
        get() = consecutiveStallCount >= 2 || consecutiveFailureCount >= 2

    fun blockedActionsFor(screen: PrunedScreen): List<String> {
        return blockedActionsByScreen[screen.structuralFingerprint]?.toList().orEmpty()
    }

    fun shouldTryPromoDismiss(screen: PrunedScreen): Boolean {
        return screen.structuralFingerprint !in dismissedPromoFingerprints
    }

    fun markPromoDismissed(screen: PrunedScreen) {
        dismissedPromoFingerprints += screen.structuralFingerprint
    }

    fun onScreenObserved(screen: PrunedScreen) {
        val prevFingerprint = lastStructuralFingerprint
        val prevHash = lastScreenHash

        if (prevFingerprint != null && screen.structuralFingerprint == prevFingerprint) {
            // Identical or quasi-identical screen (ignoring dynamic digits/timers).
            if (lastActionSignature != null && lastActionSignature != "wait" && prevHash == screen.screenHash) {
                consecutiveStallCount++
            } else if (lastActionSignature != null && lastActionSignature != "wait") {
                consecutiveStallCount++
            }
        } else if (prevFingerprint != null) {
            // Screen progressed meaningfully!
            consecutiveStallCount = 0
            recoveryAttemptCount = 0
        }

        lastScreenHash = screen.screenHash
        lastStructuralFingerprint = screen.structuralFingerprint
    }

    fun evaluateProposedAction(screen: PrunedScreen, decision: AgentDecision): LoopDecision {
        val sig = buildActionSignature(decision)
        val blockedSet = blockedActionsByScreen[screen.structuralFingerprint]

        if (decision.actionType == AgentActionType.DONE || decision.actionType == AgentActionType.ASK_USER) {
            return LoopDecision.Proceed
        }

        if (blockedSet != null && sig in blockedSet) {
            recoveryAttemptCount++
            return if (recoveryAttemptCount >= MAX_RECOVERY_ATTEMPTS) {
                LoopDecision.GracefulStop(
                    "Stopped gracefully: ${decision.actionType.name.lowercase()} kept targeting an unresponsive element.",
                )
            } else {
                val fallback = if (screen.nodes.any { it.scrollable }) {
                    AgentDecision(
                        thought = "Action $sig stalled earlier; scrolling to reveal fresh controls",
                        action = "scroll",
                        direction = "down",
                    )
                } else {
                    AgentDecision(
                        thought = "Action $sig stalled earlier; stepping back",
                        action = "back",
                    )
                }
                LoopDecision.ForceRecovery("Blocked repeat of $sig", fallback)
            }
        }

        if (sig == lastActionSignature && consecutiveStallCount >= 2) {
            blockAction(screen.structuralFingerprint, sig)
            recoveryAttemptCount++
            return if (recoveryAttemptCount >= MAX_RECOVERY_ATTEMPTS) {
                LoopDecision.GracefulStop(
                    "Stopped gracefully: screen state did not change after repeated attempts.",
                )
            } else {
                LoopDecision.ForceRecovery("Repeated stalled action $sig", null)
            }
        }

        return LoopDecision.Proceed
    }

    fun recordOutcome(
        step: Int,
        screen: PrunedScreen,
        decision: AgentDecision,
        succeeded: Boolean,
        outcomeDetail: String,
    ): LoopDecision? {
        val sig = buildActionSignature(decision)
        lastActionSignature = sig

        recentSteps.addLast("Step $step [${screen.packageName.substringAfterLast('.')}]: $sig -> $outcomeDetail")
        while (recentSteps.size > MAX_HISTORY_ENTRIES) {
            recentSteps.removeFirst()
        }

        if (!succeeded) {
            consecutiveFailureCount++
            blockAction(screen.structuralFingerprint, sig)
            if (consecutiveFailureCount >= MAX_CONSECUTIVE_FAILURES) {
                return LoopDecision.GracefulStop(
                    "Stopped gracefully after $consecutiveFailureCount consecutive action failures ($outcomeDetail).",
                )
            }
        } else {
            consecutiveFailureCount = 0
        }
        return null
    }

    fun checkPostActionStall(
        previousScreen: PrunedScreen,
        newScreen: PrunedScreen,
        decision: AgentDecision,
    ) {
        if (decision.actionType == AgentActionType.WAIT) return
        if (previousScreen.structuralFingerprint == newScreen.structuralFingerprint) {
            val sig = buildActionSignature(decision)
            if (sig == lastActionSignature) {
                blockAction(previousScreen.structuralFingerprint, sig)
            }
        }
    }

    private fun blockAction(screenFingerprint: String, actionSignature: String) {
        val set = blockedActionsByScreen.getOrPut(screenFingerprint) { linkedSetOf() }
        set += actionSignature
    }

    companion object {
        private const val MAX_HISTORY_ENTRIES = 8
        private const val MAX_CONSECUTIVE_FAILURES = 3
        private const val MAX_RECOVERY_ATTEMPTS = 3

        fun buildActionSignature(decision: AgentDecision): String {
            return when (decision.actionType) {
                AgentActionType.TAP -> if (decision.nodeId != null) {
                    "tap#${decision.nodeId}"
                } else {
                    "tap@${decision.xPct},${decision.yPct}"
                }
                AgentActionType.TYPE -> "type#${decision.nodeId}:${decision.text.orEmpty().take(24)}"
                AgentActionType.SCROLL -> "scroll:${decision.direction ?: "down"}"
                AgentActionType.OPEN_APP -> "open_app:${decision.text.orEmpty()}"
                AgentActionType.OPEN_SETTINGS -> "open_settings:${decision.text.orEmpty()}"
                AgentActionType.SHARE_FILE -> "share_file:${decision.text.orEmpty()}"
                else -> decision.actionType.name.lowercase()
            }
        }
    }
}
