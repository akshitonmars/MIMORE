package com.mimore.app.ui.theme

import android.app.Activity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsControllerCompat

val LocalMimorePalette = staticCompositionLocalOf<MimorePalette> { WarmDarkPalette }

object MimoreTheme {
    val palette: MimorePalette
        @Composable
        @ReadOnlyComposable
        get() = LocalMimorePalette.current
}

private fun MimorePalette.toMaterialColorScheme(): ColorScheme {
    return if (isDark) {
        darkColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = elevatedSurface,
            onPrimaryContainer = primaryText,
            secondary = secondaryText,
            onSecondary = background,
            secondaryContainer = surface,
            onSecondaryContainer = primaryText,
            tertiary = accent,
            onTertiary = onAccent,
            background = background,
            onBackground = primaryText,
            surface = surface,
            onSurface = primaryText,
            surfaceVariant = secondaryBackground,
            onSurfaceVariant = secondaryText,
            surfaceContainerLowest = background,
            surfaceContainerLow = secondaryBackground,
            surfaceContainer = surface,
            surfaceContainerHigh = elevatedSurface,
            surfaceContainerHighest = elevatedSurface,
            outline = mutedText,
            outlineVariant = border,
            error = danger,
            onError = background,
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = elevatedSurface,
            onPrimaryContainer = primaryText,
            secondary = secondaryText,
            onSecondary = background,
            secondaryContainer = surface,
            onSecondaryContainer = primaryText,
            tertiary = accent,
            onTertiary = onAccent,
            background = background,
            onBackground = primaryText,
            surface = surface,
            onSurface = primaryText,
            surfaceVariant = secondaryBackground,
            onSurfaceVariant = secondaryText,
            surfaceContainerLowest = background,
            surfaceContainerLow = secondaryBackground,
            surfaceContainer = surface,
            surfaceContainerHigh = elevatedSurface,
            surfaceContainerHighest = elevatedSurface,
            outline = mutedText,
            outlineVariant = border,
            error = danger,
            onError = onAccent,
        )
    }
}

@Composable
fun MimoreTheme(
    themeMode: ThemeMode = ThemeMode.WARM_DARK,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.WARM_DARK -> true
        ThemeMode.WARM_LIGHT -> false
    }
    val target = if (useDark) WarmDarkPalette else WarmLightPalette

    // Smoothly animate core surface transitions when toggling themes.
    val bg by animateColorAsState(target.background, tween(220), label = "theme_bg")
    val secBg by animateColorAsState(target.secondaryBackground, tween(220), label = "theme_sec_bg")
    val surf by animateColorAsState(target.surface, tween(220), label = "theme_surf")
    val elev by animateColorAsState(target.elevatedSurface, tween(220), label = "theme_elev")
    val ink by animateColorAsState(target.primaryText, tween(220), label = "theme_ink")
    val secInk by animateColorAsState(target.secondaryText, tween(220), label = "theme_sec_ink")
    val muted by animateColorAsState(target.mutedText, tween(220), label = "theme_muted")
    val accent by animateColorAsState(target.accent, tween(220), label = "theme_accent")
    val onAccent by animateColorAsState(target.onAccent, tween(220), label = "theme_on_accent")

    val animatedPalette = target.copy(
        background = bg,
        secondaryBackground = secBg,
        surface = surf,
        elevatedSurface = elev,
        primaryText = ink,
        secondaryText = secInk,
        mutedText = muted,
        accent = accent,
        onAccent = onAccent,
    )

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            MimoreColors.activePalette = target
            val window = (view.context as? Activity)?.window
            if (window != null) {
                @Suppress("DEPRECATION")
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                @Suppress("DEPRECATION")
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
                WindowInsetsControllerCompat(window, view).apply {
                    isAppearanceLightStatusBars = !useDark
                    isAppearanceLightNavigationBars = !useDark
                }
            }
        }
    } else {
        MimoreColors.activePalette = target
    }

    CompositionLocalProvider(LocalMimorePalette provides animatedPalette) {
        MaterialTheme(
            colorScheme = animatedPalette.toMaterialColorScheme(),
            typography = MimoreTypography,
            content = content,
        )
    }
}

@Suppress("unused")
fun Color.withSoftAlpha(alpha: Float): Color = copy(alpha = alpha)
