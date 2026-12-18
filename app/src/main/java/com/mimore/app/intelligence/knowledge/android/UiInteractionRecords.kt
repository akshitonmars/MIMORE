package com.mimore.app.intelligence.knowledge.android

import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.UiSemanticRole

object UiInteractionRecords {
    val entries: List<AndroidKnowledgeRecord> = listOf(
        AndroidKnowledgeRecord(
            id = "ui.accessibility.node_vs_coordinates",
            domain = AndroidKnowledgeDomain.UI_INTERACTION,
            category = "accessibility",
            topic = "AccessibilityNodeInfo vs Coordinate Gestures",
            description = "Standard ViewGroup and Compose semantics expose clickable AccessibilityNodeInfo targets; custom canvases and WebViews may omit node flags.",
            applicableConditions = KnowledgeConditions(
                requiresWebViewOrUnclickable = true,
                navigationStates = setOf(ScreenNavigationState.WEBVIEW_OR_CUSTOM),
                keywords = setOf("webview", "canvas", "tap", "button", "website", "video"),
            ),
            instructions = listOf(
                "Prefer clickable/editable node_id first; use normalized (x_pct, y_pct) gestures only when WebView or custom rendering exposes unclickable visual controls.",
            ),
            sourceUrl = "https://developer.android.com/guide/topics/ui/accessibility",
        ),
        AndroidKnowledgeRecord(
            id = "ui.components.two_stage_search",
            domain = AndroidKnowledgeDomain.UI_INTERACTION,
            category = "ui_components",
            topic = "Two-Stage Search Trigger vs Editable Input",
            description = "Modern Material/Compose toolbars display a non-editable search placeholder that expands into a focused EditText upon tap.",
            applicableConditions = KnowledgeConditions(
                semanticRoles = setOf(UiSemanticRole.SEARCH_TRIGGER, UiSemanticRole.SEARCH_INPUT),
                keywords = setOf("search", "find", "type", "query"),
            ),
            instructions = listOf(
                "If search_trigger is present without editable search_input, tap search_trigger first and type only after search_input appears.",
            ),
            sourceUrl = "https://developer.android.com/develop/ui/compose/components/search-bar",
        ),
        AndroidKnowledgeRecord(
            id = "ui.components.scrollable_lists",
            domain = AndroidKnowledgeDomain.UI_INTERACTION,
            category = "ui_components",
            topic = "RecyclerView & LazyColumn Offscreen Items",
            description = "RecyclerView and Jetpack Compose LazyColumn only materialize visible viewport children in the accessibility tree.",
            applicableConditions = KnowledgeConditions(
                navigationStates = setOf(ScreenNavigationState.SEARCH_RESULTS, ScreenNavigationState.HOME_FEED, ScreenNavigationState.CHAT_LIST),
                keywords = setOf("scroll", "list", "more", "next", "results", "find"),
            ),
            instructions = listOf(
                "Scroll forward/down cleanly when a requested item is not in the visible viewport; stop scrolling if identical screen hashes repeat at list boundaries.",
            ),
            sourceUrl = "https://developer.android.com/develop/ui/views/layout/recyclerview",
        ),
        AndroidKnowledgeRecord(
            id = "ui.components.disabled_and_loading",
            domain = AndroidKnowledgeDomain.UI_INTERACTION,
            category = "ui_components",
            topic = "Loading Indicators & Disabled Controls",
            description = "ProgressBar/shimmer placeholders and enabled=false buttons indicate async work in progress.",
            applicableConditions = KnowledgeConditions(
                navigationStates = setOf(ScreenNavigationState.LOADING),
                keywords = setOf("wait", "loading", "fetching", "disabled"),
            ),
            instructions = listOf(
                "Use 'wait' when ProgressBar/loading copy is active with few clickable controls; never repeatedly tap a disabled control.",
            ),
            sourceUrl = "https://developer.android.com/reference/android/view/accessibility/AccessibilityNodeInfo",
        ),
        AndroidKnowledgeRecord(
            id = "ui.gestures.touch_and_scroll",
            domain = AndroidKnowledgeDomain.UI_INTERACTION,
            category = "gestures",
            topic = "Touch Gestures, Swipes & Bottom Sheets",
            description = "GestureDescription dispatches swipes/taps when node actions are unsupported; bottom sheets dismiss via Back or downward swipe.",
            applicableConditions = KnowledgeConditions(
                requiresLoopRecovery = true,
                keywords = setOf("swipe", "scroll", "gesture", "sheet", "drag", "long press"),
            ),
            instructions = listOf(
                "When ACTION_CLICK or node scroll stalls on custom views, fall back to scroll/Back or normalized coordinate tap.",
            ),
            sourceUrl = "https://developer.android.com/reference/android/accessibilityservice/GestureDescription",
        ),
    )
}
