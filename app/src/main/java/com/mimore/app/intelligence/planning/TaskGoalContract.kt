package com.mimore.app.intelligence.planning

import com.mimore.app.brain.AgentActionType
import com.mimore.app.brain.AgentDecision
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.PrunedUiNode
import com.mimore.app.perception.ScreenDialogKind
import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.UiSemanticRole

enum class TaskIntentKind { NAVIGATE_APP, NAVIGATE_WEBSITE, SEARCH_IN_APP, ACQUIRE_ITEMS_TO_CART, GENERAL }

data class TaskGoalContract(
    val kind: TaskIntentKind,
    val destinationLabel: String = "",
    val websiteHost: String? = null,
    val websiteUrl: String? = null,
    val itemQuery: String = "",
    val targetItemCount: Int = 0,
    val distinctVariantsRequired: Boolean = false,
    val isSearchOnlyGoal: Boolean = false,
) {
    val isNavigationGoal: Boolean
        get() = kind == TaskIntentKind.NAVIGATE_APP || kind == TaskIntentKind.NAVIGATE_WEBSITE

    val isCartTask: Boolean
        get() = kind == TaskIntentKind.ACQUIRE_ITEMS_TO_CART && targetItemCount > 0

    /**
     * Pure search/browse goal completion check (Log #3157 fix):
     * When the user only asked to search/find X with no follow-up action verb
     * (add/buy/order/cart/open/play/click/cheapest), complete immediately once
     * nav=search_results displays results matching the query.
     */
    fun isSearchOnlySatisfied(screen: PrunedScreen, alreadyTypedSearch: Boolean): Boolean {
        if (kind != TaskIntentKind.SEARCH_IN_APP || !isSearchOnlyGoal || !alreadyTypedSearch) return false
        if (screen.isLoading || screen.dialogKind != ScreenDialogKind.NONE) return false
        if (screen.navigationState != ScreenNavigationState.SEARCH_RESULTS) return false
        val tokens = normalizedItemTokens(itemQuery)
        if (tokens.isEmpty()) return screen.nodes.count { it.clickable } >= 3
        val visible = normalizedItemText(screen.compactText)
        val hasQueryEvidence = tokens.any { tok -> visible.contains(tok) }
        val hasEmptyCue = listOf("no results found", "no results for", "didn't match any", "nothing found")
            .any { cue -> visible.contains(cue) }
        return hasQueryEvidence && !hasEmptyCue && screen.nodes.count { it.clickable } >= 3
    }

    fun matchesRequestedItemTitle(title: String): Boolean {
        val requestedTokens = normalizedItemTokens(itemQuery)
        val actualTokens = normalizedItemTokens(title)
        return requestedTokens.isEmpty() || requestedTokens.all { it in actualTokens }
    }

    fun isDestinationVisible(screen: PrunedScreen, targetPackage: String? = null): Boolean {
        if (!isNavigationGoal || screen.isLoading) return false
        if (kind == TaskIntentKind.NAVIGATE_APP) {
            if (!targetPackage.isNullOrBlank()) return screen.packageName.equals(targetPackage, ignoreCase = true)
            val slug = destinationLabel.lowercase().filter { it.isLetterOrDigit() }
            return slug.length >= 3 && screen.packageName.lowercase().filter { it.isLetterOrDigit() }.contains(slug)
        }
        val host = websiteHost ?: return false
        val pkg = screen.packageName.lowercase()
        val browserLike = listOf("chrome", "browser", "firefox", "edge", "opera", "brave", "webview").any { pkg.contains(it) }
        if (!browserLike) return false
        val visible = screen.compactText.lowercase()
        val normalizedHost = host.removePrefix("www.").lowercase()
        val hostStem = normalizedHost.substringBefore('.')
        if (hostStem.length < 4) return false
        val hostPattern = Regex(
            """(?:https?://)?(?:www\.)?""" + Regex.escape(hostStem) + """\.[a-z]{2,}(?:\.[a-z]{2,})?(?:/|\b)""",
            RegexOption.IGNORE_CASE,
        )
        val addressBarText = screen.nodes.filter { node ->
            val metadata = "${node.resId.orEmpty()} ${node.desc.orEmpty()} ${node.hint.orEmpty()}".lowercase()
            node.semanticRole == UiSemanticRole.ADDRESS_INPUT.wireValue ||
                listOf("url_bar", "address_bar", "omnibox", "urlbar").any { metadata.contains(it) }
        }.joinToString(" ") { "${it.text.orEmpty()} ${it.desc.orEmpty()} ${it.hint.orEmpty()}" }
        val addressEvidence = hostPattern.containsMatchIn(addressBarText)
        val pageIdentityEvidence = screen.navigationState == ScreenNavigationState.WEBVIEW_OR_CUSTOM &&
            hostPattern.containsMatchIn(visible)
        return addressEvidence || pageIdentityEvidence
    }

    fun isDestinationSatisfied(screen: PrunedScreen, targetPackage: String? = null): Boolean {
        return screen.dialogKind == ScreenDialogKind.NONE && isDestinationVisible(screen, targetPackage)
    }

    fun cartContentsVerified(progress: TaskProgressLedger, screen: PrunedScreen): Boolean {
        if (!isCartTask || !progress.quotaMet || screen.navigationState != ScreenNavigationState.CART_OR_REVIEW) return false
        if (progress.verifiedItems.size < targetItemCount) return false
        val visible = normalizedItemText(screen.compactText)
        return progress.verifiedItems.take(targetItemCount).all { title ->
            val normalizedTitle = normalizedItemText(title.substringBefore("₹").substringBefore("$"))
            normalizedTitle.isNotBlank() && visible.contains(normalizedTitle)
        }
    }

    fun renderTaskState(progress: TaskProgressLedger, screen: PrunedScreen): String {
        val observed = screen.packageName + " / " + screen.navigationState.wireValue
        return when (kind) {
            TaskIntentKind.NAVIGATE_APP ->
                "GOAL_TYPE=NAVIGATE_APP\nDESIRED_DESTINATION=$destinationLabel\nOBSERVED_DESTINATION=$observed\nRULE=Do not search for the destination name inside the destination app. Stop once it is foregrounded."
            TaskIntentKind.NAVIGATE_WEBSITE ->
                "GOAL_TYPE=NAVIGATE_WEBSITE\nDESIRED_DESTINATION=" + (websiteHost ?: destinationLabel) +
                    "\nOBSERVED_DESTINATION=$observed\nRULE=This is website navigation, not an in-site search. Do not search the destination name or open duplicate tabs."
            TaskIntentKind.ACQUIRE_ITEMS_TO_CART -> {
                val phase = when {
                    progress.pendingItemTitle != null -> "VERIFY_PENDING_ADD"
                    progress.quotaMet && screen.navigationState == ScreenNavigationState.CART_OR_REVIEW -> "VERIFY_CART_CONTENTS"
                    progress.quotaMet -> "OPEN_CART"
                    else -> "SELECT_AND_ADD_ITEMS"
                }
                listOf(
                    "GOAL_TYPE=ACQUIRE_ITEMS_TO_CART",
                    "CURRENT_PHASE=$phase",
                    "ITEM_QUOTA=$itemQuery: " + progress.verifiedItems.size + "/$targetItemCount",
                    "VERIFIED_ITEMS=" + progress.verifiedItems.joinToString(" | ").ifBlank { "none" },
                    "PENDING_ADD_VERIFICATION=" + (progress.pendingItemTitle ?: "none"),
                    "DISTINCT_VARIANTS_REQUIRED=$distinctVariantsRequired",
                    "PROHIBITED_ACTIONS=" + if (progress.quotaMet || progress.pendingItemTitle != null) "ADD_TO_CART, checkout, payment, place_order" else "add products outside $itemQuery",
                    "OBSERVED_SCREEN=$observed",
                    "RULE=Preserve the original category and exact quantity. Once quota is met, never add another item; open the cart and verify its contents. Do not checkout or pay unless explicitly requested.",
                ).joinToString("\n")
            }
            TaskIntentKind.SEARCH_IN_APP ->
                if (isSearchOnlyGoal) {
                    "GOAL_TYPE=SEARCH_ONLY\nQUERY=$itemQuery\nOBSERVED_SCREEN=$observed\nRULE=Once nav=search_results displays matching results for $itemQuery, return done immediately; do NOT tap into product details or re-search."
                } else {
                    "GOAL_TYPE=SEARCH_IN_APP\nQUERY=$itemQuery\nOBSERVED_SCREEN=$observed"
                }
            else -> "GOAL_TYPE=GENERAL\nOBSERVED_SCREEN=$observed"
        }
    }

    companion object {
        private val shoppingPattern = Regex(
            """\b(?:add|put|buy|place)\s+(?:(?:any|the)\s+)?(?:(\d+|one|two|three|four|five|six|seven|eight|nine|ten)\s+)?(?:(?:different\s+)?(?:types?|kinds?|varieties)\s+of\s+)?(.+?)\s+(?:to|in)\s+(?:the\s+)?cart\b""",
            RegexOption.IGNORE_CASE,
        )
        private val numberWords = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10)
        private val FOLLOWUP_ACTION_VERB_REGEX = Regex(
            """\b(?:add|buy|order|cart|play|watch|click|tap|open|cheapest|compare|select|send|share|message|call|install|download|book|reserve|checkout|pay)\b""",
            RegexOption.IGNORE_CASE,
        )
        private val APP_THEN_SEARCH_REGEX = Regex(
            """^(?:please\s+)?(?:go\s+to|open|launch|start)\s+([a-z0-9\s._-]{2,28}?)(?:,|\s+and|\s+then)\s+(?:search|find|look\s+up)(?:\s+for)?\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        )
        private val SEARCH_ON_APP_REGEX = Regex(
            """^(?:please\s+)?(?:search|find|look\s+up)(?:\s+for)?\s+(.+?)\s+(?:on|in)\s+([a-z0-9\s._-]{2,28})$""",
            RegexOption.IGNORE_CASE,
        )
        private val BARE_SEARCH_REGEX = Regex(
            """^(?:please\s+)?(?:search|find|look\s+up)(?:\s+for)?\s+(.+)$""",
            RegexOption.IGNORE_CASE,
        )

        private fun cleanSearchQuery(raw: String): String =
            raw.trim().trim('.', ',', '!', '?', '"', '\'')

        private fun isPureSearchOnly(trailingText: String): Boolean {
            return !FOLLOWUP_ACTION_VERB_REGEX.containsMatchIn(trailingText)
        }

        fun parse(goal: String): TaskGoalContract {
            val text = goal.trim()
            val lower = text.lowercase()
            val shopping = shoppingPattern.find(text)
            if (shopping != null) {
                val rawCount = shopping.groupValues.getOrNull(1).orEmpty()
                val count = rawCount.toIntOrNull() ?: numberWords[rawCount.lowercase()] ?: 1
                return TaskGoalContract(
                    kind = TaskIntentKind.ACQUIRE_ITEMS_TO_CART,
                    itemQuery = shopping.groupValues[2].trim().trim('.', ',', '!', '?'),
                    targetItemCount = count.coerceIn(1, 20),
                    distinctVariantsRequired = lower.contains("different") || lower.contains("types of") ||
                        lower.contains("kinds of") || lower.contains("varieties of"),
                )
            }

            val explicitUrl = Regex("""https?://[^\s]+|(?:www\.)?[a-z0-9-]+(?:\.[a-z0-9-]+)+(?:/[^\s]*)?""", RegexOption.IGNORE_CASE)
                .find(text)?.value?.trimEnd('.', ',', ')', '!')
            val websiteVerb = Regex("""^(?:please\s+)?(?:open|visit|go to|navigate to|launch|start)\b""").containsMatchIn(lower)
            val websiteWord = listOf("website", "web site", " site", "homepage", " home page").any { lower.contains(it) }
            val multiIntent = listOf(" then ", " and ", " after that ", " search ", " compare ").any { lower.contains(it) }
            if (websiteVerb && !multiIntent && (websiteWord || explicitUrl != null)) {
                var label = text.replaceFirst(Regex("""^(?:please\s+)?(?:open|visit|go to|navigate to|launch)\s+""", RegexOption.IGNORE_CASE), "")
                if (explicitUrl != null) label = label.replace(explicitUrl, "", ignoreCase = true)
                label = label.replace(Regex("""\s+(?:the\s+)?(?:website|web site|site|homepage|home page)\.?$""", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("""\s+on\s+(?:chrome|browser|the browser)\.?$""", RegexOption.IGNORE_CASE), "")
                    .trim().replaceFirst(Regex("""^(?:the|a|an)\s+""", RegexOption.IGNORE_CASE), "")
                    .trim('.', '!', '?')
                val host = explicitUrl?.removePrefix("https://")?.removePrefix("http://")?.removePrefix("www.")?.substringBefore('/')?.lowercase()
                    ?: label.lowercase().replace(Regex("""[^a-z0-9]+"""), "").let { if (it.isBlank()) "" else "$it.com" }
                if (host.isNotBlank()) {
                    val url = if (explicitUrl?.startsWith("http", true) == true) explicitUrl else "https://www.$host"
                    return TaskGoalContract(TaskIntentKind.NAVIGATE_WEBSITE, label.ifBlank { host }, host, url)
                }
            }

            // Recognize "go to zepto and search for chocolate" / "search chocolate on zepto" / "search for X"
            APP_THEN_SEARCH_REGEX.find(text)?.let { match ->
                val app = match.groupValues[1].trim()
                val queryPart = cleanSearchQuery(match.groupValues[2])
                if (queryPart.isNotBlank() && isPureSearchOnly(queryPart)) {
                    return TaskGoalContract(
                        kind = TaskIntentKind.SEARCH_IN_APP,
                        destinationLabel = app,
                        itemQuery = queryPart,
                        isSearchOnlyGoal = true,
                    )
                }
            }

            SEARCH_ON_APP_REGEX.find(text)?.let { match ->
                val queryPart = cleanSearchQuery(match.groupValues[1])
                val app = match.groupValues[2].trim()
                if (queryPart.isNotBlank() && isPureSearchOnly(queryPart)) {
                    return TaskGoalContract(
                        kind = TaskIntentKind.SEARCH_IN_APP,
                        destinationLabel = app,
                        itemQuery = queryPart,
                        isSearchOnlyGoal = true,
                    )
                }
            }

            val navigationVerb = Regex("""^(?:please\s+)?(?:open|launch|start|visit|go to|navigate to)\b""").containsMatchIn(lower)
            if (navigationVerb && !multiIntent) {
                val label = text.replaceFirst(Regex("""^(?:please\s+)?(?:open|launch|start|visit|go to|navigate to)\s+""", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("""\s+app\.?$""", RegexOption.IGNORE_CASE), "").trim().trim('.', '!', '?')
                return TaskGoalContract(TaskIntentKind.NAVIGATE_APP, label)
            }
            BARE_SEARCH_REGEX.find(text)?.let { match ->
                val queryPart = cleanSearchQuery(match.groupValues[1])
                return TaskGoalContract(
                    kind = TaskIntentKind.SEARCH_IN_APP,
                    itemQuery = queryPart,
                    isSearchOnlyGoal = isPureSearchOnly(queryPart),
                )
            }
            return TaskGoalContract(TaskIntentKind.GENERAL)
        }
    }
}

class TaskProgressLedger(private val contract: TaskGoalContract) {
    private val items = mutableListOf<String>()
    private var pendingAdd: String? = null

    val verifiedItems: List<String> get() = items.toList()
    val quotaMet: Boolean get() = contract.isCartTask && items.size >= contract.targetItemCount
    val pendingItemTitle: String? get() = pendingAdd

    fun markPendingAdd(title: String): Boolean {
        val cleanTitle = title.trim()
        if (!contract.isCartTask || quotaMet || pendingAdd != null || cleanTitle.isBlank()) return false
        if (!contract.matchesRequestedItemTitle(cleanTitle)) return false
        if (contract.distinctVariantsRequired && items.any { it.equals(cleanTitle, ignoreCase = true) }) return false
        pendingAdd = cleanTitle
        return true
    }

    fun confirmPendingAdd(): Boolean {
        val title = pendingAdd ?: return false
        pendingAdd = null
        return recordVerifiedAdd(title)
    }

    fun clearPendingAdd() {
        pendingAdd = null
    }

    fun reconcilePendingFromCart(screen: PrunedScreen): Boolean {
        val title = pendingAdd ?: return false
        if (screen.navigationState != ScreenNavigationState.CART_OR_REVIEW) return false
        val normalizedTitle = normalizedItemText(title)
        val visibleCart = normalizedItemText(screen.compactText)
        return normalizedTitle.isNotBlank() && visibleCart.contains(normalizedTitle) && confirmPendingAdd()
    }

    fun recordVerifiedAdd(title: String): Boolean {
        val cleanTitle = title.trim()
        if (!contract.isCartTask || quotaMet || cleanTitle.isBlank()) return false
        if (!contract.matchesRequestedItemTitle(cleanTitle)) return false
        if (contract.distinctVariantsRequired && items.any { it.equals(cleanTitle, ignoreCase = true) }) return false
        items += cleanTitle
        return true
    }
}

private fun normalizedItemText(value: String): String =
    value.lowercase().replace(Regex("""[^a-z0-9]+"""), " ").trim()

private fun normalizedItemTokens(value: String): Set<String> =
    Regex("""[a-z0-9]+""").findAll(value.lowercase())
        .map { it.value }
        .filter { it.length >= 3 && !it.first().isDigit() }
        .map { token ->
            if (token.length > 4 && token.endsWith("s") && !token.endsWith("ss")) token.dropLast(1) else token
        }
        .toSet()

object ActionPreconditionGuard {
    fun enforce(contract: TaskGoalContract, progress: TaskProgressLedger, screen: PrunedScreen, decision: AgentDecision): AgentDecision {
        if (contract.isNavigationGoal) {
            val node = decision.nodeId?.let { id -> screen.nodes.firstOrNull { it.nodeId == id } }
            val dest = contract.destinationLabel.lowercase().filter { it.isLetterOrDigit() }
            val requested = decision.text.orEmpty().lowercase().filter { it.isLetterOrDigit() }
            val nodeLabel = "${node?.text.orEmpty()} ${node?.desc.orEmpty()}".lowercase()
            val destinationSearch = requested.isNotBlank() && dest.length >= 3 && (requested.contains(dest) || dest.contains(requested))
            val websiteMisroute = contract.kind == TaskIntentKind.NAVIGATE_WEBSITE && (
                decision.actionType == AgentActionType.OPEN_APP ||
                    (decision.actionType == AgentActionType.TAP &&
                        (node?.semanticRole == UiSemanticRole.SEARCH_TRIGGER.wireValue ||
                            nodeLabel.contains("new tab") || nodeLabel.contains("add tab"))) ||
                    (decision.actionType == AgentActionType.TYPE &&
                        node?.semanticRole in listOf(UiSemanticRole.SEARCH_INPUT.wireValue, UiSemanticRole.INPUT_FIELD.wireValue) &&
                        destinationSearch)
                )
            if (websiteMisroute) return AgentDecision(
                shortLabel = "Prevented duplicate website navigation",
                thought = "The request is to open a website, not launch its native app, search its name inside itself, or create another tab.",
                action = "ask_user",
                text = "I could not verify the requested website safely, so I stopped without opening another app or tab.",
            )
            if (decision.actionType == AgentActionType.TYPE &&
                node?.semanticRole in listOf(UiSemanticRole.SEARCH_INPUT.wireValue, UiSemanticRole.INPUT_FIELD.wireValue) &&
                destinationSearch
            ) return AgentDecision(
                shortLabel = "Avoided duplicate destination search",
                thought = "This is a navigation goal, not an in-site search.",
                action = "ask_user",
                text = "The requested destination is not verified from the visible address. Please check the browser address bar.",
            )
        }

        if (!contract.isCartTask) return decision
        val node = decision.nodeId?.let { id -> screen.nodes.firstOrNull { it.nodeId == id } }
        val role = node?.semanticRole.orEmpty()

        if (decision.actionType == AgentActionType.TAP && role == UiSemanticRole.CHECKOUT_CTA.wireValue) {
            return AgentDecision(shortLabel = "Stopped before checkout", thought = "Checkout was not requested.",
                action = "ask_user", text = "Do you want to proceed to checkout?")
        }

        progress.pendingItemTitle?.let { pendingTitle ->
            if (screen.navigationState != ScreenNavigationState.CART_OR_REVIEW) {
                val cart = screen.nodes.firstOrNull {
                    it.enabled && it.clickable && it.semanticRole == UiSemanticRole.CART_BUTTON.wireValue
                }
                if (cart != null) return AgentDecision(
                    shortLabel = "Verify pending cart add",
                    thought = "The previous product add is not verified. Open the cart before attempting another add.",
                    expectedOutcome = "Cart contains $pendingTitle",
                    action = "tap",
                    nodeId = cart.nodeId,
                )
                if (screen.nodes.any { it.scrollable }) return AgentDecision(
                    shortLabel = "Find cart to verify pending add",
                    thought = "Do not add another product while the previous add is unverified.",
                    action = "scroll",
                    direction = "up",
                )
                return AgentDecision(
                    shortLabel = "Cart add unverified",
                    thought = "Do not add another product until the previous add is verified.",
                    action = "ask_user",
                    text = "I couldn't verify whether $pendingTitle was added. Please check the cart before I continue.",
                )
            }
            return when (decision.actionType) {
                AgentActionType.SCROLL, AgentActionType.WAIT, AgentActionType.ASK_USER -> decision
                else -> AgentDecision(
                    shortLabel = "Cart add unverified",
                    thought = "The cart is open, but the pending product still needs line-item verification.",
                    action = if (screen.nodes.any { it.scrollable }) "scroll" else "ask_user",
                    direction = "down",
                    text = "I couldn't verify whether $pendingTitle was added. Please check the cart contents.",
                )
            }
        }

        if (progress.quotaMet) {
            if (screen.navigationState == ScreenNavigationState.CART_OR_REVIEW) {
                return when (decision.actionType) {
                    AgentActionType.DONE -> if (contract.cartContentsVerified(progress, screen)) {
                        decision
                    } else if (screen.nodes.any { it.scrollable }) {
                        AgentDecision(
                            shortLabel = "Verify cart line items",
                            thought = "The cart is open, but the visible cart screen does not yet prove every requested item is present. Inspect the cart before completing.",
                            action = "scroll",
                            direction = "down",
                        )
                    } else {
                        AgentDecision(
                            shortLabel = "Cart contents not verified",
                            thought = "Do not report completion until requested product names are visible in the cart.",
                            action = "ask_user",
                            text = "The cart is open, but I cannot verify all requested products from the visible cart contents.",
                        )
                    }
                    AgentActionType.SCROLL,
                    AgentActionType.WAIT,
                    AgentActionType.ASK_USER,
                    -> decision
                    else -> AgentDecision(
                        shortLabel = "Cart is read-only",
                        thought = "The requested item quota is satisfied. Cart inspection may continue, but cart contents must not be changed.",
                        action = "ask_user",
                        text = "The requested cart items are visible. I stopped to avoid changing the cart contents.",
                    )
                }
            }
            val cart = screen.nodes.firstOrNull {
                it.enabled && it.clickable && it.semanticRole == UiSemanticRole.CART_BUTTON.wireValue
            }
            if (cart != null) return AgentDecision(
                shortLabel = "Opened cart",
                thought = "The requested quantity is satisfied. Open the cart; do not add more.",
                expectedOutcome = "Cart contents and bill summary are visible",
                action = "tap",
                nodeId = cart.nodeId,
            )
            return if (screen.nodes.any { it.scrollable }) AgentDecision(
                shortLabel = "Looking for cart control",
                thought = "Quota is met. Reveal the cart control without adding more.",
                action = "scroll",
                direction = "up",
            ) else AgentDecision(
                shortLabel = "Cart needs verification",
                action = "ask_user",
                text = "The requested items appear added, but I cannot find the cart control to verify them.",
            )
        }
        if (decision.actionType == AgentActionType.DONE) return if (screen.nodes.any { it.scrollable }) {
            AgentDecision(shortLabel = "Continue item selection", thought = "The requested item quota is not yet satisfied.",
                action = "scroll", direction = "down")
        } else AgentDecision(shortLabel = "Cart quantity unverified", action = "ask_user",
            text = "I cannot verify that all requested items have been added yet.")

        if (decision.actionType == AgentActionType.TAP && role == UiSemanticRole.ADD_TO_CART.wireValue) {
            val title = relatedProductTitle(screen, node!!)
            if (contract.distinctVariantsRequired && title.isNotBlank() &&
                progress.verifiedItems.any { it.equals(title, ignoreCase = true) }) {
                return AgentDecision(shortLabel = "Skipped duplicate variant",
                    thought = "A different product variant is required.",
                    action = if (screen.nodes.any { it.scrollable }) "scroll" else "wait", direction = "down")
            }
        }
        return decision
    }

    fun relatedProductTitle(screen: PrunedScreen, target: PrunedUiNode): String {
        // Prefer explicitly bound product name in ADD (<product>) emitted by UiTreePruner / OcrLabelEnricher.
        val targetLabel = listOfNotNull(target.text, target.desc, target.ocrLabel).joinToString(" ")
        BOUND_ADD_TITLE_REGEX.find(targetLabel)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.length >= 3 }?.let {
            return it
        }
        val index = screen.nodes.indexOfFirst { it.nodeId == target.nodeId }
        if (index <= 0) return ""
        return screen.nodes.subList((index - 6).coerceAtLeast(0), index).asReversed()
            .asSequence().mapNotNull { it.text?.trim()?.takeIf(String::isNotBlank) ?: it.desc?.trim()?.takeIf(String::isNotBlank) }
            .firstOrNull {
                it.length >= 3 &&
                    !it.matches(Regex("""[₹$]?\s?[\d,.]+""")) &&
                    !it.equals("add", true) &&
                    !it.equals("view cart", true)
            }.orEmpty()
    }

    private val BOUND_ADD_TITLE_REGEX = Regex("""\badd(?:\s+(?:to\s+(?:cart|bag)|item))?\s*\(([^)]{3,80})\)""", RegexOption.IGNORE_CASE)
}
