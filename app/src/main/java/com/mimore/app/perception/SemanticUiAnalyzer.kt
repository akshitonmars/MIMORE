package com.mimore.app.perception

import javax.inject.Inject
import javax.inject.Singleton

data class ScreenSemanticsAssessment(
    val navigationState: ScreenNavigationState,
    val dialogKind: ScreenDialogKind,
    val semanticSummary: String,
)

/**
 * Infers semantic UI purposes (search input vs trigger, location selector vs address input,
 * cart vs checkout, attachment vs file picker, confirmation vs informational dialogs)
 * directly from live accessibility nodes and layout cues without relying on fixed coordinates.
 */
@Singleton
class SemanticUiAnalyzer @Inject constructor() {

    fun classifyNodeRole(
        node: RawUiNode,
        shortClass: String,
        packageName: String,
        screenHeightPx: Int = 2400,
    ): UiSemanticRole {
        // Fast path: non-interactive, non-editable nodes are static text labels (~60-75% of screen nodes).
        val isInteractive = node.isClickable || node.isEditable || node.isCheckable
        if (!isInteractive) {
            return UiSemanticRole.TEXT_LABEL
        }

        val text = node.text.orEmpty().trim().lowercase()
        val desc = node.contentDescription.orEmpty().trim().lowercase()
        val hint = node.hintText.orEmpty().trim().lowercase()
        val resId = node.viewIdResourceName.orEmpty().substringAfterLast('/').lowercase()
        val combined = buildString {
            if (text.isNotEmpty()) append(text).append(' ')
            if (desc.isNotEmpty()) append(desc).append(' ')
            if (hint.isNotEmpty()) append(hint).append(' ')
            if (resId.isNotEmpty()) append(resId)
        }
        val yRatio = if (screenHeightPx > 0) node.bounds.centerY.toFloat() / screenHeightPx.toFloat() else 0.5f

        val isWebView = shortClass.contains("WebView", ignoreCase = true)

        // 1. Editable fields first: differentiate search box vs address field vs chat message box
        if (node.isEditable) {
            return when {
                containsAny(combined, ADDRESS_KEYWORDS) -> UiSemanticRole.ADDRESS_INPUT
                containsAny(combined, SEARCH_KEYWORDS) -> UiSemanticRole.SEARCH_INPUT
                containsAny(combined, MESSAGE_INPUT_KEYWORDS) -> UiSemanticRole.MESSAGE_INPUT
                else -> UiSemanticRole.INPUT_FIELD
            }
        }

        // 2. Non-editable search trigger (clickable bar/icon that opens an input field)
        if (node.isClickable && (containsAny(combined, SEARCH_KEYWORDS) && !containsAny(combined, FILTER_KEYWORDS))) {
            return UiSemanticRole.SEARCH_TRIGGER
        }

        // Product mutation and cart navigation are different semantic actions.
        val exactAddControl = text == "add" || desc == "add" || text == "+ add" ||
            resId.contains("add_to_cart") || resId.contains("cart_add")
        if (isInteractive && (containsAny(combined, ADD_TO_CART_KEYWORDS) || exactAddControl)) {
            return UiSemanticRole.ADD_TO_CART
        }

        // 3. Checkout vs Cart (distinguish final checkout/pay from opening cart)
        if (isInteractive && containsAny(combined, CHECKOUT_KEYWORDS)) {
            return UiSemanticRole.CHECKOUT_CTA
        }
        if (isInteractive && containsAny(combined, CART_KEYWORDS)) {
            return UiSemanticRole.CART_BUTTON
        }

        // 4. Send action vs attachment vs file/document picker vs gallery/media
        if (isInteractive && containsAny(combined, FILE_PICKER_KEYWORDS)) {
            return UiSemanticRole.FILE_PICKER_OPTION
        }
        if (isInteractive && containsAny(combined, MEDIA_GALLERY_KEYWORDS)) {
            return UiSemanticRole.MEDIA_OR_GALLERY
        }
        if (isInteractive && containsAny(combined, ATTACHMENT_KEYWORDS)) {
            return UiSemanticRole.ATTACHMENT_BUTTON
        }
        if (isInteractive && isLikelySendAction(text, desc, resId, yRatio)) {
            return UiSemanticRole.SEND_ACTION
        }

        // 5. Location selector (top banner/button for pincode/delivery area, NOT editable)
        if (isInteractive && containsAny(combined, LOCATION_KEYWORDS) && yRatio <= 0.45f) {
            return UiSemanticRole.LOCATION_SELECTOR
        }

        // 6. Filters & sorting controls
        if (isInteractive && containsAny(combined, FILTER_KEYWORDS)) {
            return UiSemanticRole.FILTER_SORT_CONTROL
        }

        // 7. Navigation back / close / dismiss
        if (isInteractive && containsAny(combined, DISMISS_KEYWORDS)) {
            return UiSemanticRole.DIALOG_DISMISS
        }
        if (isInteractive && (containsAny(combined, BACK_CLOSE_KEYWORDS) || (yRatio <= 0.16f && resId.contains("back")))) {
            return UiSemanticRole.BACK_OR_CLOSE
        }

        // 8. Confirmation buttons (Allow / Confirm / OK / Continue / Place order)
        if (isInteractive && containsAny(combined, CONFIRM_KEYWORDS)) {
            return UiSemanticRole.CONFIRMATION_CTA
        }

        // 9. Bottom navigation tabs or selected tabs
        if (node.isClickable && ((yRatio >= 0.86f && node.bounds.height <= 220) || node.isSelected || resId.contains("tab") || resId.contains("nav_"))) {
            return UiSemanticRole.NAV_TAB
        }

        // 10. Generic interactive vs static elements
        if (node.isClickable && !isWebView && (shortClass.contains("Button") || resId.contains("btn") || resId.contains("button"))) {
            return UiSemanticRole.ACTION_BUTTON
        }
        if (node.isClickable) {
            return UiSemanticRole.LIST_ITEM
        }
        return UiSemanticRole.TEXT_LABEL
    }

