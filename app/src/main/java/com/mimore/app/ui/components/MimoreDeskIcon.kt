package com.mimore.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
 * Custom "Smart Window" vector glyph for Mimore Desk (24dp viewport, 1.75dp rounded stroke):
 * - Single rounded browser window frame with a subtle horizontal top header line.
 * - One crisp filled inner dot that pulses warmly (#FF6A00) while any background Desk run is active.
 */
@Composable
fun MimoreDeskIcon(
    isActiveRunning: Boolean = false,
    tint: Color = MimoreTheme.palette.primaryText,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    val activeAccent = Color(0xFFFF6A00)
    val transition = rememberInfiniteTransition(label = "desk_window_pulse")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1150, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "desk_dot_pulse",
    )

    Canvas(modifier = modifier.size(size)) {
        val scale = this.size.minDimension / 24f
        val strokeW = 1.75f * scale
        val stroke = Stroke(width = strokeW, cap = StrokeCap.Round)

        val padX = 2.6f * scale
        val padY = 4.2f * scale
        val rectW = 24f * scale - padX * 2f
        val rectH = 24f * scale - padY * 2f

        // Outer rounded browser window
        drawRoundRect(
            color = tint,
            topLeft = Offset(padX, padY),
            size = Size(rectW, rectH),
            cornerRadius = CornerRadius(4.2f * scale, 4.2f * scale),
            style = stroke,
        )

        // Subtle horizontal top header bar divider
        val barY = padY + 4.9f * scale
        drawLine(
            color = tint.copy(alpha = 0.72f),
            start = Offset(padX + strokeW * 0.5f, barY),
            end = Offset(padX + rectW - strokeW * 0.5f, barY),
            strokeWidth = 1.35f * scale,
            cap = StrokeCap.Round,
        )

        // Inner dot inside canvas area — pulses warm orange (#FF6A00) when Desk runs are live
        val dotCenter = Offset(padX + rectW * 0.34f, barY + (padY + rectH - barY) * 0.52f)
        val dotBaseR = 2.05f * scale

        if (isActiveRunning) {
            drawCircle(
                color = activeAccent.copy(alpha = 0.16f + 0.16f * pulse),
                radius = dotBaseR * (1.75f + 0.55f * pulse),
                center = dotCenter,
            )
            drawCircle(
                color = activeAccent.copy(alpha = 0.85f + 0.15f * pulse),
                radius = dotBaseR * (0.98f + 0.18f * pulse),
                center = dotCenter,
            )
        } else {
            drawCircle(
                color = tint,
                radius = dotBaseR,
                center = dotCenter,
            )
        }
    }
}
