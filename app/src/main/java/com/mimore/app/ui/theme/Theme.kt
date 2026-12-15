package com.mimore.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val MimoreMonochromeColorScheme = lightColorScheme(
    primary = MimoreColors.InkBlack,
    onPrimary = MimoreColors.PaperWhite,
    primaryContainer = MimoreColors.CardStock,
    onPrimaryContainer = MimoreColors.InkBlack,
    secondary = MimoreColors.GraphiteGray,
    onSecondary = MimoreColors.PaperWhite,
    secondaryContainer = MimoreColors.CardStock,
    onSecondaryContainer = MimoreColors.InkBlack,
    tertiary = MimoreColors.InkBlack,
    onTertiary = MimoreColors.PaperWhite,
    background = MimoreColors.PaperWhite,
    onBackground = MimoreColors.InkBlack,
    surface = MimoreColors.PaperWhite,
    onSurface = MimoreColors.InkBlack,
    surfaceVariant = MimoreColors.CardStock,
    onSurfaceVariant = MimoreColors.GraphiteGray,
    surfaceContainerLowest = MimoreColors.PaperWhite,
    surfaceContainerLow = MimoreColors.PaperWhite,
    surfaceContainer = MimoreColors.CardStock,
    surfaceContainerHigh = MimoreColors.CardStock,
    surfaceContainerHighest = MimoreColors.CardStock,
    outline = MimoreColors.GraphiteGray,
    outlineVariant = MimoreColors.SubtleInkBorder,
    error = MimoreColors.InkBlack,
    onError = MimoreColors.PaperWhite,
)

@Composable
fun MimoreTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = MimoreMonochromeColorScheme,
        typography = MimoreTypography,
        content = content,
    )
}
