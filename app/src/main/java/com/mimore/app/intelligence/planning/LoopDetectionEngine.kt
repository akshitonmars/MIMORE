package com.mimore.app.intelligence.planning

import com.mimore.app.brain.AgentActionType
import com.mimore.app.brain.AgentDecision
import com.mimore.app.brain.LoopDecision
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.PrunedUiNode
import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.UiSemanticRole

/**
 * Central loop-detection engine preventing:
 * - Repeated search submissions when relevant results are already visible (e.g., YouTube search loop)
 * - Repeated navigation/actions across oscillating screens (A -> B -> A)
 * - Blind item selection when search returned explicit no-results empty state
 */
class LoopDetectionEngine {

    private val submittedSearchesByPkg = HashMap<String, MutableSet<String>>()
    private val recentHashes = ArrayDeque<String>()
    private val actionsTriedPerHash = HashMap<String, MutableSet<String>>()
    private val forcedRecoveryTargetsByHash = HashMap<String, MutableSet<String>>()
    var pingPongLoopCount: Int = 0
        private set

    fun recordObservedScreen(screen: PrunedScreen) {
        recentHashes.addLast(screen.screenHash)
        while (recentHashes.size > MAX_RECENT_HASHES) {
            recentHashes.removeFirst()
        }
    }

    fun recordSubmittedSearch(packageName: String, query: String) {
        val normPkg = packageName.trim().lowercase()
        val normQuery = normalizeQuery(query)
        if (normPkg.isBlank() || normQuery.isBlank()) return
        submittedSearchesByPkg.getOrPut(normPkg) { linkedSetOf() } += normQuery
    }

    fun recordExecutedSignature(screenHash: String, actionSignature: String) {
        actionsTriedPerHash.getOrPut(screenHash) { linkedSetOf() } += actionSignature
    }

    fun hasSubmittedSearch(packageName: String, query: String? = null): Boolean {
        val normPkg = packageName.trim().lowercase()
        val set = submittedSearchesByPkg[normPkg] ?: return false
        if (query.isNullOrBlank()) return set.isNotEmpty()
        val q = normalizeQuery(query)
        return set.any { prev -> prev == q || prev.contains(q) || q.contains(prev) }
    }

    fun isEmptySearchResultScreen(screen: PrunedScreen): Boolean {
        val combined = screen.nodes.joinToString(" ") {
            listOfNotNull(it.text, it.desc).joinToString(" ")
        }.lowercase()
        return EMPTY_RESULT_CUES.any { cue -> combined.contains(cue) }
    }

    fun findBestResultMatch(screen: PrunedScreen, queryOrGoal: String): PrunedUiNode? {
        val tokens = meaningfulQueryTokens(queryOrGoal)
        if (tokens.isEmpty()) return null
        val headerCutoffY = screen.screenHeightPx * HEADER_CHROME_RATIO
        val requiredHits = if (tokens.size >= 2) 2 else 1
        return screen.nodes
            .asSequence()
            .filter { node ->
                if (!node.enabled || !node.clickable) return@filter false
                if (node.semanticRole == UiSemanticRole.SEARCH_INPUT.wireValue ||
                    node.semanticRole == UiSemanticRole.SEARCH_TRIGGER.wireValue ||
                    node.semanticRole == UiSemanticRole.LOCATION_SELECTOR.wireValue ||
                    node.semanticRole == UiSemanticRole.FILTER_SORT_CONTROL.wireValue ||
                    node.semanticRole == UiSemanticRole.BACK_OR_CLOSE.wireValue ||
                    node.semanticRole == UiSemanticRole.NAV_TAB.wireValue
                ) {
                    return@filter false
                }
                val centerY = parseCenterY(node.bounds)
                if (centerY != null && centerY < headerCutoffY) return@filter false
                val meta = "${node.resId.orEmpty()} ${node.desc.orEmpty()} ${node.text.orEmpty()}".lowercase()
                if (CHROME_NODE_REGEX.containsMatchIn(meta)) return@filter false
                true
            }
            .mapNotNull { node ->
                val text = "${node.text.orEmpty()} ${node.desc.orEmpty()}".lowercase()
                val hits = tokens.count { tok -> text.contains(tok) }
                if (hits >= requiredHits) node to hits else null
            }
            .maxByOrNull { it.second }
            ?.first
    }

