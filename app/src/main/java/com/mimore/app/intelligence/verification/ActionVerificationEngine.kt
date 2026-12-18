package com.mimore.app.intelligence.verification

import com.mimore.app.brain.AgentActionType
import com.mimore.app.brain.AgentDecision
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.PrunedUiNode
import com.mimore.app.perception.ScreenDialogKind
import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.UiSemanticRole
import javax.inject.Inject
import javax.inject.Singleton

enum class VerificationStatus {
    VERIFIED,
    PARTIAL,
    FAILED_NO_CHANGE,
    UNEXPECTED_STATE,
    SKIPPED,
}

data class ExpectedTransition(
    val description: String,
    val expectPackageChange: Boolean = false,
    val expectScreenChange: Boolean = true,
    val expectTextPresent: String? = null,
    val expectDialogDismissed: Boolean = false,
    val expectSearchInput: Boolean = false,
)

data class ActionVerificationResult(
    val status: VerificationStatus,
    val summary: String,
    val recoveryHint: String = "",
    val observedPackageChanged: Boolean = false,
    val observedScreenChanged: Boolean = false,
) {
    val succeededAndVerified: Boolean
        get() = status == VerificationStatus.VERIFIED || status == VerificationStatus.SKIPPED
}

/**
 * Inspects pre-action and post-action live screens to verify whether an action's
 * intended transition actually occurred rather than blindly trusting return codes.
 */
@Singleton
class ActionVerificationEngine @Inject constructor() {

    fun buildExpectation(
        decision: AgentDecision,
        targetNode: PrunedUiNode?,
        preScreen: PrunedScreen,
    ): ExpectedTransition {
        val modelExpectation = decision.expectedOutcome.trim()
        return when (decision.actionType) {
            AgentActionType.DONE,
            AgentActionType.ASK_USER,
            -> ExpectedTransition(
                description = modelExpectation.ifBlank { "Terminal or interactive pause" },
                expectScreenChange = false,
            )

            AgentActionType.WAIT -> ExpectedTransition(
                description = modelExpectation.ifBlank { "Wait for loading UI to settle" },
                expectScreenChange = preScreen.isLoading,
            )

            AgentActionType.OPEN_APP -> ExpectedTransition(
                description = modelExpectation.ifBlank { "Open ${decision.text ?: "target app"}" },
                expectPackageChange = true,
                expectScreenChange = true,
            )

            AgentActionType.OPEN_SETTINGS -> ExpectedTransition(
                description = modelExpectation.ifBlank { "Open Android settings screen" },
                expectPackageChange = !preScreen.packageName.contains("settings", ignoreCase = true),
                expectScreenChange = true,
            )

            AgentActionType.TYPE -> ExpectedTransition(
                description = modelExpectation.ifBlank { "Enter '${decision.text.orEmpty().take(20)}' and update screen" },
                expectScreenChange = true,
                expectTextPresent = decision.text?.trim()?.takeIf { it.length >= 2 },
            )

            AgentActionType.TAP -> {
                val role = targetNode?.semanticRole ?: UiSemanticRole.UNKNOWN.wireValue
                val isSearchTrigger = role == UiSemanticRole.SEARCH_TRIGGER.wireValue
                val isDismiss = role == UiSemanticRole.DIALOG_DISMISS.wireValue || preScreen.dialogKind != ScreenDialogKind.NONE
                ExpectedTransition(
                    description = modelExpectation.ifBlank {
                        when {
                            isSearchTrigger -> "Open editable search input"
                            isDismiss -> "Dismiss dialog and reveal underlying screen"
                            else -> "Advance UI state from ${preScreen.navigationState.wireValue}"
                        }
                    },
                    expectScreenChange = true,
                    expectDialogDismissed = isDismiss,
                    expectSearchInput = isSearchTrigger,
                )
            }

            AgentActionType.SCROLL -> ExpectedTransition(
                description = modelExpectation.ifBlank { "Scroll list to reveal new content" },
                expectScreenChange = true,
            )

            AgentActionType.BACK, AgentActionType.HOME -> ExpectedTransition(
                description = modelExpectation.ifBlank { "Navigate back or home" },
                expectScreenChange = true,
            )

            AgentActionType.SHARE_FILE -> ExpectedTransition(
                description = modelExpectation.ifBlank { "Open share flow for file" },
                expectScreenChange = true,
            )
        }
    }

