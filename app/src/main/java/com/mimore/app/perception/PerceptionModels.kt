package com.mimore.app.perception

import kotlinx.serialization.Serializable

enum class UiSemanticRole(val wireValue: String) {
    SEARCH_INPUT("search_input"),
    SEARCH_TRIGGER("search_trigger"),
    LOCATION_SELECTOR("location_selector"),
    ADDRESS_INPUT("address_input"),
    CART_BUTTON("cart_button"),
    ADD_TO_CART("add_to_cart"),
    CHECKOUT_CTA("checkout_cta"),
    SEND_ACTION("send_action"),
    ATTACHMENT_BUTTON("attachment_button"),
    FILE_PICKER_OPTION("file_picker_option"),
    MEDIA_OR_GALLERY("media_gallery"),
    FILTER_SORT_CONTROL("filter_sort"),
    NAV_TAB("nav_tab"),
    BACK_OR_CLOSE("back_close"),
    CONFIRMATION_CTA("confirm_cta"),
    DIALOG_DISMISS("dialog_dismiss"),
    MESSAGE_INPUT("message_input"),
    INPUT_FIELD("input_field"),
    LIST_ITEM("list_item"),
    ACTION_BUTTON("action_button"),
    TEXT_LABEL("label"),
    UNKNOWN("unknown"),
}

enum class ScreenNavigationState(val wireValue: String) {
    HOME_FEED("home_feed"),
    VIDEO_AD("video_ad"),
    VIDEO_PLAYER("video_player"),
    SEARCH_INPUT("search_input"),
    SEARCH_PROMPT("search_prompt"),
    SEARCH_RESULTS("search_results"),
    DETAIL_VIEW("detail_view"),
    CART_OR_REVIEW("cart_review"),
    CHECKOUT_OR_PAYMENT("checkout_payment"),
    CHAT_LIST("chat_list"),
    CONVERSATION_THREAD("conversation_thread"),
    MEDIA_VIEWER("media_viewer"),
    ATTACHMENT_SHEET("attachment_sheet"),
    SYSTEM_DIALOG("system_dialog"),
    PERMISSION_PROMPT("permission_prompt"),
    SETTINGS_PANEL("settings_panel"),
    SHARE_CHOOSER("share_chooser"),
    WEBVIEW_OR_CUSTOM("webview_custom"),
    LOADING("loading"),
    UNKNOWN("unknown"),
}

enum class ScreenDialogKind(val wireValue: String) {
    NONE("none"),
    CONFIRMATION("confirmation"),
    INFORMATIONAL("informational"),
    PERMISSION("permission"),
    PROMO_NUDGE("promo_nudge"),
}

data class NodeBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    val isValidArea: Boolean get() = width > 0 && height > 0

    fun toCompactString(): String = "[$left,$top,$right,$bottom]"
}

/**
 * Pure Kotlin snapshot of an AccessibilityNodeInfo so pruning and PII redaction
 * can run deterministically off the main binder thread and in JVM unit tests.
 */
data class RawUiNode(
    val packageName: String,
    val className: String,
    val viewIdResourceName: String? = null,
    val text: String? = null,
    val contentDescription: String? = null,
    val hintText: String? = null,
    val isClickable: Boolean = false,
    val isEditable: Boolean = false,
    val isScrollable: Boolean = false,
    val canScrollUp: Boolean = false,
    val canScrollDown: Boolean = false,
    val isCheckable: Boolean = false,
    val isChecked: Boolean = false,
    val isSelected: Boolean = false,
    val isPassword: Boolean = false,
    val isEnabled: Boolean = true,
    val isVisibleToUser: Boolean = true,
    val bounds: NodeBounds = NodeBounds(0, 0, 100, 40),
    val children: List<RawUiNode> = emptyList(),
)

@Serializable
data class PrunedUiNode(
    val nodeId: Int,
    val cls: String,
    val text: String? = null,
    val desc: String? = null,
    val hint: String? = null,
    val resId: String? = null,
    val bounds: String,
    val clickable: Boolean = false,
    val parentClickable: Boolean = false,
    val editable: Boolean = false,
    val scrollable: Boolean = false,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val ocrLabel: String? = null,
    val isVirtualOcr: Boolean = false,
    val semanticRole: String = UiSemanticRole.UNKNOWN.wireValue,
)

data class NodeTarget(
    val nodeId: Int,
    val bounds: NodeBounds,
    val viewIdResourceName: String?,
    val rawText: String?,
    val contentDescription: String?,
    val className: String,
    val semanticRole: UiSemanticRole = UiSemanticRole.UNKNOWN,
    val isVirtualOcr: Boolean = false,
)

data class PrunedScreen(
    val packageName: String,
    val nodes: List<PrunedUiNode>,
    val nodeTargets: Map<Int, NodeTarget>,
    val compactText: String,
    val screenHash: String,
    val structuralFingerprint: String,
    val clickableCount: Int,
    val estimatedTokens: Int,
    val isLoading: Boolean = false,
    val navigationState: ScreenNavigationState = ScreenNavigationState.UNKNOWN,
    val dialogKind: ScreenDialogKind = ScreenDialogKind.NONE,
    val semanticSummary: String = "",
    val appName: String = "",
    val keyboardOpen: Boolean = false,
    val scrollableUp: Boolean = false,
    val scrollableDown: Boolean = false,
    val screenWidthPx: Int = 1080,
    val screenHeightPx: Int = 2400,
    val passwordBounds: List<NodeBounds> = emptyList(),
    val ocrEnrichedCount: Int = 0,
) {
    val isEmptyOrUnclickable: Boolean
        get() = nodes.isEmpty() || clickableCount == 0
}