    fun evaluateLoop(
        screen: PrunedScreen,
        decision: AgentDecision,
        actionSignature: String,
        goal: String,
    ): LoopDecision? {
        val act = decision.actionType
        if (act == AgentActionType.DONE || act == AgentActionType.ASK_USER || act == AgentActionType.WAIT) {
            return null
        }

        val targetNode = decision.nodeId?.let { id -> screen.nodes.firstOrNull { it.nodeId == id } }
        val targetRole = targetNode?.semanticRole

        // 1. Prevent repeating an already-submitted search when results (or empty-results) are on screen
        val isSearchAction = act == AgentActionType.TYPE ||
            (act == AgentActionType.TAP && (targetRole == UiSemanticRole.SEARCH_TRIGGER.wireValue || targetRole == UiSemanticRole.SEARCH_INPUT.wireValue))

        if (isSearchAction && hasSubmittedSearch(screen.packageName, decision.text)) {
            // NEVER fire "Search results already visible" on home_feed or when bottom nav tabs
            // appear without an actual SEARCH_RESULTS state.
            val hasNavTabs = screen.nodes.any { it.semanticRole == UiSemanticRole.NAV_TAB.wireValue }
            val resultsVisible = screen.navigationState == ScreenNavigationState.SEARCH_RESULTS &&
                (!hasNavTabs || screen.nodes.count { it.clickable && it.semanticRole == UiSemanticRole.LIST_ITEM.wireValue } >= 2)

            if (resultsVisible) {
                if (isEmptySearchResultScreen(screen)) {
                    return LoopDecision.ForceRecovery(
                        reason = "Search returned no relevant results",
                        fallbackAction = AgentDecision(
                            shortLabel = "No matching results",
                            thought = "Search results are empty; ask user instead of repeating the same search.",
                            action = "ask_user",
                            text = "No matching results were found for your search. Would you like to try a different query?",
                        ),
                    )
                }
                val match = findBestResultMatch(screen, decision.text?.takeIf { it.isNotBlank() } ?: goal)
                if (match != null) {
                    val forcedKey = "tap#${match.nodeId}"
                    val alreadyForced = forcedRecoveryTargetsByHash[screen.screenHash].orEmpty()
                    if (forcedKey in alreadyForced) {
                        // Already tried this forced recovery tap on this exact screen signature — allow re-search.
                        return null
                    }
                    forcedRecoveryTargetsByHash.getOrPut(screen.screenHash) { linkedSetOf() } += forcedKey
                    return LoopDecision.ForceRecovery(
                        reason = "Search results already visible; selecting matching result instead of re-searching",
                        fallbackAction = AgentDecision(
                            shortLabel = "Selected matching result",
                            thought = "Relevant search results are already visible; open matching item #${match.nodeId}.",
                            expectedOutcome = "Opens selected result",
                            action = "tap",
                            nodeId = match.nodeId,
                        ),
                    )
                }
                if (screen.nodes.any { it.scrollable }) {
                    return LoopDecision.ForceRecovery(
                        reason = "Search already submitted; scrolling results to find match",
                        fallbackAction = AgentDecision(
                            shortLabel = "Scrolled search results",
                            thought = "Results already loaded; scroll to inspect more items instead of re-searching.",
                            action = "scroll",
                            direction = "down",
                        ),
                    )
                }
            }
        }

        // 2. 2-step ping-pong cycle guard (A -> B -> A repeating an already-tried action on A)
        val n = recentHashes.size
        val isImmediatePingPong = n >= 3 &&
            recentHashes[n - 1] == screen.screenHash &&
            recentHashes[n - 3] == screen.screenHash &&
            recentHashes[n - 2] != screen.screenHash
        val hashOccurrences = recentHashes.count { it == screen.screenHash }
        val triedHere = actionsTriedPerHash[screen.screenHash].orEmpty()

        if ((isImmediatePingPong || hashOccurrences >= OSCILLATION_THRESHOLD) && actionSignature in triedHere) {
            pingPongLoopCount++
            if (hashOccurrences >= MAX_OSCILLATION_STOP) {
                return LoopDecision.GracefulStop("Stopped gracefully: navigation oscillated across repeated screens.")
            }
            val alt = when {
                act != AgentActionType.SCROLL && "scroll:down" !in triedHere && screen.nodes.any { it.scrollable } ->
                    AgentDecision(
                        shortLabel = "Scrolled to break loop",
                        thought = "Ping-pong cycle detected; scrolling instead of repeating $actionSignature",
                        action = "scroll",
                        direction = "down",
                    )
                act != AgentActionType.BACK && "back" !in triedHere ->
                    AgentDecision(
                        shortLabel = "Navigated back",
                        thought = "Ping-pong cycle detected; backing out instead of repeating $actionSignature",
                        action = "back",
                    )
                else -> null
            }
            return if (alt != null) {
                LoopDecision.ForceRecovery("2-step ping-pong cycle blocked repeat of $actionSignature", alt)
            } else {
                LoopDecision.GracefulStop("Stopped gracefully: 2-step cycle exhausted untried actions on this screen.")
            }
        }

        return null
    }

    private fun normalizeQuery(query: String): String {
        return query.trim().lowercase().replace(Regex("\\s+"), " ")
    }

    private fun meaningfulQueryTokens(text: String): Set<String> {
        return text.lowercase()
            .split(Regex("\\W+"))
            .filter { it.length >= 3 && it !in QUERY_STOPWORDS }
            .toSet()
    }

    private fun parseCenterY(bounds: String): Float? {
        val parts = bounds.trim('[', ']').split(',')
        if (parts.size != 4) return null
        val top = parts[1].toFloatOrNull() ?: return null
        val bottom = parts[3].toFloatOrNull() ?: return null
        return (top + bottom) / 2f
    }

    companion object {
        private const val MAX_RECENT_HASHES = 10
        private const val OSCILLATION_THRESHOLD = 3
        private const val MAX_OSCILLATION_STOP = 4
        private const val HEADER_CHROME_RATIO = 0.15f
        private val CHROME_NODE_REGEX = Regex(
            """\b(?:address|location|eta|account|profile|nav|tab|banner|deliver\s+to)\b""",
            RegexOption.IGNORE_CASE,
        )
        private val EMPTY_RESULT_CUES = listOf(
            "no results found",
            "no results for",
            "didn't match any",
            "did not match any",
            "try different keywords",
            "nothing found",
            "0 results",
        )
        private val QUERY_STOPWORDS = setOf(
            "open", "search", "find", "play", "watch", "like", "video", "song",
            "youtube", "for", "and", "the", "with", "please", "that", "this",
        )
    }
}
