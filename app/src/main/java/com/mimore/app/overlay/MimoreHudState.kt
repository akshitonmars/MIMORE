package com.mimore.app.overlay

import androidx.compose.runtime.Immutable

enum class MimoreHudState {
    HIDDEN,
    HUD_WAKE,
    HUD_ACTIVE_PILL,
    HUD_STEER_SHEET,
    HUD_RESULT,
    HUD_CONFIRM,
}

enum class HudOrbMode {
    IDLE,
    LISTENING,
    THINKING,
    ACTING,
    WAITING,
}

@Immutable
data class HudQuickChip(
    val label: String,
    val prompt: String,
)

@Immutable
data class HudStepEntry(
    val stepNumber: Int,
    val label: String,
    val appLabel: String = "",
    val isCurrent: Boolean = false,
)

@Immutable
data class HudLiveOverlayData(
    val hudState: MimoreHudState = MimoreHudState.HIDDEN,
    val orbMode: HudOrbMode = HudOrbMode.IDLE,
    val tickerText: String = "Working…",
    val tickerKey: String = "",
    val currentStep: Int = 0,
    val maxSteps: Int = 15,
    val taskStartedAtMs: Long = 0L,
    val isPaused: Boolean = false,
    val goalText: String = "",
    val currentAppLabel: String = "",
    val stepTimeline: List<HudStepEntry> = emptyList(),
    val stepHistory: List<String> = emptyList(),
    val transcript: String = "",
    val micAmplitude: Float = 0.08f,
    val isKeyboardInputMode: Boolean = false,
    val foregroundPackage: String = "",
    val resultTitle: String = "",
    val resultBody: String = "",
    val resultUrl: String? = null,
    val confirmPrompt: String = "",
    val confirmDetail: String = "",
    val isDodgedToTop: Boolean = false,
)

fun quickChipsForPackage(packageName: String): List<HudQuickChip> {
    val pkg = packageName.lowercase()
    return when {
        pkg.contains("whatsapp") || pkg.contains("telegram") || pkg.contains("messaging") -> listOf(
            HudQuickChip("Handle this chat", "Read and handle this chat"),
            HudQuickChip("Summarize", "Summarize this conversation"),
        )
        pkg.contains("grofers") || pkg.contains("blinkit") || pkg.contains("zepto") ||
            pkg.contains("amazon") || pkg.contains("flipkart") || pkg.contains("zomato") ||
            pkg.contains("swiggy") -> listOf(
            HudQuickChip("Compare in Desk", "Compare prices for items on screen"),
            HudQuickChip("Guide me", "Help me complete this order safely"),
        )
        pkg.contains("chrome") || pkg.contains("browser") || pkg.contains("firefox") -> listOf(
            HudQuickChip("Summarize page", "Summarize this page"),
            HudQuickChip("Compare in Desk", "Open and compare in Desk"),
        )
        else -> listOf(
            HudQuickChip("Act on this screen", "Help me with what's on my screen"),
            HudQuickChip("Ask Desk", "Search the web for this"),
        )
    }
}
