package com.mimore.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

enum class ThemeMode(val wireValue: String, val label: String, val subtitle: String) {
    SYSTEM("system", "System", "Match device setting"),
    WARM_DARK("warm_dark", "Dark", "Warm obsidian"),
    WARM_LIGHT("warm_light", "Light", "Sunlit paper"),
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
    val backgroundTop: Color,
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
 * Warm Obsidian Dark — matte stone (#161513) with warm studio orange (#EB844B)
 * matching Mimore's porcupine icon.
 */
val WarmDarkPalette = MimorePalette(
    isDark = true,
    background = Color(0xFF161513),
    backgroundTop = Color(0xFF1C1B18),
    secondaryBackground = Color(0xFF201F1C),
    surface = Color(0xFF252420),
    elevatedSurface = Color(0xFF2E2D28),
    primaryText = Color(0xFFF2EFE9),
    secondaryText = Color(0xFFB5AFA4),
    mutedText = Color(0xFF827C72),
    accent = Color(0xFFEB844B),
    onAccent = Color(0xFF1B100A),
    accentSubtle = Color(0x22EB844B),
    border = Color(0x16F2EFE9),
    hairline = Color(0x11F2EFE9),
    dockSurface = Color(0xFF24231F),
    dockBorder = Color(0x20F2EFE9),
    success = Color(0xFF6AC496),
    successSubtle = Color(0x206AC496),
    warning = Color(0xFFE8B45B),
    warningSubtle = Color(0x20E8B45B),
    danger = Color(0xFFE27268),
    dangerSubtle = Color(0x20E27268),
    scrim = Color(0x990C0B09),
)

/**
 * Sunlit Stationery Light — warm cotton paper (#F3F0E9) with crisp ivory cards
 * and deep warm studio orange (#C8551E) matching Mimore's porcupine icon.
 */
val WarmLightPalette = MimorePalette(
    isDark = false,
    background = Color(0xFFF3F0E9),
    backgroundTop = Color(0xFFF8F6F0),
    secondaryBackground = Color(0xFFECE8DF),
    surface = Color(0xFFFFFEFA),
    elevatedSurface = Color(0xFFFFFFFF),
    primaryText = Color(0xFF191815),
    secondaryText = Color(0xFF5D5A52),
    mutedText = Color(0xFF8A857A),
    accent = Color(0xFFC8551E),
    onAccent = Color(0xFFFFFEFA),
    accentSubtle = Color(0x18C8551E),
    border = Color(0x14191815),
    hairline = Color(0x10191815),
    dockSurface = Color(0xFFFFFEFA),
    dockBorder = Color(0x18191815),
    success = Color(0xFF1E6B47),
    successSubtle = Color(0x161E6B47),
    warning = Color(0xFF9F6218),
    warningSubtle = Color(0x169F6218),
    danger = Color(0xFFB53D34),
    dangerSubtle = Color(0x16B53D34),
    scrim = Color(0x5C191815),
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