    fun assessScreen(
        packageName: String,
        nodes: List<PrunedUiNode>,
        isLoading: Boolean,
        keyboardOpen: Boolean = false,
        screenHeightPx: Int = 2400,
    ): ScreenSemanticsAssessment {
        if (isLoading) {
            return ScreenSemanticsAssessment(
                navigationState = ScreenNavigationState.LOADING,
                dialogKind = ScreenDialogKind.NONE,
                semanticSummary = "loading_state",
            )
        }

        val pkgLower = packageName.lowercase()
        val roles = nodes.mapNotNull { node ->
            UiSemanticRole.entries.firstOrNull { it.wireValue == node.semanticRole }
        }.toSet()

        val allText = nodes.joinToString(" ") {
            listOfNotNull(it.text, it.desc, it.resId).joinToString(" ")
        }.lowercase()

        val clickableCount = nodes.count { it.clickable && it.enabled }
        val hasSearchBarChrome = (allText.contains("back") || allText.contains("navigate up")) &&
            (allText.contains("clear") || roles.contains(UiSemanticRole.SEARCH_INPUT) || roles.contains(UiSemanticRole.SEARCH_TRIGGER))
        val hasTopEditableSearch = nodes.any { node ->
            (node.editable || node.semanticRole == UiSemanticRole.SEARCH_INPUT.wireValue) &&
                parseBoundsCenterY(node.bounds) < (screenHeightPx * 0.25f)
        }
        // When soft keyboard is open and an editable search input sits near the top (y < 25%),
        // always classify as search_input (never cart_review due to promo cards below).
        if (keyboardOpen && hasTopEditableSearch) {
            return ScreenSemanticsAssessment(
                navigationState = ScreenNavigationState.SEARCH_INPUT,
                dialogKind = ScreenDialogKind.NONE,
                semanticSummary = "nav=search_input,roles=[search_input]",
            )
        }
        // Sparse post-search loading screen (Back + Clear + query text, <= 4 clickables, no list items yet).
        if (clickableCount <= 4 && hasSearchBarChrome &&
            nodes.count { it.semanticRole == UiSemanticRole.LIST_ITEM.wireValue } <= 1 &&
            !roles.contains(UiSemanticRole.CONFIRMATION_CTA)
        ) {
            return ScreenSemanticsAssessment(
                navigationState = ScreenNavigationState.LOADING,
                dialogKind = ScreenDialogKind.NONE,
                semanticSummary = "loading_state",
            )
        }

        val hasAllowDeny = (allText.contains("allow") && (allText.contains("deny") || allText.contains("don't allow") || allText.contains("while using"))) ||
            pkgLower.contains("permissioncontroller")
        val hasModalButtons = MODAL_EXPLICIT_BUTTONS.any { btn ->
            nodes.any { node ->
                node.clickable && node.enabled &&
                    (node.text?.trim()?.equals(btn, true) == true || node.desc?.trim()?.equals(btn, true) == true)
            }
        }
        val isSystemOrDialogPkg = pkgLower.contains("permissioncontroller") || pkgLower.contains("systemui")
        val hasConfirmAction = roles.contains(UiSemanticRole.CONFIRMATION_CTA) || roles.contains(UiSemanticRole.CHECKOUT_CTA)
        val hasDismiss = roles.contains(UiSemanticRole.DIALOG_DISMISS)
        val looksModalDialog = !hasSearchBarChrome && (
            hasAllowDeny ||
                isSystemOrDialogPkg ||
                (hasConfirmAction && hasDismiss) ||
                (nodes.size <= 14 && hasModalButtons)
            )

        val dialogKind = when {
            hasAllowDeny -> ScreenDialogKind.PERMISSION
            !hasSearchBarChrome && hasDismiss && containsAny(allText, PROMO_WORDS) -> ScreenDialogKind.PROMO_NUDGE
            looksModalDialog && hasConfirmAction -> ScreenDialogKind.CONFIRMATION
            looksModalDialog && hasModalButtons -> ScreenDialogKind.INFORMATIONAL
            else -> ScreenDialogKind.NONE
        }

        val isYouTubePlayer = pkgLower.contains("youtube") && (
            nodes.any { it.resId.orEmpty().contains("player_overlays", ignoreCase = true) } ||
                nodes.any { it.text?.trim().equals("video player", ignoreCase = true) || it.desc?.trim().equals("video player", ignoreCase = true) }
            )
        val hasYouTubeAd = isYouTubePlayer && (
            nodes.any {
                val rid = it.resId.orEmpty().lowercase()
                rid.contains("ad_progress_text") || rid.contains("skip_ad_button") || rid.contains("player_learn_more")
            } ||
                allText.contains("skip ad") ||
                allText.contains("visit advertiser") ||
                nodes.any { it.text?.trim().equals("sponsored", ignoreCase = true) || it.desc?.trim().equals("sponsored", ignoreCase = true) }
            )

        val navState = when {
            dialogKind == ScreenDialogKind.PERMISSION -> ScreenNavigationState.PERMISSION_PROMPT
            dialogKind != ScreenDialogKind.NONE -> ScreenNavigationState.SYSTEM_DIALOG
            pkgLower.contains("settings") -> ScreenNavigationState.SETTINGS_PANEL
            pkgLower.contains("resolver") || pkgLower.contains("chooser") || pkgLower.contains("intentresolver") ->
                ScreenNavigationState.SHARE_CHOOSER
            hasYouTubeAd -> ScreenNavigationState.VIDEO_AD
            isYouTubePlayer -> ScreenNavigationState.VIDEO_PLAYER
            roles.contains(UiSemanticRole.CHECKOUT_CTA) && (allText.contains("payment") || allText.contains("total") || allText.contains("checkout")) ->
                ScreenNavigationState.CHECKOUT_OR_PAYMENT
            roles.contains(UiSemanticRole.FILE_PICKER_OPTION) && roles.contains(UiSemanticRole.MEDIA_OR_GALLERY) ->
                ScreenNavigationState.ATTACHMENT_SHEET
            roles.contains(UiSemanticRole.MESSAGE_INPUT) || (pkgLower.contains("whatsapp") && roles.contains(UiSemanticRole.ATTACHMENT_BUTTON)) ->
                ScreenNavigationState.CONVERSATION_THREAD
            nodes.size <= 6 && (allText.contains("back") || allText.contains("navigate up")) &&
                (allText.contains("share") || allText.contains("group icon") || allText.contains("profile icon") || allText.contains("photo") || allText.contains("image")) ->
                ScreenNavigationState.MEDIA_VIEWER
            pkgLower.contains("whatsapp") && allText.contains("chats") ->
                ScreenNavigationState.CHAT_LIST
            roles.contains(UiSemanticRole.SEARCH_INPUT) && !roles.contains(UiSemanticRole.FILTER_SORT_CONTROL) && nodes.count { it.semanticRole == UiSemanticRole.LIST_ITEM.wireValue } <= 5 ->
                ScreenNavigationState.SEARCH_PROMPT
            roles.contains(UiSemanticRole.FILTER_SORT_CONTROL) || (allText.contains("results") && (roles.contains(UiSemanticRole.SEARCH_TRIGGER) || roles.contains(UiSemanticRole.SEARCH_INPUT))) ->
                ScreenNavigationState.SEARCH_RESULTS
            containsAny(allText, CART_REVIEW_KEYWORDS) || (allText.contains("cart") && (allText.contains("checkout") || allText.contains("proceed"))) ->
                ScreenNavigationState.CART_OR_REVIEW
            roles.contains(UiSemanticRole.ADD_TO_CART) || allText.contains("buy now") ->
                ScreenNavigationState.DETAIL_VIEW
            nodes.any { it.cls.contains("WebView", ignoreCase = true) } ->
                ScreenNavigationState.WEBVIEW_OR_CUSTOM
            roles.contains(UiSemanticRole.NAV_TAB) ->
                ScreenNavigationState.HOME_FEED
            else -> ScreenNavigationState.UNKNOWN
        }

        val highlightedRoles = roles
            .filter { it != UiSemanticRole.UNKNOWN && it != UiSemanticRole.TEXT_LABEL && it != UiSemanticRole.LIST_ITEM }
            .take(6)
            .joinToString(",") { it.wireValue }

        val summary = buildString {
            append("nav=").append(navState.wireValue)
            if (dialogKind != ScreenDialogKind.NONE) {
                append(",dialog=").append(dialogKind.wireValue)
            }
            if (highlightedRoles.isNotEmpty()) {
                append(",roles=[").append(highlightedRoles).append(']')
            }
        }

        return ScreenSemanticsAssessment(
            navigationState = navState,
            dialogKind = dialogKind,
            semanticSummary = summary,
        )
    }