    fun verify(
        preScreen: PrunedScreen,
        decision: AgentDecision,
        expectation: ExpectedTransition,
        executionSucceeded: Boolean,
        executionDetail: String,
        postScreen: PrunedScreen?,
    ): ActionVerificationResult {
        if (decision.actionType == AgentActionType.DONE || decision.actionType == AgentActionType.ASK_USER) {
            return ActionVerificationResult(
                status = VerificationStatus.SKIPPED,
                summary = executionDetail,
            )
        }

        if (!executionSucceeded) {
            return ActionVerificationResult(
                status = VerificationStatus.FAILED_NO_CHANGE,
                summary = "Execution failed: $executionDetail",
                recoveryHint = "Action did not fire; inspect current nodes or scroll/retry alternate element.",
            )
        }

        if (postScreen == null) {
            return ActionVerificationResult(
                status = VerificationStatus.PARTIAL,
                summary = "$executionDetail (post-screen unavailable)",
            )
        }

        val packageChanged = preScreen.packageName != postScreen.packageName
        val hashChanged = preScreen.screenHash != postScreen.screenHash
        val fingerprintChanged = preScreen.structuralFingerprint != postScreen.structuralFingerprint
        val screenChanged = packageChanged || hashChanged || fingerprintChanged

        // Check unexpected modal/permission interruption
        val enteredUnexpectedModal = preScreen.dialogKind == ScreenDialogKind.NONE &&
            (postScreen.dialogKind == ScreenDialogKind.PERMISSION || postScreen.dialogKind == ScreenDialogKind.PROMO_NUDGE) &&
            decision.actionType != AgentActionType.OPEN_APP

        if (enteredUnexpectedModal) {
            return ActionVerificationResult(
                status = VerificationStatus.UNEXPECTED_STATE,
                summary = "$executionDetail triggered unexpected ${postScreen.dialogKind.wireValue} dialog",
                recoveryHint = "Handle or dismiss the ${postScreen.dialogKind.wireValue} dialog before continuing.",
                observedPackageChanged = packageChanged,
                observedScreenChanged = screenChanged,
            )
        }

        // Verify explicit text entry when typing
        val typedText = expectation.expectTextPresent
        if (decision.actionType == AgentActionType.TYPE && typedText != null) {
            val foundTyped = postScreen.nodes.any { node ->
                node.text?.contains(typedText, ignoreCase = true) == true
            }
            if (foundTyped || screenChanged) {
                return ActionVerificationResult(
                    status = VerificationStatus.VERIFIED,
                    summary = "Verified text entry & UI update ($executionDetail)",
                    observedPackageChanged = packageChanged,
                    observedScreenChanged = screenChanged,
                )
            }
        }

        // Verify search trigger opened editable search input
        if (expectation.expectSearchInput) {
            val hasInputNow = postScreen.nodes.any {
                it.editable || it.semanticRole == UiSemanticRole.SEARCH_INPUT.wireValue
            }
            if (hasInputNow) {
                return ActionVerificationResult(
                    status = VerificationStatus.VERIFIED,
                    summary = "Verified search input opened",
                    observedPackageChanged = packageChanged,
                    observedScreenChanged = screenChanged,
                )
            }
        }

        // Verify dialog dismissal
        if (expectation.expectDialogDismissed && postScreen.dialogKind == ScreenDialogKind.NONE && screenChanged) {
            return ActionVerificationResult(
                status = VerificationStatus.VERIFIED,
                summary = "Verified dialog dismissed",
                observedPackageChanged = packageChanged,
                observedScreenChanged = screenChanged,
            )
        }

        // Verify package transition for OPEN_APP
        if (expectation.expectPackageChange && !packageChanged && !screenChanged) {
            return ActionVerificationResult(
                status = VerificationStatus.FAILED_NO_CHANGE,
                summary = "App launch returned success but screen remained on ${postScreen.packageName}",
                recoveryHint = "Verify exact package name from installed_apps or use launcher.",
                observedPackageChanged = false,
                observedScreenChanged = false,
            )
        }

        if (expectation.expectScreenChange && !screenChanged) {
            if (postScreen.isLoading) {
                return ActionVerificationResult(
                    status = VerificationStatus.PARTIAL,
                    summary = "Screen is still loading after $executionDetail",
                    recoveryHint = "Wait briefly for results to finish loading.",
                    observedPackageChanged = false,
                    observedScreenChanged = false,
                )
            }
            val hint = when (decision.actionType) {
                AgentActionType.SCROLL -> "Reached end of scrollable container or wrong scroll container."
                AgentActionType.TAP -> "Control #${decision.nodeId} did not trigger a screen update; try parent container, scroll, or coordinates."
                else -> "UI stayed identical after ${decision.actionType.name.lowercase()}."
            }
            return ActionVerificationResult(
                status = VerificationStatus.FAILED_NO_CHANGE,
                summary = "No observable UI change after $executionDetail",
                recoveryHint = hint,
                observedPackageChanged = false,
                observedScreenChanged = false,
            )
        }

        if (decision.actionType == AgentActionType.WAIT && postScreen.isLoading && !screenChanged) {
            return ActionVerificationResult(
                status = VerificationStatus.PARTIAL,
                summary = "Screen still loading after wait",
                recoveryHint = "Wait once more or step back if stalled.",
                observedPackageChanged = packageChanged,
                observedScreenChanged = screenChanged,
            )
        }

        val stateShift = if (preScreen.navigationState != postScreen.navigationState &&
            postScreen.navigationState != ScreenNavigationState.UNKNOWN
        ) {
            " -> ${postScreen.navigationState.wireValue}"
        } else {
            ""
        }

        return ActionVerificationResult(
            status = VerificationStatus.VERIFIED,
            summary = "Verified$stateShift ($executionDetail)",
            observedPackageChanged = packageChanged,
            observedScreenChanged = screenChanged,
        )
    }
}
