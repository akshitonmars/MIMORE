package com.mimore.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

enum class ThemeMode(val wireValue: String, val label: String, val subtitle: String) {
    SYSTEM("system", "System", "Match device setting"),
    WARM_DARK("warm_dark", "Dark", "Always use dark theme"),
    WARM_LIGHT("warm_light", "Light", "Always use light theme"),
    ;

    companion object {
        fun fromWire(value: String?): ThemeMode = when (value?.lowercase()) {
            "system" -> SYSTEM
            "warm_light", "light" -> WARM_LIGHT
            "warm_dark", "dark" -> WARM_DARK
            else -> WARM_DARK
        }
    }
}

@Immutable
data class MimorePalette(
    val isDark: Boolean,
    val background: Color,
    val secondaryBackground: Color,
    val surface: Color,
    val elevatedSurface: Color,
    val primaryText: Color,
    val secondaryText: Color,
    val mutedText: Color,
    val accent: Color,
    val onAccent: Color,
    val accentSubtle: Color,
    val border: Color,
    val hairline: Color,
    val dockSurface: Color,
    val dockBorder: Color,
    val success: Color,
    val successSubtle: Color,
    val warning: Color,
    val warningSubtle: Color,
    val danger: Color,
    val dangerSubtle: Color,
    val scrim: Color,
)

/**
 * Neutral Graphite Dark — calm monochrome instrument palette.
 * High-contrast ink controls with restrained semantic status colors only.
 */
val WarmDarkPalette = MimorePalette(
    isDark = true,
    background = Color(0xFF111113),
    secondaryBackground = Color(0xFF17171A),
    surface = Color(0xFF1D1D21),
    elevatedSurface = Color(0xFF26262B),
    primaryText = Color(0xFFF2F2EF),
    secondaryText = Color(0xFF9E9EA6),
    mutedText = Color(0xFF6E6E76),
    accent = Color(0xFFF2F2EF),
    onAccent = Color(0xFF111113),
    accentSubtle = Color(0x16F2F2EF),
    border = Color(0x1AFFFFFF),
    hairline = Color(0x12FFFFFF),
    dockSurface = Color(0xFF111113),
    dockBorder = Color(0x14FFFFFF),
    success = Color(0xFF57B889),
    successSubtle = Color(0x1C57B889),
    warning = Color(0xFFE0A84E),
    warningSubtle = Color(0x1CE0A84E),
    danger = Color(0xFFE46962),
    dangerSubtle = Color(0x1CE46962),
    scrim = Color(0x99000000),
)

/**
 * Neutral Paper Light — cool stone canvas with crisp white tonal surfaces.
 */
val WarmLightPalette = MimorePalette(
    isDark = false,
    background = Color(0xFFF5F5F3),
    secondaryBackground = Color(0xFFEBEBE8),
    surface = Color(0xFFFFFFFF),
    elevatedSurface = Color(0xFFFFFFFF),
    primaryText = Color(0xFF141416),
    secondaryText = Color(0xFF5B5B62),
    mutedText = Color(0xFF85858D),
    accent = Color(0xFF141416),
    onAccent = Color(0xFFFFFFFF),
    accentSubtle = Color(0x0E141416),
    border = Color(0x14141416),
    hairline = Color(0x10141416),
    dockSurface = Color(0xFFF5F5F3),
    dockBorder = Color(0x14141416),
    success = Color(0xFF1D754E),
    successSubtle = Color(0x141D754E),
    warning = Color(0xFF9C6112),
    warningSubtle = Color(0x149C6112),
    danger = Color(0xFFBC362E),
    dangerSubtle = Color(0x14BC362E),
    scrim = Color(0x59141416),
)

/**
 * Dynamic Compose-state-backed tokens kept backwards-compatible so overlays,
 * dialogs, and voice sheets respond immediately to Dark & Light theme changes.
 */
object MimoreColors {
    internal var activePalette by mutableStateOf(WarmDarkPalette)

    val CanvasPaper: Color get() = activePalette.background
    val SurfaceCard: Color get() = activePalette.surface
    val SurfaceWell: Color get() = activePalette.secondaryBackground
    val SurfaceElevated: Color get() = activePalette.elevatedSurface
    val CardBorder: Color get() = activePalette.border
    val DockBorder: Color get() = activePalette.dockBorder

    val InkPrimary: Color get() = activePalette.primaryText
    val InkSecondary: Color get() = activePalette.secondaryText
    val InkMuted: Color get() = activePalette.mutedText
    val Hairline: Color get() = activePalette.hairline
    val Accent: Color get() = activePalette.accent
    val OnAccent: Color get() = activePalette.onAccent
    val StatusGreen: Color get() = activePalette.success
    val StatusWarning: Color get() = activePalette.warning
    val StatusDanger: Color get() = activePalette.danger

    // Backwards-compatible aliases
    val InkBlack: Color get() = InkPrimary
    val CharcoalInk: Color get() = InkPrimary
    val PaperWhite: Color get() = CanvasPaper
    val WarmLinen: Color get() = SurfaceWell
    val CardStock: Color get() = SurfaceWell
    val GraphiteGray: Color get() = InkSecondary
    val SubtleInkBorder: Color get() = CardBorder
}