    private fun isLikelySendAction(text: String, desc: String, resId: String, yRatio: Float): Boolean {
        if (text == "send" || desc == "send" || desc.startsWith("send ") || resId.contains("send_btn") || resId == "send") {
            return true
        }
        return containsAny("$text $desc $resId", listOf("send message", "send email", "send_button", "ic_send")) && yRatio >= 0.40f
    }

    private fun containsAny(haystack: String, needles: List<String>): Boolean {
        if (haystack.isBlank()) return false
        return needles.any { needle -> haystack.contains(needle) }
    }

    companion object {
        private val SEARCH_KEYWORDS = listOf("search", "find ", "look up", "what are you looking", "query", "et_search", "search_bar", "search_src_text")
        private val ADDRESS_KEYWORDS = listOf("address", "street", "house no", "flat", "pincode", "postal", "landmark", "deliver to input", "apartment")
        private val LOCATION_KEYWORDS = listOf("deliver to", "location", "pincode", "select address", "set location", "detect location", "delivery_location")
        private val ADD_TO_CART_KEYWORDS = listOf("add to cart", "add to bag", "add item to cart", "add item")
        private val CART_KEYWORDS = listOf("view cart", "my cart", "go to cart", "view bag", "my bag", "basket", "cart_icon", "cart button")
        private val CART_REVIEW_KEYWORDS = listOf("bill summary", "to pay", "items in cart", "cart items", "cart (", "subtotal", "delivery charges", "proceed to pay")
        private val CHECKOUT_KEYWORDS = listOf("checkout", "proceed to buy", "proceed to pay", "place order", "pay now", "buy now", "complete order")
        private val ATTACHMENT_KEYWORDS = listOf("attach", "paperclip", "clip", "add_attachment", "attach_btn", "plus_btn")
        private val FILE_PICKER_KEYWORDS = listOf("document", "browse other docs", "files", "pdf", "choose file", "pick document")
        private val MEDIA_GALLERY_KEYWORDS = listOf("gallery", "photos", "camera", "image", "video", "album")
        private val MESSAGE_INPUT_KEYWORDS = listOf("type a message", "message", "reply", "write a comment", "entry", "compose_text", "chat_input")
        private val FILTER_KEYWORDS = listOf("filter", "sort", "price: low", "rating", "brand", "relevance", "refine")
        private val DISMISS_KEYWORDS = listOf("skip", "not now", "maybe later", "no thanks", "dismiss", "don't allow", "deny", "cancel", "never")
        private val BACK_CLOSE_KEYWORDS = listOf("navigate up", "close", "go back", "ic_back", "btn_close")
        private val CONFIRM_KEYWORDS = listOf("allow", "confirm", "continue", "agree", "accept", "ok", "grant", "yes", "while using the app")
        private val DIALOG_WORDS = listOf("allow", "confirm", "are you sure", "delete", "permission", "alert", "ok", "cancel")
        private val MODAL_EXPLICIT_BUTTONS = listOf("allow", "deny", "don't allow", "ok", "got it", "not now", "dismiss", "maybe later", "no thanks")
        private val PROMO_WORDS = listOf("offer", "discount", "subscribe", "upgrade", "rate us", "later", "skip", "not now")

        private fun parseBoundsCenterY(bounds: String): Float {
            val parts = bounds.trim('[', ']').split(',')
            if (parts.size != 4) return 1200f
            val top = parts[1].toFloatOrNull() ?: return 1200f
            val bottom = parts[3].toFloatOrNull() ?: return 1200f
            return (top + bottom) / 2f
        }
    }
}
