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
import kotlin.math.cos
import kotlin.math.sin

/**
 * Minimal monochrome Desk window outline icon kept for secondary inline contexts.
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

/**
 * Custom editorial mini dotted-globe / live-browser icon for the Sidebar Desk Workspace card
 * and Desk History rows so Desk is unmistakable at a glance.
 */
@Composable
fun DeskGlobeIcon(
    tint: Color = MimoreTheme.palette.primaryText,
    accentTint: Color = MimoreTheme.palette.accent,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.minDimension
        val cx = this.size.width * 0.5f
        val cy = this.size.height * 0.5f
        val r = s * 0.39f
        val strokeW = (s * 0.068f).coerceAtLeast(1.1.dp.toPx())
        val stroke = Stroke(width = strokeW, cap = StrokeCap.Round)

        // Outer meridian sphere outline
        drawCircle(
            color = tint.copy(alpha = 0.82f),
            radius = r,
            center = Offset(cx, cy),
            style = stroke,
        )

        // Tilted dotted latitude rings inside the mini globe
        val rings = listOf(-0.42f, 0f, 0.42f)
        val dotBaseR = (s * 0.044f).coerceAtLeast(0.85.dp.toPx())
        rings.forEach { latNorm ->
            val y = cy + latNorm * r
            val ringHalfW = r * kotlin.math.sqrt((1f - latNorm * latNorm).coerceAtLeast(0.05f))
            val dots = if (latNorm == 0f) 5 else 3
            for (i in 0 until dots) {
                val frac = if (dots == 1) 0f else (i.toFloat() / (dots - 1)) * 2f - 1f
                val x = cx + frac * ringHalfW * 0.72f
                val alpha = 0.45f + (1f - kotlin.math.abs(frac)) * 0.50f
                drawCircle(
                    color = tint.copy(alpha = alpha),
                    radius = dotBaseR * (0.78f + (1f - kotlin.math.abs(frac)) * 0.32f),
                    center = Offset(x, y),
                )
            }
        }

        // Single warm live-research beacon dot at upper-right orbit
        val angle = -0.68
        val bx = cx + cos(angle).toFloat() * (r * 0.94f)
        val by = cy + sin(angle).toFloat() * (r * 0.94f)
        drawCircle(
            color = accentTint.copy(alpha = 0.28f),
            radius = dotBaseR * 2.15f,
            center = Offset(bx, by),
        )
        drawCircle(
            color = accentTint,
            radius = dotBaseR * 1.18f,
            center = Offset(bx, by),
        )
    }
}
