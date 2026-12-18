package com.mimore.app.intelligence.fastpath

import com.mimore.app.brain.AgentDecision
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.ScreenDialogKind
import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.UiSemanticRole
import javax.inject.Inject
import javax.inject.Singleton

sealed interface FastPathDecision {
    data class CompleteImmediately(val summary: String, val spokenSummary: String) : FastPathDecision
    data class ExecuteDecision(val decision: AgentDecision, val reason: String) : FastPathDecision
    data object NeedsReasoning : FastPathDecision
}

/**
 * Deterministic, zero-LLM fast paths for unambiguous OS/UI actions while preserving
 * loop blocking, HardBlockGuard, PermissionEvaluator, and ActionVerificationEngine.
 */
@Singleton
class DeterministicFastPathEngine @Inject constructor() {

    fun isSimpleOpenGoal(goal: String): Boolean {
        val lower = goal.trim().lowercase()
        if (lower.isBlank() || lower.length > 44) return false
        val startsWithOpen = lower.startsWith("open ") || lower.startsWith("launch ") || lower.startsWith("start ")
        if (!startsWithOpen) return false
        return MULTI_INTENT_MARKERS.none { marker -> lower.contains(marker) }
    }

    fun evaluatePostLaunchCompletion(
        goal: String,
        targetPackage: String,
        screen: PrunedScreen,
    ): FastPathDecision {
        if (!isSimpleOpenGoal(goal)) return FastPathDecision.NeedsReasoning
        if (screen.dialogKind != ScreenDialogKind.NONE) return FastPathDecision.NeedsReasoning
        if (!screen.packageName.equals(targetPackage, ignoreCase = true)) {
            return FastPathDecision.NeedsReasoning
        }
        val appLabel = targetPackage.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        return FastPathDecision.CompleteImmediately(
            summary = "Opened $appLabel.",
            spokenSummary = "Opened $appLabel.",
        )
    }

    fun extractSimpleSearchQuery(goal: String): String? {
        val trimmed = goal.trim()
        val lower = trimmed.lowercase()
        if (COMPLEX_SEARCH_MODIFIERS.any { lower.contains(it) }) return null

        val match = SIMPLE_SEARCH_REGEX.find(trimmed) ?: return null
        val query = match.groupValues[1].trim().trimEnd('.', '?', '!')
        return query.takeIf { it.length in 2..48 }
    }

    fun evaluateScreenFastPath(
        goal: String,
        screen: PrunedScreen,
        blockedActions: List<String>,
        alreadyTypedQuery: Boolean,
    ): FastPathDecision {
        if (screen.isLoading || screen.dialogKind != ScreenDialogKind.NONE) {
            return FastPathDecision.NeedsReasoning
        }

        val searchQuery = extractSimpleSearchQuery(goal) ?: return FastPathDecision.NeedsReasoning

        // 1. If editable search input is present and not yet typed -> type directly!
        val searchInput = screen.nodes.firstOrNull {
            it.enabled && (it.semanticRole == UiSemanticRole.SEARCH_INPUT.wireValue || (it.editable && it.semanticRole == UiSemanticRole.INPUT_FIELD.wireValue))
        }
        if (searchInput != null && !alreadyTypedQuery) {
            val sig = "type#${searchInput.nodeId}:${searchQuery.take(24)}"
            if (sig !in blockedActions) {
                return FastPathDecision.ExecuteDecision(
                    decision = AgentDecision(
                        shortLabel = "Searched \"$searchQuery\"",
                        thought = "Fast path: entering search query into editable search input",
                        expectedOutcome = "Search results load for $searchQuery",
                        action = "type",
                        nodeId = searchInput.nodeId,
                        text = searchQuery,
                        submit = true,
                    ),
                    reason = "Deterministic search input",
                )
            }
        }

        // 2. If non-editable search trigger is present (two-stage search bar) -> tap it directly!
        val searchTrigger = screen.nodes.firstOrNull {
            it.enabled && it.clickable && it.semanticRole == UiSemanticRole.SEARCH_TRIGGER.wireValue
        }
        if (searchTrigger != null && !alreadyTypedQuery && screen.navigationState != ScreenNavigationState.SEARCH_RESULTS) {
            val sig = "tap#${searchTrigger.nodeId}"
            if (sig !in blockedActions) {
                return FastPathDecision.ExecuteDecision(
                    decision = AgentDecision(
                        shortLabel = "Tapped Search bar",
                        thought = "Fast path: opening search input from search trigger",
                        expectedOutcome = "Editable search input opens",
                        action = "tap",
                        nodeId = searchTrigger.nodeId,
                    ),
                    reason = "Deterministic search trigger",
                )
            }
        }

        return FastPathDecision.NeedsReasoning
    }

    companion object {
        private val MULTI_INTENT_MARKERS = listOf(
            " and ", " then ", " search ", " find ", " check ", " send ", " message ",
            " order ", " buy ", " compare ", " play ", " attach ", " share ", " book ",
            " navigate ", " directions ", " filter ", " sort ", " to ",
        )
        private val COMPLEX_SEARCH_MODIFIERS = listOf(
            " and ", " then ", ",", " & ", " with ", " plus ", " filter", " sort", " compare",
            " cheapest", " under ", " order ", " buy ", " add to cart", " add ", " send ", " share ",
        )
        private val SIMPLE_SEARCH_REGEX = Regex(
            """^(?:search|find|look up)\s+(?:for\s+)?(.+?)\s+(?:on|in)\s+[a-z0-9 ._-]+$""",
            RegexOption.IGNORE_CASE,
        )
    }
}
