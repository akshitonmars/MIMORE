package com.mimore.app.perception

import javax.inject.Inject
import javax.inject.Singleton

enum class PerceptionMode(val wireValue: String) {
    XML_ONLY("XML_ONLY"),
    SOM_VISION("SOM_VISION"),
}

/**
 * Smart Hybrid Selector deciding when fast XML_ONLY is enough versus when
 * Set-of-Mark vision (`SOM_VISION`) is required for accuracy.
 */
@Singleton
class PerceptionModeDecider @Inject constructor(
    private val uiTreePruner: UiTreePruner,
) {
    constructor() : this(UiTreePruner(PiiRedactor()))
    private val textHeavyPackages = setOf(
        "com.android.settings",
        "com.samsung.android.settings",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.google.android.dialer",
        "com.android.contacts",
        "com.android.mms",
        "com.google.android.apps.messaging",
        "com.android.deskclock",
        "com.google.android.deskclock",
        "com.google.android.calculator",
        "com.android.calculator2",
    )

    private val visualAppTokens = listOf(
        "gallery",
        "photos",
        "media",
        "zepto",
        "zomato",
        "swiggy",
        "blinkit",
        "instamart",
        "com.android.vending",
        "instagram",
        "amazon",
        "flipkart",
        "meesho",
        "myntra",
        "youtube",
        "pinterest",
        "maps",
        "uber",
        "ola",
        "rapido",
        "netflix",
        "spotify",
        "camera",
    )

    fun decide(
        screen: PrunedScreen,
        loopGuardStrike: Int = 0,
        forceMode: PerceptionMode? = null,
    ): PerceptionMode {
        if (forceMode != null) return forceMode
        // LoopGuard Strike 1+ recovery always escalates to SoM Vision.
        if (loopGuardStrike >= 1) return PerceptionMode.SOM_VISION
        if (screen.isEmptyOrUnclickable || screen.navigationState == ScreenNavigationState.WEBVIEW_OR_CUSTOM) {
            return PerceptionMode.SOM_VISION
        }

        val pkgLower = screen.packageName.lowercase()
        val isVisualApp = visualAppTokens.any { pkgLower.contains(it) }
        val isWhatsAppMediaPicker = pkgLower.contains("whatsapp") && (
            screen.navigationState == ScreenNavigationState.ATTACHMENT_SHEET ||
                screen.navigationState == ScreenNavigationState.SHARE_CHOOSER ||
                screen.nodes.any {
                    val combined = "${it.text.orEmpty()} ${it.desc.orEmpty()}".lowercase()
                    combined.contains("gallery") || combined.contains("media") || combined.contains("photo")
                }
            )
        if (isVisualApp || isWhatsAppMediaPicker) {
            return PerceptionMode.SOM_VISION
        }

        val unlabeledClickables = screen.nodes.count { node ->
            node.clickable &&
                node.enabled &&
                node.text.isNullOrBlank() &&
                node.desc.isNullOrBlank() &&
                node.ocrLabel.isNullOrBlank() &&
                uiTreePruner.cleanResourceId(node.resId) == null
        }
        if (unlabeledClickables >= 2) {
            return PerceptionMode.SOM_VISION
        }

        val isPredictableTextScreen = pkgLower in textHeavyPackages ||
            screen.navigationState == ScreenNavigationState.SETTINGS_PANEL ||
            screen.navigationState == ScreenNavigationState.PERMISSION_PROMPT ||
            (screen.dialogKind != ScreenDialogKind.NONE && unlabeledClickables == 0)

        return if (isPredictableTextScreen) PerceptionMode.XML_ONLY else PerceptionMode.SOM_VISION
    }
}
