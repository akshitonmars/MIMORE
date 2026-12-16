package com.mimore.app.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Refined tactile paper-and-ink tokens for Mimore.
 * Soft tonal layering with subtle hairlines — no heavy black wireframes.
 */
object MimoreColors {
    val CanvasPaper = Color(0xFFF5F3EE)
    val SurfaceCard = Color(0xFFFFFFFF)
    val SurfaceWell = Color(0xFFECE9E1)
    val CardBorder = Color(0xFFE5E1D8)
    val DockBorder = Color(0xFFE2DED5)

    val InkPrimary = Color(0xFF161614)
    val InkSecondary = Color(0xFF5E5C56)
    val InkMuted = Color(0xFF928F86)
    val Hairline = Color(0x12161614) // #161614 at ~7% alpha
    val StatusGreen = Color(0xFF1F7A4C)

    // Backwards-compatible aliases used by existing overlay/theme references
    val InkBlack = InkPrimary
    val CharcoalInk = InkPrimary
    val PaperWhite = CanvasPaper
    val WarmLinen = SurfaceWell
    val CardStock = SurfaceWell
    val GraphiteGray = InkSecondary
    val SubtleInkBorder = CardBorder
}
