package com.mimore.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mimore.app.ui.theme.MimoreTheme

/**
 * Whisper-quiet, ultra-minimal monochrome Desk window outline icon.
 * Matches the muted stroke weight (1.5dp) and tint of sidebar Settings & History icons:
 * just a single rounded rectangle with one thin horizontal header hairline.
 * No colored dots, no pulsing, no inner sparkles.
 */
@Composable
fun DeskIcon(
    tint: Color = MimoreTheme.palette.secondaryText,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val scale = this.size.minDimension / 24f
        val strokeW = 1.5.dp.toPx() * (20f / 24f).coerceAtLeast(0.75f)
        val stroke = Stroke(width = strokeW, cap = StrokeCap.Round)

        val padX = 3.0f * scale
        val padY = 4.6f * scale
        val rectW = 24f * scale - padX * 2f
        val rectH = 24f * scale - padY * 2f

        drawRoundRect(
            color = tint,
            topLeft = Offset(padX, padY),
            size = Size(rectW, rectH),
            cornerRadius = CornerRadius(3.8f * scale, 3.8f * scale),
            style = stroke,
        )

        val headerY = padY + 4.8f * scale
        drawLine(
            color = tint.copy(alpha = 0.80f),
            start = Offset(padX + strokeW * 0.4f, headerY),
            end = Offset(padX + rectW - strokeW * 0.4f, headerY),
            strokeWidth = strokeW * 0.85f,
            cap = StrokeCap.Round,
        )
    }
}
