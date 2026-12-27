package com.mimore.app.voice.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mimore.app.data.prefs.VoiceProfile
import com.mimore.app.ui.theme.MimoreTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class VoiceOrbState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
}

/**
 * Deterministic organic silhouette & kinetic signature mapped to each selectable voice profile.
 */
data class OrbSignature(
    val lobeCount: Int,
    val baseFreq: Float,
    val secondaryHarmonic: Float,
    val dotRings: Int,
    val dotScale: Float,
    val elasticity: Float,
    val accentMix: Float,
    val driftSpeed: Float,
) {
    companion object {
        fun forVoice(profile: VoiceProfile): OrbSignature = when (profile) {
            VoiceProfile.ARIA -> OrbSignature(
                lobeCount = 3,
                baseFreq = 0.80f,
                secondaryHarmonic = 0.14f,
                dotRings = 3,
                dotScale = 1.00f,
                elasticity = 0.88f,
                accentMix = 0.88f,
                driftSpeed = 0.78f,
            )
            VoiceProfile.ROHAN -> OrbSignature(
                lobeCount = 2,
                baseFreq = 0.66f,
                secondaryHarmonic = 0.10f,
                dotRings = 3,
                dotScale = 1.04f,
                elasticity = 0.70f,
                accentMix = 0.25f,
                driftSpeed = 0.62f,
            )
            VoiceProfile.MEERA -> OrbSignature(
                lobeCount = 4,
                baseFreq = 1.04f,
                secondaryHarmonic = 0.18f,
                dotRings = 3,
                dotScale = 0.98f,
                elasticity = 1.02f,
                accentMix = 0.96f,
                driftSpeed = 1.00f,
            )
            VoiceProfile.KIAN -> OrbSignature(
                lobeCount = 5,
                baseFreq = 1.18f,
                secondaryHarmonic = 0.20f,
                dotRings = 3,
                dotScale = 0.96f,
                elasticity = 1.12f,
                accentMix = 0.74f,
                driftSpeed = 1.12f,
            )
            VoiceProfile.NOOR -> OrbSignature(
                lobeCount = 3,
                baseFreq = 0.58f,
                secondaryHarmonic = 0.09f,
                dotRings = 3,
                dotScale = 0.94f,
                elasticity = 0.64f,
                accentMix = 0.52f,
                driftSpeed = 0.54f,
            )
            VoiceProfile.SAGE -> OrbSignature(
                lobeCount = 4,
                baseFreq = 0.86f,
                secondaryHarmonic = 0.11f,
                dotRings = 3,
                dotScale = 1.00f,
                elasticity = 0.78f,
                accentMix = 0.12f,
                driftSpeed = 0.76f,
            )
        }
    }
}

/**
 * Calm, tactile, flat liquid-ink voice orb matching Claude / Mimore's warm editorial palette.
 *
 * Uses three layered smooth closed cubic-Bézier silhouettes (zero noisy dot rings,
 * zero glossy 3D shading, zero neon sci-fi glow) that softly morph with live voice amplitude.
 */
