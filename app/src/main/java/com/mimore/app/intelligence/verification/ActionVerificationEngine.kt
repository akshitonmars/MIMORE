package com.mimore.app.intelligence.verification

import com.mimore.app.brain.AgentActionType
import com.mimore.app.brain.AgentDecision
import com.mimore.app.intelligence.planning.ActionPreconditionGuard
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
    val expectCartMutation: Boolean = false,
    val expectedProductTitle: String? = null,
    val cartCountBefore: Int? = null,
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
        isCartTask: Boolean = false,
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
                description = modelExpectation.ifBlank { "Open ${decision.appName ?: decision.text ?: "target app"}" },
                expectPackageChange = true,
                expectScreenChange = true,
            )

            AgentActionType.DEEP_LINK -> ExpectedTransition(
                description = modelExpectation.ifBlank { "Open deep link ${decision.uri ?: decision.text ?: ""}".trim() },
                expectScreenChange = true,
            )

            AgentActionType.FETCH_AND_FILL_OTP -> ExpectedTransition(
                description = "Fetch and fill OTP locally (redacted)",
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
                val isAddToCart = isCartTask && role == UiSemanticRole.ADD_TO_CART.wireValue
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
                    expectCartMutation = isAddToCart,
                    expectedProductTitle = if (isAddToCart && targetNode != null) {
                        ActionPreconditionGuard.relatedProductTitle(preScreen, targetNode)
                    } else null,
                    cartCountBefore = if (isAddToCart) extractCartCount(preScreen) else null,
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

        if (expectation.expectCartMutation) {
            val evidence = cartMutationEvidence(
                preScreen = preScreen,
                postScreen = postScreen,
                expectedProductTitle = expectation.expectedProductTitle,
                cartCountBefore = expectation.cartCountBefore,
            )
            if (evidence != null) {
                return ActionVerificationResult(
                    status = VerificationStatus.VERIFIED,
                    summary = "Verified cart mutation: $evidence",
                    observedPackageChanged = packageChanged,
                    observedScreenChanged = screenChanged,
                )
            }
            return ActionVerificationResult(
                status = VerificationStatus.PARTIAL,
                summary = "Add control responded, but the cart mutation is not independently visible",
                recoveryHint = "Inspect the cart counter, quantity stepper, or cart line item before attempting another add.",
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
    private fun cartMutationEvidence(
        preScreen: PrunedScreen,
        postScreen: PrunedScreen,
        expectedProductTitle: String?,
        cartCountBefore: Int?,
    ): String? {
        val cartCountAfter = extractCartCount(postScreen)
        if (cartCountBefore != null && cartCountAfter != null && cartCountAfter > cartCountBefore) {
            return "cart count increased from $cartCountBefore to $cartCountAfter"
        }

        // Recognize any universal stepper quantity transition (ADD -> quantity N / Increase / Decrease)
        // immediately as VERIFIED so the loop stays in fast XML_ONLY instead of escalating to SOM_VISION.
        val preStepperSignals = countStepperSignals(preScreen)
        val postStepperSignals = countStepperSignals(postScreen)
        if (postStepperSignals > preStepperSignals) {
            return "quantity stepper updated ($preStepperSignals -> $postStepperSignals)"
        }

        val visibleText = buildString {
            append(postScreen.compactText).append(' ')
            postScreen.nodes.forEach { node ->
                append(node.text.orEmpty()).append(' ')
                append(node.desc.orEmpty()).append(' ')
                append(node.hint.orEmpty()).append(' ')
            }
        }.lowercase()
        val title = expectedProductTitle?.trim().orEmpty()
        if (title.isBlank()) return null
        val titleTokens = productTokens(title)
        val visibleTokens = productTokens(visibleText)
        val titleVisible = titleTokens.isNotEmpty() && titleTokens.all { it in visibleTokens }
        if (!titleVisible) return null

        val addedConfirmation = listOf(
            "added to cart", "added to bag", "added to basket", "item added",
        ).any { visibleText.contains(it) }
        if (addedConfirmation) return "requested product and add confirmation are visible"

        if (postScreen.navigationState == ScreenNavigationState.CART_OR_REVIEW) {
            return "requested product is visible in the cart"
        }
        if (extractQuantityStepper(postScreen, title)) {
            return "quantity stepper is visible beside the requested product"
        }
        return null
    }

    private fun extractCartCount(screen: PrunedScreen): Int? {
        val values = buildList {
            add(screen.compactText)
            screen.nodes.forEach { node ->
                add("${node.text.orEmpty()} ${node.desc.orEmpty()} ${node.hint.orEmpty()}")
                val metadata = "${node.resId.orEmpty()} ${node.desc.orEmpty()}".lowercase()
                val digits = node.text.orEmpty().trim()
                if (metadata.contains("cart") && digits.matches(Regex("""\d{1,3}"""))) {
                    add("cart ($digits)")
                }
            }
        }
        val patterns = listOf(
            Regex("""(?:cart|bag|basket)\s*[\(\[]\s*(\d{1,3})\s*[\)\]]""", RegexOption.IGNORE_CASE),
            Regex("""(?:cart|bag|basket)\s*[:\-]?\s*(\d{1,3})\b""", RegexOption.IGNORE_CASE),
            Regex("""(\d{1,3})\s+(?:items?|products?)\s+(?:in|inside)\s+(?:the\s+)?(?:cart|bag|basket)\b""", RegexOption.IGNORE_CASE),
        )
        for (value in values) {
            for (pattern in patterns) {
                pattern.find(value)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun extractQuantityStepper(screen: PrunedScreen, title: String): Boolean {
        val titleTokens = productTokens(title)
        if (titleTokens.isEmpty()) return false
        val index = screen.nodes.indexOfFirst { node ->
            val tokens = productTokens("${node.text.orEmpty()} ${node.desc.orEmpty()}")
            titleTokens.all { it in tokens }
        }
        if (index < 0) return false
        val nearby = screen.nodes.subList(
            (index - 3).coerceAtLeast(0),
            (index + 7).coerceAtMost(screen.nodes.size),
        )
        val labels = nearby.map {
            "${it.text.orEmpty()} ${it.desc.orEmpty()} ${it.resId.orEmpty()}".trim().lowercase()
        }
        val hasPlus = labels.any {
            it.trim() == "+" || it.contains("increase quantity") || it.contains("quantity_plus")
        }
        val hasMinus = labels.any {
            it.trim() == "-" || it.trim() == "−" || it.contains("decrease quantity") || it.contains("quantity_minus")
        }
        val hasCount = labels.any { it.trim().matches(Regex("""[1-9]\d{0,2}""")) }
        return hasPlus && hasMinus && hasCount
    }

    private fun countStepperSignals(screen: PrunedScreen): Int {
        var count = 0
        for (node in screen.nodes) {
            val combined = "${node.text.orEmpty()} ${node.desc.orEmpty()} ${node.resId.orEmpty()}".lowercase()
            if (STEPPER_SIGNAL_REGEX.containsMatchIn(combined)) {
                count++
            }
        }
        return count
    }

    companion object {
        private val STEPPER_SIGNAL_REGEX = Regex(
            """\b(?:increase\s+quantity|decrease\s+quantity|quantity\s+[1-9]\d*|qty\s*[:=]?\s*[1-9]\d*|quantity_plus|quantity_minus|remove\s+item)\b""",
            RegexOption.IGNORE_CASE,
        )
    }

    private fun productTokens(value: String): Set<String> =
        Regex("""[a-z0-9]+""").findAll(value.lowercase())
            .map { it.value }
            .filter { it.length >= 3 && !it.first().isDigit() }
            .map { token ->
                if (token.length > 4 && token.endsWith("s") && !token.endsWith("ss")) token.dropLast(1) else token
            }
            .toSet()

}
