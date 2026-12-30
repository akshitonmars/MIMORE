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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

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
 * Crisp miniature halftone dot-sphere icon inspired directly by Desk's DottedGlobeCanvas:
 * tilted spherical dot lattice with depth-scaled radii and opacity — zero solid ring outline.
 */
@Composable
fun DeskGlobeIcon(
    tint: Color = MimoreTheme.palette.primaryText,
    @Suppress("UNUSED_PARAMETER") accentTint: Color = MimoreTheme.palette.accent,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val s = this.size.minDimension
        val cx = this.size.width * 0.5f
        val cy = this.size.height * 0.5f
        val r = s * 0.44f
        val minDotR = (s * 0.036f).coerceAtLeast(0.65.dp.toPx())
        val maxDotR = (s * 0.068f).coerceAtLeast(1.15.dp.toPx())

        val tilt = 18.0 * PI / 180.0
        val cosX = cos(tilt).toFloat()
        val sinX = sin(tilt).toFloat()

        // 5 curved parallels across a spherical dome
        val latitudes = listOf(-56f to 4, -28f to 7, 0f to 8, 28f to 7, 56f to 4)
        for ((latDeg, count) in latitudes) {
            val lat = latDeg * PI / 180.0
            val y0 = sin(lat).toFloat()
            val cosLat = cos(lat).toFloat()
            for (i in 0 until count) {
                val lonDeg = if (count == 1) 0f else -76f + (152f * i / (count - 1))
                val lon = lonDeg * PI / 180.0
                val x = cosLat * sin(lon).toFloat()
                val z0 = cosLat * cos(lon).toFloat()

                val ry = y0 * cosX - z0 * sinX
                val rz = y0 * sinX + z0 * cosX
                if (rz <= 0.06f) continue

                val depth = rz.coerceIn(0f, 1f)
                val eased = sqrt(depth)
                val dotR = minDotR + (maxDotR - minDotR) * eased
                val alpha = (0.28f + 0.72f * depth) * (1f - abs(x) * 0.14f).coerceIn(0.65f, 1f)

                drawCircle(
                    color = tint.copy(alpha = alpha),
                    radius = dotR,
                    center = Offset(cx + x * r, cy - ry * r),
                )
            }
        }
    }
}
