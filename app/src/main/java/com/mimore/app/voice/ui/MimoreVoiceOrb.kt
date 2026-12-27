package com.mimore.app.voice.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mimore.app.data.prefs.VoiceProfile
import com.mimore.app.ui.theme.MimoreTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class VoiceOrbState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
}

/**
 * Deterministic visual & kinetic signature mapped to each selectable voice profile.
 * Keeps Mimore's flat editorial ink-on-paper halftone language while making every voice
 * visibly distinct when previewed, listening, or speaking.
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
                baseFreq = 0.82f,
                secondaryHarmonic = 0.22f,
                dotRings = 7,
                dotScale = 1.00f,
                elasticity = 0.85f,
                accentMix = 0.16f,
                driftSpeed = 0.78f,
            )
            VoiceProfile.ROHAN -> OrbSignature(
                lobeCount = 2,
                baseFreq = 0.68f,
                secondaryHarmonic = 0.18f,
                dotRings = 6,
                dotScale = 1.16f,
                elasticity = 0.72f,
                accentMix = 0.08f,
                driftSpeed = 0.64f,
            )
            VoiceProfile.MEERA -> OrbSignature(
                lobeCount = 4,
                baseFreq = 1.08f,
                secondaryHarmonic = 0.26f,
                dotRings = 7,
                dotScale = 0.92f,
                elasticity = 1.05f,
                accentMix = 0.22f,
                driftSpeed = 1.02f,
            )
            VoiceProfile.KIAN -> OrbSignature(
                lobeCount = 5,
                baseFreq = 1.24f,
                secondaryHarmonic = 0.30f,
                dotRings = 6,
                dotScale = 0.88f,
                elasticity = 1.18f,
                accentMix = 0.26f,
                driftSpeed = 1.16f,
            )
            VoiceProfile.NOOR -> OrbSignature(
                lobeCount = 3,
                baseFreq = 0.60f,
                secondaryHarmonic = 0.14f,
                dotRings = 8,
                dotScale = 0.84f,
                elasticity = 0.68f,
                accentMix = 0.12f,
                driftSpeed = 0.56f,
            )
            VoiceProfile.SAGE -> OrbSignature(
                lobeCount = 4,
                baseFreq = 0.88f,
                secondaryHarmonic = 0.16f,
                dotRings = 7,
                dotScale = 0.96f,
                elasticity = 0.80f,
                accentMix = 0.05f,
                driftSpeed = 0.80f,
            )
        }
    }
}

/**
 * Flat, fluid, Claude-inspired 2D halftone dot-matrix voice orb.
 *
 * - Zero glossy 3D shading, zero neon glow, zero harsh drop shadows.
 * - Warm ink halftone dots on paper (Light) or warm stone dots on ink (Dark).
 * - Reacts smoothly to live microphone RMS, thinking cadence, or TTS output amplitude.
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

    val clampedTargetAmp = when (orbState) {
        VoiceOrbState.IDLE -> 0.06f
        VoiceOrbState.LISTENING -> amplitudeNorm.coerceIn(0f, 1f)
        VoiceOrbState.THINKING -> 0.24f
        VoiceOrbState.SPEAKING -> amplitudeNorm.coerceIn(0.08f, 1f)
    }

    val smoothAmp by animateFloatAsState(
        targetValue = clampedTargetAmp,
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = if (orbState == VoiceOrbState.IDLE) 120f else 290f,
        ),
        label = "orb_amp",
    )

    val phaseDurationMs = (6200f / sig.driftSpeed).toInt().coerceIn(3600, 11000)
    val transition = rememberInfiniteTransition(label = "mimore_voice_orb")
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
            animation = tween(durationMillis = if (orbState == VoiceOrbState.THINKING) 1400 else 2800),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "orb_breath",
    )

    val ringCount = if (compactPreview) minOf(4, sig.dotRings) else sig.dotRings
    val inkColor: Color = p.primaryText
    val accentColor: Color = p.accent

    Canvas(modifier = modifier.size(size)) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val maxRadius = minOf(cx, cy) * 0.90f
        val minSpacing = maxRadius / (ringCount + 0.6f)

        val stateSpeedMult = when (orbState) {
            VoiceOrbState.IDLE -> 1.0f
            VoiceOrbState.LISTENING -> 1.6f
            VoiceOrbState.THINKING -> 2.1f
            VoiceOrbState.SPEAKING -> 1.9f
        }
        val activePhase = phase * stateSpeedMult
        val expand = when (orbState) {
            VoiceOrbState.IDLE -> 0.80f + breath * 0.03f
            VoiceOrbState.LISTENING -> 0.78f + smoothAmp * 0.22f * sig.elasticity
            VoiceOrbState.THINKING -> 0.79f + breath * 0.05f
            VoiceOrbState.SPEAKING -> 0.80f + smoothAmp * 0.20f * sig.elasticity
        }.coerceIn(0.68f, 0.99f)

        // Subtle center dot anchor
        val centerDotR = (minSpacing * 0.26f * sig.dotScale * (1f + smoothAmp * 0.22f))
        drawCircle(
            color = lerp(inkColor, accentColor, if (orbState == VoiceOrbState.IDLE) sig.accentMix * 0.5f else sig.accentMix)
                .copy(alpha = 0.88f),
            radius = centerDotR,
            center = Offset(cx, cy),
        )

        // Concentric organic halftone dot-matrix wave rings
        for (ring in 1..ringCount) {
            val ringFraction = ring.toFloat() / ringCount.toFloat()
            val baseDots = if (compactPreview) {
                (ring * 5 + sig.lobeCount).coerceAtLeast(6)
            } else {
                (ring * 6 + sig.lobeCount * 2).coerceAtLeast(8)
            }
            val radialBase = ringFraction * maxRadius * expand
            val ringWaveOffset = if (orbState == VoiceOrbState.THINKING) {
                sin(activePhase * 2f - ringFraction * 5f) * (minSpacing * 0.16f)
            } else {
                0f
            }

            for (i in 0 until baseDots) {
                val angle = (2.0 * PI * i.toDouble() / baseDots.toDouble()).toFloat() +
                    (if (ring % 2 == 0) 0.18f else 0f) +
                    (if (orbState == VoiceOrbState.THINKING) phase * (0.28f * (1f - ringFraction * 0.5f)) else phase * 0.08f)

                val lobeWave = sin(angle * sig.lobeCount + activePhase)
                val secondHarmonic = sin(angle * (sig.lobeCount + 2) - activePhase * 1.4f * sig.baseFreq) * sig.secondaryHarmonic

                val ampFactor = when (orbState) {
                    VoiceOrbState.IDLE -> 0.045f
                    VoiceOrbState.LISTENING -> 0.05f + smoothAmp * 0.20f * sig.elasticity
                    VoiceOrbState.THINKING -> 0.08f
                    VoiceOrbState.SPEAKING -> 0.07f + smoothAmp * 0.22f * sig.elasticity
                }

                val contourScale = 1f + (lobeWave + secondHarmonic) * ampFactor * (0.40f + 0.60f * ringFraction)
                val r = (radialBase * contourScale + ringWaveOffset).coerceAtMost(maxRadius * 1.02f)

                val x = cx + cos(angle) * r
                val y = cy + sin(angle) * r

                // Halftone sizing: larger dots in the liquid body & cresting wave lobes, softer toward outer edge
                val edgeFalloff = (1f - ringFraction * 0.42f).coerceIn(0.32f, 1f)
                val crestBoost = ((lobeWave + 1f) * 0.5f) * (0.25f + smoothAmp * 0.55f)
                val dotRadius = (minSpacing * 0.23f * sig.dotScale * edgeFalloff * (0.76f + crestBoost * 0.48f))
                    .coerceAtLeast(1.1f)

                val dotTintAmount = (sig.accentMix * (0.35f + ringFraction * 0.9f) *
                    (if (orbState == VoiceOrbState.IDLE) 0.45f else 0.75f + smoothAmp * 0.45f))
                    .coerceIn(0f, 0.55f)
                val dotColor = lerp(inkColor, accentColor, dotTintAmount)
                val alpha = (0.86f * sqrt(edgeFalloff) * (0.78f + crestBoost * 0.22f))
                    .coerceIn(0.24f, 0.95f)

                drawCircle(
                    color = dotColor.copy(alpha = alpha),
                    radius = dotRadius,
                    center = Offset(x, y),
                )
            }
        }
    }
}