@Composable
fun MimoreVoiceOrb(
    voiceProfile: VoiceProfile,
    orbState: VoiceOrbState,
    amplitudeNorm: Float = 0f,
    size: Dp = 132.dp,
    compactPreview: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val sig = remember(voiceProfile) { OrbSignature.forVoice(voiceProfile) }

    val targetAmp = when (orbState) {
        VoiceOrbState.IDLE -> 0.05f
        VoiceOrbState.LISTENING -> amplitudeNorm.coerceIn(0f, 1f)
        VoiceOrbState.THINKING -> 0.22f
        VoiceOrbState.SPEAKING -> amplitudeNorm.coerceIn(0.10f, 1f)
    }

    val smoothAmp by animateFloatAsState(
        targetValue = targetAmp,
        animationSpec = spring(
            dampingRatio = 0.76f,
            stiffness = if (orbState == VoiceOrbState.IDLE) 110f else 260f,
        ),
        label = "orb_smooth_amp",
    )

    val phaseDurationMs = (7400f / sig.driftSpeed).toInt().coerceIn(4200, 12000)
    val transition = rememberInfiniteTransition(label = "mimore_liquid_orb")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = phaseDurationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orb_phase",
    )
    val breath by transition.animateFloat(
        initialValue = -1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (orbState == VoiceOrbState.THINKING) 1500 else 3000),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "orb_breath",
    )

    val baseInk: Color = if (p.isDark) Color(0xFFEDE8DF) else Color(0xFF23211E)
    val warmAccent: Color = p.accent
    val coreColor = lerp(baseInk, warmAccent, sig.accentMix)
    val haloColor = lerp(warmAccent, baseInk, 1f - (sig.accentMix * 0.7f))

    val reusedPath = remember { Path() }

    Canvas(modifier = modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val maxR = minOf(cx, cy) * 0.88f

        val speedMult = when (orbState) {
            VoiceOrbState.IDLE -> 1.0f
            VoiceOrbState.LISTENING -> 1.45f
            VoiceOrbState.THINKING -> 2.0f
            VoiceOrbState.SPEAKING -> 1.75f
        }
        val activePhase = phase * speedMult
        val morphBase = when (orbState) {
            VoiceOrbState.IDLE -> 0.032f
            VoiceOrbState.LISTENING -> 0.042f + smoothAmp * 0.115f * sig.elasticity
            VoiceOrbState.THINKING -> 0.068f
            VoiceOrbState.SPEAKING -> 0.055f + smoothAmp * 0.125f * sig.elasticity
        }
        val scaleBase = when (orbState) {
            VoiceOrbState.IDLE -> 0.74f + breath * 0.025f
            VoiceOrbState.LISTENING -> 0.72f + smoothAmp * 0.16f * sig.elasticity
            VoiceOrbState.THINKING -> 0.73f + breath * 0.04f
            VoiceOrbState.SPEAKING -> 0.74f + smoothAmp * 0.15f * sig.elasticity
        }.coerceIn(0.62f, 0.90f)

        val pointCount = if (compactPreview) 14 else 24

        // Layer 1: Soft flat outer aura wash (gentle fluid breathing silhouette)
        buildOrganicBlobPath(
            path = reusedPath,
            cx = cx,
            cy = cy,
            baseRadius = maxR * (scaleBase + 0.11f),
            morphAmp = morphBase * 1.15f,
            lobes = sig.lobeCount,
            secondaryHarmonic = sig.secondaryHarmonic,
            phase = -activePhase * 0.85f + 1.1f,
            pointCount = pointCount,
        )
        drawPath(
            path = reusedPath,
            color = haloColor.copy(alpha = if (orbState == VoiceOrbState.IDLE) 0.13f else 0.18f + smoothAmp * 0.10f),
        )

        // Layer 2: Mid counter-rotating organic layer for tactile fluid depth (flat translucent)
        buildOrganicBlobPath(
            path = reusedPath,
            cx = cx,
            cy = cy,
            baseRadius = maxR * (scaleBase + 0.04f),
            morphAmp = morphBase * 1.02f,
            lobes = (sig.lobeCount + 1).coerceAtMost(6),
            secondaryHarmonic = sig.secondaryHarmonic * 0.85f,
            phase = activePhase * 1.08f + 2.2f,
            pointCount = pointCount,
        )
        drawPath(
            path = reusedPath,
            color = coreColor.copy(alpha = if (orbState == VoiceOrbState.IDLE) 0.28f else 0.34f + smoothAmp * 0.12f),
        )

        // Layer 3: Crisp solid flat liquid core silhouette
        buildOrganicBlobPath(
            path = reusedPath,
            cx = cx,
            cy = cy,
            baseRadius = maxR * scaleBase * 0.90f * sig.dotScale.coerceIn(0.90f, 1.06f),
            morphAmp = morphBase * 0.92f,
            lobes = sig.lobeCount,
            secondaryHarmonic = sig.secondaryHarmonic,
            phase = activePhase,
            pointCount = pointCount,
        )
        drawPath(
            path = reusedPath,
            color = coreColor.copy(alpha = if (p.isDark) 0.94f else 0.92f),
        )

        // Layer 4: Subtle warm inner highlight crescent (flat paper-cut offset, NOT glossy 3D)
        val innerR = maxR * scaleBase * (if (orbState == VoiceOrbState.THINKING) 0.28f else 0.22f + smoothAmp * 0.08f)
        val innerOffsetX = cos(activePhase) * maxR * 0.045f
        val innerOffsetY = sin(activePhase * 0.9f) * maxR * 0.045f
        drawCircle(
            color = p.surface.copy(alpha = if (orbState == VoiceOrbState.IDLE) 0.18f else 0.24f),
            radius = innerR,
            center = Offset(cx + innerOffsetX, cy + innerOffsetY),
        )
    }
}

/**
 * Generates a closed silky-smooth quadratic spline loop over polar wave samples.
 */
private fun buildOrganicBlobPath(
    path: Path,
    cx: Float,
    cy: Float,
    baseRadius: Float,
    morphAmp: Float,
    lobes: Int,
    secondaryHarmonic: Float,
    phase: Float,
    pointCount: Int,
) {
    val xs = FloatArray(pointCount)
    val ys = FloatArray(pointCount)
    val step = (2.0 * PI) / pointCount.toDouble()
    for (i in 0 until pointCount) {
        val angle = (i * step).toFloat()
        val wave1 = sin(angle * lobes + phase)
        val wave2 = cos(angle * (lobes - 1).coerceAtLeast(1) - phase * 1.3f) * secondaryHarmonic
        val r = baseRadius * (1f + (wave1 + wave2) * morphAmp)
        xs[i] = cx + cos(angle) * r
        ys[i] = cy + sin(angle) * r
    }

    path.reset()
    val startMidX = (xs[pointCount - 1] + xs[0]) * 0.5f
    val startMidY = (ys[pointCount - 1] + ys[0]) * 0.5f
    path.moveTo(startMidX, startMidY)
    for (i in 0 until pointCount) {
        val next = (i + 1) % pointCount
        val midX = (xs[i] + xs[next]) * 0.5f
        val midY = (ys[i] + ys[next]) * 0.5f
        path.quadraticTo(xs[i], ys[i], midX, midY)
    }
    path.close()
}
