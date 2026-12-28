package com.mimore.app.brain

import com.mimore.app.intelligence.planning.LoopDetectionEngine
import com.mimore.app.intelligence.verification.ActionVerificationResult
import com.mimore.app.intelligence.verification.VerificationStatus
import com.mimore.app.perception.PrunedScreen

sealed interface LoopDecision {
    data object Proceed : LoopDecision
    data class ForceRecovery(val reason: String, val fallbackAction: AgentDecision?) : LoopDecision
    data class GracefulStop(val reason: String) : LoopDecision
}

/**
 * Tracks execution history and stops true infinite loops without falsely
 * blocking valid scrolling, typing, or multi-step page navigation.
 */
class ExecutionStateTracker(
    private val loopDetector: LoopDetectionEngine = LoopDetectionEngine(),
) {

    private val blockedActionsByScreen = LinkedHashMap<String, MutableSet<String>>()
    private val dismissedPromoFingerprints = HashSet<String>()
    private val recentSteps = ArrayDeque<String>()

    private var lastScreenHash: String? = null
    private var lastStructuralFingerprint: String? = null
    private var lastActionSignature: String? = null
    private var consecutiveStallCount: Int = 0
    private var consecutiveFailureCount: Int = 0
    private var consecutiveStaleReobserveCount: Int = 0
    private var recoveryAttemptCount: Int = 0
    var loopGuardTriggerCount: Int = 0
        private set
    private val failedNavTargets = HashSet<String>()
    private val failedNavCounts = HashMap<String, Int>()
    private val executedStepKeys = HashSet<String>()

    val stepHistory: List<String> get() = recentSteps.toList()
    val stallStrikeCount: Int get() = maxOf(consecutiveStallCount, consecutiveFailureCount)

    fun recordStaleReobserve(): LoopDecision? {
        consecutiveStaleReobserveCount++
        return if (consecutiveStaleReobserveCount >= MAX_STALE_REOBSERVES) {
            LoopDecision.GracefulStop(
                "Stopped gracefully: screen kept changing faster than actions could settle.",
            )
        } else {
            null
        }
    }

    fun recordExternalNavigation(
        step: Int,
        actionSignature: String,
        targetPackageOrUrl: String,
        succeeded: Boolean,
        detail: String,
    ) {
        recentSteps.addLast("Step $step [nav]: $actionSignature -> $detail")
        while (recentSteps.size > MAX_HISTORY_ENTRIES) {
            recentSteps.removeFirst()
        }
        if (!succeeded && targetPackageOrUrl.isNotBlank()) {
            // Do not immediately abort on a single "not installed" observation — let the next step adapt.
            if (!detail.contains("not installed", ignoreCase = true)) {
                val key = targetPackageOrUrl.lowercase()
                val hits = (failedNavCounts[key] ?: 0) + 1
                failedNavCounts[key] = hits
                if (hits >= 2) failedNavTargets += key
            }
        }
    }

    fun tryClaimExecutionSlot(step: Int, decision: AgentDecision): Boolean {
        val slotKey = "$step:${buildActionSignature(decision)}"
        return executedStepKeys.add(slotKey)
    }

    val isInStallOrLoop: Boolean
        get() = consecutiveStallCount >= 2 || consecutiveFailureCount >= 2

    fun blockedActionsFor(screen: PrunedScreen): List<String> {
        return blockedActionsByScreen[screen.screenHash]?.toList().orEmpty()
    }

    fun shouldTryPromoDismiss(screen: PrunedScreen): Boolean {
        return screen.structuralFingerprint !in dismissedPromoFingerprints
    }

    fun markPromoDismissed(screen: PrunedScreen) {
        dismissedPromoFingerprints += screen.structuralFingerprint
    }

    fun onScreenObserved(screen: PrunedScreen) {
        loopDetector.recordObservedScreen(screen)
        val prevHash = lastScreenHash

        if (prevHash != null && screen.screenHash == prevHash) {
            if (lastActionSignature != null && lastActionSignature != "wait") {
                consecutiveStallCount++
            }
        } else if (prevHash != null) {
            consecutiveStallCount = 0
            recoveryAttemptCount = 0
        }

        lastScreenHash = screen.screenHash
        lastStructuralFingerprint = screen.structuralFingerprint
    }

    fun evaluateProposedAction(
        screen: PrunedScreen,
        decision: AgentDecision,
        goal: String = "",
    ): LoopDecision {
        val act = decision.actionType
        if (act == AgentActionType.DONE ||
            act == AgentActionType.ASK_USER ||
            act == AgentActionType.WAIT
        ) {
            return LoopDecision.Proceed
        }

        val sig = buildActionSignature(decision)
        loopDetector.evaluateLoop(screen, decision, sig, goal)?.let { loopDecision ->
            if (loopDecision !is LoopDecision.Proceed) {
                loopGuardTriggerCount++
                blockAction(screen.screenHash, sig)
            }
            return loopDecision
        }
        val blockedSet = blockedActionsByScreen[screen.screenHash]

        if (act == AgentActionType.OPEN_APP || act == AgentActionType.OPEN_SETTINGS || act == AgentActionType.DEEP_LINK) {
            val targetKey = (decision.uri ?: decision.appName ?: decision.text).orEmpty().trim().lowercase()
            if (targetKey.isNotBlank() && targetKey in failedNavTargets) {
                return LoopDecision.GracefulStop(
                    "Stopped gracefully: repeated failed navigation target '${decision.text.orEmpty()}'.",
                )
            }
        }

        if (blockedSet != null && sig in blockedSet) {
            recoveryAttemptCount++
            loopGuardTriggerCount++
            return if (recoveryAttemptCount >= MAX_RECOVERY_ATTEMPTS) {
                LoopDecision.GracefulStop(
                    "Stopped gracefully: ${act.name.lowercase()} kept targeting an unresponsive element.",
                )
            } else {
                val fallback = if (act != AgentActionType.SCROLL && screen.nodes.any { it.scrollable }) {
                    AgentDecision(
                        shortLabel = "Scrolled to reveal controls",
                        thought = "Action $sig stalled earlier; scrolling to reveal fresh controls",
                        action = "scroll",
                        direction = "down",
                    )
                } else {
                    AgentDecision(
                        shortLabel = "Navigated back",
                        thought = "Action $sig stalled earlier; changing navigation state",
                        action = "back",
                    )
                }
                LoopDecision.ForceRecovery("Blocked repeat of $sig", fallback)
            }
        }

        if (sig == lastActionSignature && consecutiveStallCount >= 2) {
            blockAction(screen.screenHash, sig)
            recoveryAttemptCount++
            loopGuardTriggerCount++
            return if (recoveryAttemptCount >= MAX_RECOVERY_ATTEMPTS) {
                LoopDecision.GracefulStop(
                    "Stopped gracefully: screen state did not change after repeated attempts.",
                )
            } else {
                LoopDecision.ForceRecovery(
                    "Repeated stalled action $sig; changing navigation state",
                    AgentDecision(
                        shortLabel = "Navigated back",
                        thought = "The previous action produced no screen change; navigate back instead of repeating it",
                        action = "back",
                    ),
                )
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
        val fallbackVerification = ActionVerificationResult(
            status = if (succeeded) VerificationStatus.VERIFIED else VerificationStatus.FAILED_NO_CHANGE,
            summary = outcomeDetail,
        )
        return recordVerificationOutcome(step, screen, decision, fallbackVerification)
    }

    fun recordVerificationOutcome(
        step: Int,
        screen: PrunedScreen,
        decision: AgentDecision,
        verification: ActionVerificationResult,
    ): LoopDecision? {
        val sig = buildActionSignature(decision)
        lastActionSignature = sig
        consecutiveStaleReobserveCount = 0
        loopDetector.recordExecutedSignature(screen.screenHash, sig)
        if (decision.actionType == AgentActionType.TYPE && !decision.text.isNullOrBlank() && verification.succeededAndVerified) {
            loopDetector.recordSubmittedSearch(screen.packageName, decision.text)
        }

        recentSteps.addLast("Step $step [${screen.packageName.substringAfterLast('.')}]: $sig -> ${verification.summary}")
        while (recentSteps.size > MAX_HISTORY_ENTRIES) {
            recentSteps.removeFirst()
        }

        val failedOrStalled = !verification.succeededAndVerified
        if (failedOrStalled) {
            if (verification.status == VerificationStatus.UNEXPECTED_STATE) {
                // Action DID change the screen (e.g., opened a promo/permission dialog); do not blacklist the control.
                return null
            }
            consecutiveFailureCount++
            if (decision.actionType == AgentActionType.OPEN_APP || decision.actionType == AgentActionType.OPEN_SETTINGS) {
                decision.text?.trim()?.takeIf { it.isNotBlank() }?.lowercase()?.let { key ->
                    if (!verification.summary.contains("not installed", ignoreCase = true)) {
                        val hits = (failedNavCounts[key] ?: 0) + 1
                        failedNavCounts[key] = hits
                        if (hits >= 2) failedNavTargets += key
                    }
                }
            }
            if (decision.actionType != AgentActionType.WAIT) {
                blockAction(screen.screenHash, sig)
            }
            if (verification.status == VerificationStatus.FAILED_NO_CHANGE) {
                consecutiveStallCount++
            }
            if (consecutiveFailureCount >= MAX_CONSECUTIVE_FAILURES) {
                return LoopDecision.GracefulStop(
                    "Stopped gracefully after $consecutiveFailureCount failed or unverified actions (${verification.summary}).",
                )
            }
        } else {
            consecutiveFailureCount = 0
            if (verification.observedScreenChanged) {
                consecutiveStallCount = 0
                recoveryAttemptCount = 0
            }
        }
        return null
    }

    private fun blockAction(screenHash: String, actionSignature: String) {
        val set = blockedActionsByScreen.getOrPut(screenHash) { linkedSetOf() }
        set += actionSignature
    }

    companion object {
        private const val MAX_HISTORY_ENTRIES = 12
        private const val MAX_CONSECUTIVE_FAILURES = 3
        private const val MAX_RECOVERY_ATTEMPTS = 3
        private const val MAX_STALE_REOBSERVES = 6

        fun buildActionSignature(decision: AgentDecision): String {
            return when (decision.actionType) {
                AgentActionType.TAP -> if (decision.nodeId != null) {
                    "tap#${decision.nodeId}"
                } else {
                    "tap@${decision.xPct},${decision.yPct}"
                }
                AgentActionType.TYPE -> "type#${decision.nodeId}:${decision.text.orEmpty().take(24)}"
                AgentActionType.SCROLL -> "scroll:${decision.direction ?: "down"}"
                AgentActionType.OPEN_APP -> "open_app:${decision.appName ?: decision.text.orEmpty()}"
                AgentActionType.DEEP_LINK -> "deep_link:${(decision.uri ?: decision.text.orEmpty()).take(40)}"
                AgentActionType.FETCH_AND_FILL_OTP -> "fetch_and_fill_otp"
                AgentActionType.OPEN_SETTINGS -> "open_settings:${decision.text.orEmpty()}"
                AgentActionType.SHARE_FILE -> "share_file:${decision.text.orEmpty()}"
                else -> decision.actionType.name.lowercase()
            }
        }
    }
}
