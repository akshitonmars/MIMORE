package com.mimore.app.intelligence.knowledge.android

import com.mimore.app.perception.ScreenDialogKind
import com.mimore.app.perception.ScreenNavigationState

object DeviceCompatibilityRecords {
    val entries: List<AndroidKnowledgeRecord> = listOf(
        AndroidKnowledgeRecord(
            id = "compat.oem.restricted_settings_and_perms",
            domain = AndroidKnowledgeDomain.DEVICE_COMPATIBILITY,
            category = "compatibility",
            topic = "OEM Skins, Restricted Settings & Permission Dialogs",
            description = "Xiaomi HyperOS, Samsung One UI, OPPO/Realme ColorOS, and Vivo Funtouch customize settings labels and Android 13+ restricted sideload permissions.",
            applicableConditions = KnowledgeConditions(
                minSdk = 33,
                dialogKinds = setOf(ScreenDialogKind.PERMISSION),
                navigationStates = setOf(ScreenNavigationState.SETTINGS_PANEL, ScreenNavigationState.PERMISSION_PROMPT),
                manufacturerKeywords = setOf("xiaomi", "redmi", "poco", "samsung", "oneplus", "oppo", "realme", "vivo"),
                keywords = setOf("settings", "permission", "restricted", "allow", "battery", "autostart"),
            ),
            instructions = listOf(
                "Match OEM dialogs by semantic intent ('Allow', 'While using', 'OK', 'Settings') instead of exact stock-Pixel string positions.",
            ),
            sourceUrl = "https://developer.android.com/about/versions/13/behavior-changes-all",
        ),
        AndroidKnowledgeRecord(
            id = "compat.display.aspect_and_nav_mode",
            domain = AndroidKnowledgeDomain.DEVICE_COMPATIBILITY,
            category = "compatibility",
            topic = "Screen Resolutions, Aspect Ratios & Nav Bars",
            description = "Devices vary between edge-to-edge gesture navigation and 3-button nav bars, shifting absolute pixel coordinates.",
            applicableConditions = KnowledgeConditions(
                requiresWebViewOrUnclickable = true,
                keywords = setOf("gesture", "back", "home", "coordinate", "bottom", "tab"),
            ),
            instructions = listOf(
                "Never rely on hardcoded pixel coordinates; use node_id, global Back/Home actions, or normalized screen percentages (x_pct, y_pct).",
            ),
            sourceUrl = "https://developer.android.com/develop/ui/views/layout/edge-to-edge",
        ),
    )
}
