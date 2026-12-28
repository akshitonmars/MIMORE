package com.mimore.app.overlay

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.SummaryCard
import com.mimore.app.data.prefs.VoiceProfile
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.ThemeMode
import com.mimore.app.voice.ui.MimoreVoiceOrb
import com.mimore.app.voice.ui.VoiceOrbState
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Single continuous bottom-anchored morphing Overlay HUD for Mimore.
 * Strictly synced to Mimore's persisted in-app ThemeMode (Light/Dark/System).
 */
@Composable
fun FloatingHudOverlay(
    data: HudLiveOverlayData,
    runtimeState: AgentRuntimeState,
    themeMode: ThemeMode,
    voiceProfile: VoiceProfile,
    onKillSwitch: () -> Unit,
    onExpandSteer: () -> Unit,
    onCollapseToPill: () -> Unit,
    onToggleKeyboardMode: () -> Unit,
    onSubmitPrompt: (String) -> Unit,
    onConfirm: () -> Unit,
    onCancelConfirm: () -> Unit,
    onOpenCardTarget: (SummaryCard) -> Unit,
    onOpenInDesk: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    MimoreTheme(themeMode = themeMode) {
        Box(
            modifier = Modifier
                .animateContentSize(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            AnimatedContent(
                targetState = data.hudState,
                transitionSpec = {
                    val morphSpring = spring<Float>(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    )
                    (fadeIn(tween(180)) + scaleIn(morphSpring, initialScale = 0.94f) +
                        slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it / 6 }) togetherWith
                        (fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.95f))
                },
                label = "mimore_hud_morph",
            ) { hudState ->
                when (hudState) {
                    MimoreHudState.HIDDEN -> Spacer(modifier = Modifier.size(0.dp))

                    MimoreHudState.HUD_WAKE -> HudWakeSheet(
                        data = data,
                        voiceProfile = voiceProfile,
                        onToggleKeyboardMode = onToggleKeyboardMode,
                        onSubmit = onSubmitPrompt,
                        onDismiss = onDismiss,
                    )

                    MimoreHudState.HUD_ACTIVE_PILL -> HudActivePill(
                        data = data,
                        voiceProfile = voiceProfile,
                        onTapExpand = onExpandSteer,
                        onSwipeDownCancel = onKillSwitch,
                        onStopClick = onKillSwitch,
                    )

                    MimoreHudState.HUD_STEER_SHEET -> HudSteerSheet(
                        data = data,
                        voiceProfile = voiceProfile,
                        onCollapse = onCollapseToPill,
                        onStop = onKillSwitch,
                        onToggleKeyboardMode = onToggleKeyboardMode,
                        onSubmit = onSubmitPrompt,
                    )

                    MimoreHudState.HUD_RESULT -> HudResultCard(
                        data = data,
                        runtimeState = runtimeState,
                        onOpenCardTarget = onOpenCardTarget,
                        onOpenInDesk = onOpenInDesk,
                        onDismiss = onDismiss,
                    )

                    MimoreHudState.HUD_CONFIRM -> HudConfirmCard(
                        data = data,
                        onConfirm = onConfirm,
                        onCancel = onCancelConfirm,
                    )
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* State A: Wake State — Docked Ink Sheet                                     */
/* -------------------------------------------------------------------------- */

@Composable
private fun HudWakeSheet(
    data: HudLiveOverlayData,
    voiceProfile: VoiceProfile,
    onToggleKeyboardMode: () -> Unit,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dismissThresholdPx = with(density) { 64.dp.toPx() }
    val dragOffset = remember { Animatable(0f) }

    var draft by remember(data.hudState) { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(data.isKeyboardInputMode) {
        if (data.isKeyboardInputMode) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val chips = remember(data.foregroundPackage) {
        quickChipsForPackage(data.foregroundPackage)
    }

    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .offset { IntOffset(0, dragOffset.value.roundToInt().coerceAtLeast(0)) }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (dragOffset.value >= dismissThresholdPx) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onDismiss()
                        } else {
                            scope.launch { dragOffset.animateTo(0f, spring(dampingRatio = 0.85f)) }
                        }
                    },
                    onDragCancel = {
                        scope.launch { dragOffset.animateTo(0f, spring(dampingRatio = 0.85f)) }
                    },
                    onVerticalDrag = { change, dragAmount ->
                        if (dragAmount > 0f || dragOffset.value > 0f) {
                            change.consume()
                            val next = (dragOffset.value + dragAmount).coerceAtLeast(0f)
                            scope.launch { dragOffset.snapTo(next) }
                        }
                    },
                )
            },
        color = p.surface,
        shape = sheetShape,
        border = BorderStroke(1.dp, p.border),
        shadowElevation = 10.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Subtle drag handle
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(p.mutedText.copy(alpha = 0.35f)),
            )

            // Signature Fluid Voice Orb Header with soft warm-orange ambient haze
            Box(
                modifier = Modifier.size(84.dp),
                contentAlignment = Alignment.Center,
            ) {
                val amp = data.micAmplitude.coerceIn(0f, 1f)
                Canvas(modifier = Modifier.size(84.dp)) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                p.accent.copy(alpha = 0.14f + amp * 0.14f),
                                Color.Transparent,
                            ),
                        ),
                    )
                }
                MimoreVoiceOrb(
                    voiceProfile = voiceProfile,
                    orbState = if (data.isKeyboardInputMode) VoiceOrbState.IDLE else VoiceOrbState.LISTENING,
                    amplitudeNorm = amp,
                    size = 64.dp,
                    compactPreview = false,
                )
            }

            // Live Transcript / Input composer row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(p.elevatedSurface)
                    .border(1.dp, p.border, RoundedCornerShape(22.dp))
                    .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 34.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (data.isKeyboardInputMode) {
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.primaryText),
                            cursorBrush = SolidColor(p.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (draft.isNotBlank()) {
                                        val sent = draft
                                        draft = ""
                                        onSubmit(sent)
                                    }
                                },
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester),
                            decorationBox = { inner ->
                                if (draft.isEmpty()) {
                                    Text(
                                        text = "Tell Mimore what to do…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = p.mutedText,
                                    )
                                }
                                inner()
                            },
                        )
                    } else {
                        Text(
                            text = data.transcript.ifBlank { "Listening… or tap keyboard" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (data.transcript.isBlank()) p.mutedText else p.primaryText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Circular Keyboard / Mic toggle
                HudCircleIconButton(
                    background = p.surface,
                    borderColor = p.border,
                    onClick = onToggleKeyboardMode,
                ) {
                    if (data.isKeyboardInputMode) {
                        MicGlyph(color = p.primaryText, size = 16.dp)
                    } else {
                        KeyboardGlyph(color = p.primaryText, size = 16.dp)
                    }
                }

                // Circular warm-orange Submit (↑) button
                val canSubmit = if (data.isKeyboardInputMode) draft.isNotBlank() else data.transcript.isNotBlank()
                HudCircleIconButton(
                    background = if (canSubmit) p.accent else p.accent.copy(alpha = 0.42f),
                    borderColor = Color.Transparent,
                    onClick = {
                        val prompt = if (data.isKeyboardInputMode) {
                            draft.also { draft = "" }
                        } else {
                            data.transcript
                        }
                        if (prompt.isNotBlank()) onSubmit(prompt)
                    },
                ) {
                    UpArrowGlyph(color = p.onAccent, size = 16.dp)
                }
            }

            // Screen-aware monochrome quick chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                chips.forEach { chip ->
                    Surface(
                        color = p.elevatedSurface,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.clickable { onSubmit(chip.prompt) },
                    ) {
                        Text(
                            text = chip.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = p.secondaryText,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
        }
    }
}

/* -------------------------------------------------------------------------- */
/* State B: Active Task State — Morphing Floating Bottom Pill                 */
/* -------------------------------------------------------------------------- */

@Composable
private fun HudActivePill(
    data: HudLiveOverlayData,
    voiceProfile: VoiceProfile,
    onTapExpand: () -> Unit,
    onSwipeDownCancel: () -> Unit,
    onStopClick: () -> Unit,
) {
    val p = MimoreTheme.palette
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val dismissThresholdPx = with(density) { 44.dp.toPx() }
    val dragOffset = remember { Animatable(0f) }
    var lastVelocityY by remember { mutableFloatStateOf(0f) }

    val showHeartbeat = data.orbMode == HudOrbMode.THINKING || data.orbMode == HudOrbMode.ACTING
    val infinite = rememberInfiniteTransition(label = "hud_pill_fx")
    val heartbeatFraction by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "perimeter_trace",
    )
    val rippleProgress by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "acting_ripple",
    )

    val capsulePath = remember { Path() }
    val segmentPath = remember { Path() }
    val trailPath = remember { Path() }
    val pathMeasure = remember { PathMeasure() }
    val strokePx = with(density) { 1.5.dp.toPx() }

    Surface(
        modifier = Modifier
            .widthIn(min = 248.dp, max = 336.dp)
            .height(54.dp)
            .offset {
                val y = dragOffset.value.roundToInt().coerceIn(-12, 160)
                IntOffset(0, y)
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { lastVelocityY = 0f },
                    onDragEnd = {
                        if (dragOffset.value >= dismissThresholdPx || lastVelocityY > 18f) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onSwipeDownCancel()
                        } else {
                            scope.launch { dragOffset.animateTo(0f, spring(dampingRatio = 0.78f)) }
                        }
                    },
                    onDragCancel = {
                        scope.launch { dragOffset.animateTo(0f, spring(dampingRatio = 0.78f)) }
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        lastVelocityY = dragAmount
                        val next = if (dragAmount < 0f && dragOffset.value <= 0f) {
                            (dragOffset.value + dragAmount * 0.2f).coerceAtLeast(-10f)
                        } else {
                            (dragOffset.value + dragAmount).coerceAtLeast(-10f)
                        }
                        scope.launch { dragOffset.snapTo(next) }
                    },
                )
            }
            .clickable(onClick = onTapExpand)
            .drawWithContent {
                drawContent()
                if (showHeartbeat && size.width > 0f && size.height > 0f) {
                    val inset = strokePx * 0.5f
                    val r = (size.height / 2f) - inset
                    capsulePath.reset()
                    capsulePath.addRoundRect(
                        RoundRect(
                            left = inset,
                            top = inset,
                            right = size.width - inset,
                            bottom = size.height - inset,
                            cornerRadius = CornerRadius(r, r),
                        ),
                    )
                    pathMeasure.setPath(capsulePath, false)
                    val totalLen = pathMeasure.length
                    if (totalLen > 0f) {
                        val trailLen = totalLen * 0.22f
                        val headLen = totalLen * 0.08f
                        val headPos = heartbeatFraction * totalLen

                        // Soft trailing arc
                        drawWrappedSegment(
                            pathMeasure = pathMeasure,
                            outPath = trailPath,
                            totalLength = totalLen,
                            start = headPos - trailLen,
                            end = headPos,
                        )
                        drawPath(
                            path = trailPath,
                            color = p.accent.copy(alpha = 0.34f),
                            style = Stroke(width = strokePx, cap = StrokeCap.Round),
                        )

                        // Crisp leading warm-orange trace head
                        drawWrappedSegment(
                            pathMeasure = pathMeasure,
                            outPath = segmentPath,
                            totalLength = totalLen,
                            start = headPos - headLen,
                            end = headPos,
                        )
                        drawPath(
                            path = segmentPath,
                            color = p.accent,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round),
                        )
                    }
                }
            },
        color = p.dockSurface,
        shape = CircleShape,
        border = BorderStroke(1.dp, p.dockBorder),
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier
                .padding(start = 11.dp, end = 9.dp)
                .height(54.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Left — State-reactive miniature orb (28dp)
            Box(
                modifier = Modifier.size(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (data.orbMode == HudOrbMode.ACTING) {
                    Canvas(modifier = Modifier.size(32.dp)) {
                        val maxR = size.minDimension * 0.5f
                        drawCircle(
                            color = p.accent.copy(alpha = (1f - rippleProgress) * 0.55f),
                            radius = maxR * (0.55f + rippleProgress * 0.45f),
                            style = Stroke(width = 1.2.dp.toPx()),
                        )
                    }
                }
                val mappedOrbState = when (data.orbMode) {
                    HudOrbMode.THINKING -> VoiceOrbState.THINKING
                    HudOrbMode.ACTING -> VoiceOrbState.SPEAKING
                    HudOrbMode.LISTENING -> VoiceOrbState.LISTENING
                    HudOrbMode.WAITING,
                    HudOrbMode.IDLE -> VoiceOrbState.IDLE
                }
                MimoreVoiceOrb(
                    voiceProfile = voiceProfile,
                    orbState = mappedOrbState,
                    amplitudeNorm = if (data.orbMode == HudOrbMode.ACTING) 0.45f else 0.14f,
                    size = 28.dp,
                    compactPreview = true,
                )
            }

            // Center — Vertical Rolling Action Ticker (split-flap / odometer slide)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 4.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                AnimatedContent(
                    targetState = data.tickerText.ifBlank { "Working…" },
                    transitionSpec = {
                        (slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it } +
                            fadeIn(tween(180))) togetherWith
                            (slideOutVertically(tween(220, easing = FastOutSlowInEasing)) { -it } +
                                fadeOut(tween(150)))
                    },
                    label = "hud_action_ticker",
                ) { text ->
                    Text(
                        text = text,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum",
                        ),
                        color = p.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Right — Minimal circular Stop icon button
            HudCircleIconButton(
                size = 36.dp,
                background = p.elevatedSurface,
                borderColor = p.border,
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onStopClick()
                },
            ) {
                StopSquareGlyph(color = p.danger, size = 10.dp)
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* State B2: Compact Mid-Flight Steering & Detail Sheet                       */
/* -------------------------------------------------------------------------- */

@Composable
private fun HudSteerSheet(
    data: HudLiveOverlayData,
    voiceProfile: VoiceProfile,
    onCollapse: () -> Unit,
    onStop: () -> Unit,
    onToggleKeyboardMode: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val p = MimoreTheme.palette
    var draft by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(data.isKeyboardInputMode) {
        if (data.isKeyboardInputMode) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = p.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        border = BorderStroke(1.dp, p.border),
        shadowElevation = 10.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MimoreVoiceOrb(
                    voiceProfile = voiceProfile,
                    orbState = VoiceOrbState.THINKING,
                    amplitudeNorm = 0.25f,
                    size = 28.dp,
                    compactPreview = true,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = data.tickerText.ifBlank { "Working…" },
                        style = MaterialTheme.typography.titleSmall,
                        color = p.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Tap below to steer or stop",
                        style = MaterialTheme.typography.labelSmall,
                        color = p.mutedText,
                    )
                }
                HudCircleIconButton(
                    size = 34.dp,
                    background = p.elevatedSurface,
                    borderColor = p.border,
                    onClick = onCollapse,
                ) {
                    ChevronDownGlyph(color = p.primaryText, size = 14.dp)
                }
                HudCircleIconButton(
                    size = 34.dp,
                    background = p.elevatedSurface,
                    borderColor = p.border,
                    onClick = onStop,
                ) {
                    StopSquareGlyph(color = p.danger, size = 10.dp)
                }
            }

            if (data.stepHistory.isNotEmpty()) {
                HorizontalDivider(thickness = 0.7.dp, color = p.hairline)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    data.stepHistory.takeLast(4).forEachIndexed { idx, step ->
                        val isLatest = idx == data.stepHistory.takeLast(4).lastIndex
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (isLatest) p.accent else p.mutedText.copy(alpha = 0.45f)),
                            )
                            Text(
                                text = step,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isLatest) p.primaryText else p.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(p.elevatedSurface)
                    .border(1.dp, p.border, RoundedCornerShape(22.dp))
                    .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (data.isKeyboardInputMode) {
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = p.primaryText),
                            cursorBrush = SolidColor(p.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (draft.isNotBlank()) {
                                        val sent = draft
                                        draft = ""
                                        onSubmit(sent)
                                    }
                                },
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester),
                            decorationBox = { inner ->
                                if (draft.isEmpty()) {
                                    Text(
                                        text = "Redirect with a new instruction…",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = p.mutedText,
                                    )
                                }
                                inner()
                            },
                        )
                    } else {
                        Text(
                            text = "Tap keyboard to redirect Mimore",
                            style = MaterialTheme.typography.bodyMedium,
                            color = p.mutedText,
                            modifier = Modifier.clickable(onClick = onToggleKeyboardMode),
                        )
                    }
                }
                HudCircleIconButton(
                    size = 34.dp,
                    background = p.surface,
                    borderColor = p.border,
                    onClick = onToggleKeyboardMode,
                ) {
                    if (data.isKeyboardInputMode) {
                        MicGlyph(color = p.primaryText, size = 15.dp)
                    } else {
                        KeyboardGlyph(color = p.primaryText, size = 15.dp)
                    }
                }
                HudCircleIconButton(
                    size = 34.dp,
                    background = if (draft.isNotBlank()) p.accent else p.accent.copy(alpha = 0.42f),
                    borderColor = Color.Transparent,
                    onClick = {
                        if (draft.isNotBlank()) {
                            val sent = draft
                            draft = ""
                            onSubmit(sent)
                        }
                    },
                ) {
                    UpArrowGlyph(color = p.onAccent, size = 15.dp)
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* State C1: Completion Result Card                                           */
/* -------------------------------------------------------------------------- */

@Composable
private fun HudResultCard(
    data: HudLiveOverlayData,
    runtimeState: AgentRuntimeState,
    onOpenCardTarget: (SummaryCard) -> Unit,
    onOpenInDesk: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = MimoreTheme.palette
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dismissThresholdPx = with(density) { 48.dp.toPx() }
    val dragOffset = remember { Animatable(0f) }

    val statusDotColor = when (runtimeState) {
        is AgentRuntimeState.Failed -> p.danger
        is AgentRuntimeState.PausedBlocked -> p.warning
        else -> p.success
    }
    val topCard = (runtimeState as? AgentRuntimeState.Completed)?.summaryCards?.firstOrNull()

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .offset { IntOffset(0, dragOffset.value.roundToInt().coerceAtLeast(0)) }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (dragOffset.value >= dismissThresholdPx) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onDismiss()
                        } else {
                            scope.launch { dragOffset.animateTo(0f, spring(dampingRatio = 0.85f)) }
                        }
                    },
                    onDragCancel = {
                        scope.launch { dragOffset.animateTo(0f, spring(dampingRatio = 0.85f)) }
                    },
                    onVerticalDrag = { change, dragAmount ->
                        if (dragAmount > 0f || dragOffset.value > 0f) {
                            change.consume()
                            scope.launch { dragOffset.snapTo((dragOffset.value + dragAmount).coerceAtLeast(0f)) }
                        }
                    },
                )
            },
        color = p.surface,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, p.border),
        shadowElevation = 8.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusDotColor),
                )
                Text(
                    text = data.resultTitle.ifBlank { "Done" },
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = p.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                HudCircleIconButton(
                    size = 28.dp,
                    background = p.elevatedSurface,
                    borderColor = p.border,
                    onClick = onDismiss,
                ) {
                    CloseGlyph(color = p.secondaryText, size = 11.dp)
                }
            }

            Text(
                text = data.resultBody,
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                color = p.secondaryText,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (data.resultUrl != null) {
                    Surface(
                        color = p.elevatedSurface,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.clickable { onOpenInDesk(data.resultUrl) },
                    ) {
                        Text(
                            text = "Open in Desk ↗",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = p.primaryText,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                } else if (topCard != null) {
                    Surface(
                        color = p.elevatedSurface,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.clickable { onOpenCardTarget(topCard) },
                    ) {
                        Text(
                            text = topCard.actionLabel.ifBlank { "Open" },
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = p.primaryText,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }

                Surface(
                    color = p.accent,
                    shape = CircleShape,
                    modifier = Modifier.clickable(onClick = onDismiss),
                ) {
                    Text(
                        text = "Done",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = p.onAccent,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* State C2: Safety Brake / Confirmation Card                                 */
/* -------------------------------------------------------------------------- */

@Composable
private fun HudConfirmCard(
    data: HudLiveOverlayData,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val p = MimoreTheme.palette
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = p.surface,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, p.border),
        shadowElevation = 8.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(p.accent),
                )
                Text(
                    text = "Confirm action",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = p.accent,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = data.confirmPrompt.ifBlank { "Ready to continue — confirm?" },
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = p.primaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (data.confirmDetail.isNotBlank()) {
                    Text(
                        text = data.confirmDetail,
                        style = MaterialTheme.typography.bodySmall,
                        color = p.secondaryText,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    color = Color.Transparent,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onCancel),
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Cancel",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                            color = p.primaryText,
                        )
                    }
                }

                Surface(
                    color = p.accent,
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onConfirm),
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Confirm",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = p.onAccent,
                        )
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* Helpers & Minimalist Vector Glyphs                                         */
/* -------------------------------------------------------------------------- */

private fun drawWrappedSegment(
    pathMeasure: PathMeasure,
    outPath: Path,
    totalLength: Float,
    start: Float,
    end: Float,
) {
    outPath.reset()
    val normStart = ((start % totalLength) + totalLength) % totalLength
    val normEnd = ((end % totalLength) + totalLength) % totalLength
    if (normStart < normEnd) {
        pathMeasure.getSegment(normStart, normEnd, outPath, true)
    } else {
        pathMeasure.getSegment(normStart, totalLength, outPath, true)
        val wrap = Path()
        pathMeasure.getSegment(0f, normEnd, wrap, true)
        outPath.addPath(wrap)
    }
}

@Composable
private fun HudCircleIconButton(
    size: androidx.compose.ui.unit.Dp = 38.dp,
    background: Color,
    borderColor: Color,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        color = background,
        shape = CircleShape,
        border = if (borderColor.alpha > 0f) BorderStroke(1.dp, borderColor) else null,
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

@Composable
private fun StopSquareGlyph(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(modifier = Modifier.size(size)) {
        drawRoundRect(
            color = color,
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
        )
    }
}

@Composable
private fun UpArrowGlyph(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val shaft = Path().apply {
            moveTo(w * 0.5f, h * 0.85f)
            lineTo(w * 0.5f, h * 0.18f)
        }
        val head = Path().apply {
            moveTo(w * 0.22f, h * 0.44f)
            lineTo(w * 0.5f, h * 0.16f)
            lineTo(w * 0.78f, h * 0.44f)
        }
        drawPath(shaft, color, style = stroke)
        drawPath(head, color, style = stroke)
    }
}

@Composable
private fun CloseGlyph(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = 1.8.dp.toPx()
        drawLine(color, Offset(0f, 0f), Offset(w, h), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(color, Offset(w, 0f), Offset(0f, h), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

@Composable
private fun ChevronDownGlyph(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.18f, h * 0.34f)
            lineTo(w * 0.5f, h * 0.68f)
            lineTo(w * 0.82f, h * 0.34f)
        }
        drawPath(
            path,
            color,
            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun KeyboardGlyph(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = 1.4.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.06f, h * 0.22f),
            size = androidx.compose.ui.geometry.Size(w * 0.88f, h * 0.56f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = Stroke(width = sw),
        )
        val dotR = 0.9.dp.toPx()
        for (i in 0..3) {
            drawCircle(color, dotR, Offset(w * (0.24f + i * 0.17f), h * 0.42f))
        }
        drawLine(
            color = color,
            start = Offset(w * 0.28f, h * 0.62f),
            end = Offset(w * 0.72f, h * 0.62f),
            strokeWidth = sw,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun MicGlyph(color: Color, size: androidx.compose.ui.unit.Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = 1.5.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.34f, h * 0.10f),
            size = androidx.compose.ui.geometry.Size(w * 0.32f, h * 0.48f),
            cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
            style = Stroke(width = sw),
        )
        val arcPath = Path().apply {
            moveTo(w * 0.20f, h * 0.48f)
            cubicTo(w * 0.20f, h * 0.76f, w * 0.80f, h * 0.76f, w * 0.80f, h * 0.48f)
        }
        drawPath(arcPath, color, style = Stroke(width = sw, cap = StrokeCap.Round))
        drawLine(color, Offset(w * 0.5f, h * 0.70f), Offset(w * 0.5f, h * 0.90f), strokeWidth = sw, cap = StrokeCap.Round)
    }
}
