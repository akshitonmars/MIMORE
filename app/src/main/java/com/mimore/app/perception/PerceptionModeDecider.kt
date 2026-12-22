package com.mimore.app.perception

import javax.inject.Inject
import javax.inject.Singleton

enum class PerceptionMode(val wireValue: String) {
    XML_ONLY("XML_ONLY"),
    SOM_VISION("SOM_VISION"),
}

/**
 * Speed-first Smart Hybrid Selector.
 * Defaults to fast `XML_ONLY` whenever the accessibility tree is already readable,
 * and escalates to 720px Set-of-Mark vision (`SOM_VISION`) ONLY when the screen
 * genuinely needs visual grounding (unclickable/canvas/WebView, high unlabeled-icon
 * ratio, gallery/media picker with unlabeled tiles, or LoopGuard Strike 1+ recovery).
 */
@Singleton
class PerceptionModeDecider @Inject constructor(
    private val uiTreePruner: UiTreePruner,
) {
    constructor() : this(UiTreePruner(PiiRedactor()))

    private val mediaPickerTokens = listOf(
        "gallery",
        "photos",
        "media",
        "camera",
        "pinterest",
    )

    fun decide(
        screen: PrunedScreen,
        loopGuardStrike: Int = 0,
        forceMode: PerceptionMode? = null,
    ): PerceptionMode {
        if (forceMode != null) return forceMode
        // LoopGuard Strike 1+ recovery always escalates to SoM Vision.
        if (loopGuardStrike >= 1) return PerceptionMode.SOM_VISION
        // Canvas / WebView / unclickable screens always need vision.
        if (screen.isEmptyOrUnclickable || screen.navigationState == ScreenNavigationState.WEBVIEW_OR_CUSTOM) {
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
        val clickableTotal = screen.clickableCount.coerceAtLeast(1)
        val unlabeledRatio = unlabeledClickables.toFloat() / clickableTotal.toFloat()

        // Escalate only when a meaningful share of interactive controls lack XML labels.
        if (unlabeledClickables >= 3 && unlabeledRatio >= 0.30f) {
            return PerceptionMode.SOM_VISION
        }

        val pkgLower = screen.packageName.lowercase()
        val isMediaPicker = mediaPickerTokens.any { pkgLower.contains(it) } ||
            (pkgLower.contains("whatsapp") && (
                screen.navigationState == ScreenNavigationState.ATTACHMENT_SHEET ||
                    screen.navigationState == ScreenNavigationState.SHARE_CHOOSER
                ))
        if (isMediaPicker && unlabeledClickables >= 2) {
            return PerceptionMode.SOM_VISION
        }

        // Everything else with readable XML labels stays on ultra-fast XML_ONLY.
        return PerceptionMode.XML_ONLY
    }
}
