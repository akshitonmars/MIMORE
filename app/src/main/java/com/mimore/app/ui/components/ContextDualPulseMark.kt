package com.mimore.app.ui.components

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mimore.app.context.ContextPulseState
import com.mimore.app.ui.theme.MimoreTheme
import kotlin.math.PI
import kotlin.math.sin

/**
 * Desaturated sage/emerald ink accent dedicated to Mimore Context.
 * Intentionally distinct from the Pro waitlist banner's tinted green fill.
 */
fun contextSageInk(isDark: Boolean): Color =
    if (isDark) Color(0xFF7FA898) else Color(0xFF336657)

fun contextSageSubtle(isDark: Boolean): Color =
    if (isDark) Color(0x1E7FA898) else Color(0x15336657)

/**
 * Flat 2D dual-pulse halftone mark:
 *   - leading dot  = them
 *   - trailing dot = you
 * Matches Mimore's flat minimalist editorial stationery aesthetic (no 3D gloss, no neon glow).
 */
@Composable
fun ContextDualPulseMark(
    state: ContextPulseState = ContextPulseState.IDLE,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val sage = contextSageInk(p.isDark)
    val pausedInk = if (p.isDark) Color(0xFFD69F58) else Color(0xFF9C5D17)

    val targetPrimaryColor = when (state) {
        ContextPulseState.PAUSED_FOR_USER -> pausedInk
        ContextPulseState.COMPLETED -> p.mutedText
        else -> sage
    }
    val dotColor by animateColorAsState(
        targetValue = targetPrimaryColor,
        animationSpec = tween(220),
        label = "ctx_mark_color",
    )

    val durationMs = when (state) {
        ContextPulseState.THEM_TYPING, ContextPulseState.RECORDING -> 950
        ContextPulseState.THINKING, ContextPulseState.DRAFTING -> 1050
        ContextPulseState.DEBOUNCING_BURST -> 1500
        ContextPulseState.PAUSED_FOR_USER -> 1800
        else -> 2800
    }

    val transition = rememberInfiniteTransition(label = "ctx_dual_pulse")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMs, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ctx_phase",
    )

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cy = h * 0.5f
        val baseR = minOf(w, h) * 0.19f
        val themCenter = Offset(w * 0.30f, cy)
        val youCenter = Offset(w * 0.70f, cy)

        val waveA = (sin(phase.toDouble()).toFloat() + 1f) * 0.5f
        val waveB = (sin(phase.toDouble() - 1.25).toFloat() + 1f) * 0.5f

        val (themScale, youScale, themAlpha, youAlpha) = when (state) {
            ContextPulseState.IDLE, ContextPulseState.WAITING ->
                Quad(0.92f + 0.14f * waveA, 0.92f + 0.14f * waveB, 0.58f + 0.28f * waveA, 0.78f + 0.20f * waveB)
            ContextPulseState.THEM_TYPING, ContextPulseState.RECORDING ->
                Quad(0.90f + 0.32f * waveA, 0.85f, 0.75f + 0.25f * waveA, 0.42f)
            ContextPulseState.DEBOUNCING_BURST ->
                Quad(0.96f + 0.10f * waveA, 0.96f + 0.10f * waveA, 0.55f + 0.18f * waveA, 0.55f + 0.18f * waveA)
            ContextPulseState.THINKING, ContextPulseState.DRAFTING ->
                Quad(0.84f, 0.92f + 0.34f * waveA, 0.42f, 0.78f + 0.22f * waveA)
            ContextPulseState.PAUSED_FOR_USER ->
                Quad(0.95f, 0.95f, 0.72f + 0.22f * waveA, 0.72f + 0.22f * waveA)
            ContextPulseState.COMPLETED ->
                Quad(0.88f, 0.88f, 0.55f, 0.85f)
        }

        // Subtle halftone echo ring on active side (flat 2D ink style)
        val echoAlpha = when (state) {
            ContextPulseState.THEM_TYPING, ContextPulseState.RECORDING -> 0.18f * waveA
            ContextPulseState.THINKING, ContextPulseState.DRAFTING -> 0.20f * waveA
            else -> 0.08f
        }
        if (state == ContextPulseState.THEM_TYPING || state == ContextPulseState.RECORDING) {
            drawCircle(
                color = dotColor.copy(alpha = echoAlpha),
                radius = baseR * (1.25f + 0.55f * waveA),
                center = themCenter,
            )
        } else if (state == ContextPulseState.THINKING || state == ContextPulseState.DRAFTING) {
            drawCircle(
                color = dotColor.copy(alpha = echoAlpha),
                radius = baseR * (1.25f + 0.55f * waveA),
                center = youCenter,
            )
        }

        // Halftone outer whisper ring for crisp dual-dot editorial silhouette
        drawCircle(
            color = p.primaryText.copy(alpha = if (p.isDark) 0.14f else 0.10f),
            radius = baseR * themScale * 1.18f,
            center = themCenter,
        )
        // Leading dot = them
        drawCircle(
            color = dotColor.copy(alpha = themAlpha * 0.82f),
            radius = baseR * themScale,
            center = themCenter,
        )
        // Trailing dot = you (solid ink contrast)
        drawCircle(
            color = dotColor.copy(alpha = youAlpha),
            radius = baseR * youScale,
            center = youCenter,
        )
    }
}

private data class Quad(val a: Float, val b: Float, val c: Float, val d: Float)
