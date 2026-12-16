package com.mimore.app.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsControllerCompat

private val MimoreMonochromeColorScheme = lightColorScheme(
    primary = MimoreColors.InkPrimary,
    onPrimary = MimoreColors.SurfaceCard,
    primaryContainer = MimoreColors.SurfaceWell,
    onPrimaryContainer = MimoreColors.InkPrimary,
    secondary = MimoreColors.InkSecondary,
    onSecondary = MimoreColors.SurfaceCard,
    secondaryContainer = MimoreColors.SurfaceWell,
    onSecondaryContainer = MimoreColors.InkPrimary,
    tertiary = MimoreColors.InkPrimary,
    onTertiary = MimoreColors.SurfaceCard,
    background = MimoreColors.CanvasPaper,
    onBackground = MimoreColors.InkPrimary,
    surface = MimoreColors.SurfaceCard,
    onSurface = MimoreColors.InkPrimary,
    surfaceVariant = MimoreColors.SurfaceWell,
    onSurfaceVariant = MimoreColors.InkSecondary,
    surfaceContainerLowest = MimoreColors.SurfaceCard,
    surfaceContainerLow = MimoreColors.CanvasPaper,
    surfaceContainer = MimoreColors.SurfaceWell,
    surfaceContainerHigh = MimoreColors.SurfaceWell,
    surfaceContainerHighest = MimoreColors.SurfaceWell,
    outline = MimoreColors.InkSecondary,
    outlineVariant = MimoreColors.CardBorder,
    error = MimoreColors.InkPrimary,
    onError = MimoreColors.SurfaceCard,
)

@Composable
fun MimoreTheme(
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                WindowInsetsControllerCompat(window, view).apply {
                    isAppearanceLightStatusBars = true
                    isAppearanceLightNavigationBars = true
                }
            }
        }
    }

    MaterialTheme(
        colorScheme = MimoreMonochromeColorScheme,
        typography = MimoreTypography,
        content = content,
    )
}
