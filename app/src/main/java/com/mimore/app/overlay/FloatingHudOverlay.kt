package com.mimore.app.overlay

import android.graphics.Paint as AndroidPaint
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.SummaryCard
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.ThemeMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Immutable
private data class InstrumentPalette(
    val isDark: Boolean,
    val pillFill: Color,
    val deckFill: Color,
    val controlFill: Color,
    val borderBase: Color,
    val borderTopRim: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val onAccent: Color,
    val stopBg: Color,
    val stopFg: Color,
    val success: Color,
    val warning: Color,
    val shadowColor: Color,
    val badgeBg: Color,
)

private fun resolveInstrumentPalette(themeMode: ThemeMode, systemDark: Boolean): InstrumentPalette {
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.WARM_DARK -> true
        ThemeMode.WARM_LIGHT -> false
    }
    return if (useDark) {
        InstrumentPalette(
            isDark = true,
            pillFill = Color(0xFF141312),
            deckFill = Color(0xFF11100F),
            controlFill = Color(0xFF1D1B19),
            borderBase = Color(0xFF2A2724),
            borderTopRim = Color(0xFF3D3833),
            textPrimary = Color(0xFFF5F2EC),
            textSecondary = Color(0xFF9E9890),
            textMuted = Color(0xFF6B655E),
            accent = Color(0xFFFF6A1A),
            onAccent = Color(0xFF1A0E06),
            stopBg = Color(0xFF2A1917),
            stopFg = Color(0xFFE86A5E),
            success = Color(0xFF6AC496),
            warning = Color(0xFFE8B45B),
            shadowColor = Color(0x88000000),
            badgeBg = Color(0xFF221F1C),
        )
    } else {
        InstrumentPalette(
            isDark = false,
            pillFill = Color(0xFFFAF8F5),
            deckFill = Color(0xFFFFFFFF),
            controlFill = Color(0xFFF1EDE6),
            borderBase = Color(0xFFE4DFD7),
            borderTopRim = Color(0xFFFFFFFF),
            textPrimary = Color(0xFF161514),
            textSecondary = Color(0xFF6E6A64),
            textMuted = Color(0xFF9B968E),
            accent = Color(0xFFE85D12),
            onAccent = Color(0xFFFFFFFF),
            stopBg = Color(0xFFFCEAE8),
            stopFg = Color(0xFFC5392D),
            success = Color(0xFF1E6B47),
            warning = Color(0xFF9F6218),
            shadowColor = Color(0x38161514),
            badgeBg = Color(0xFFEDE8DF),
        )
    }
}

/**
 * Pure 120fps GPU-morphed Editorial Instrument Overlay HUD.
 * WindowManager resizes strictly ONCE per expand/collapse phase; every visual morph
 * runs inside graphicsLayer() on the GPU with custom ambient shadow (zero Modifier.shadow).
 */
@Composable
fun FloatingHudOverlay(
    data: HudLiveOverlayData,
    runtimeState: AgentRuntimeState,
    themeMode: ThemeMode,
    onKillSwitch: () -> Unit,
    onExpandSteer: () -> Unit,
    onCollapseToPill: () -> Unit,
    onCollapseWindowSettled: () -> Unit,
    onHiddenSettled: () -> Unit,
    onTogglePause: () -> Unit,
    onToggleKeyboardMode: () -> Unit,
    onRequestKeyboardFocus: () -> Unit,
    onSubmitSteering: (String) -> Unit,
    onSubmitPrompt: (String) -> Unit,
    onConfirm: () -> Unit,
    onCancelConfirm: () -> Unit,
    onOpenCardTarget: (SummaryCard) -> Unit,
    onOpenInDesk: (String?) -> Unit,
    onDismiss: () -> Unit,
    onSurfaceBoundsInWindow: (left: Int, top: Int, right: Int, bottom: Int) -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val ip = remember(themeMode, systemDark) { resolveInstrumentPalette(themeMode, systemDark) }

    MimoreTheme(themeMode = themeMode) {
        val transition = updateTransition(targetState = data.hudState, label = "mimore_hud_gpu_morph")

        // Notify WindowManager ONCE after GPU spring collapse settles.
        LaunchedEffect(transition.currentState, transition.targetState) {
            if (transition.currentState == MimoreHudState.HUD_ACTIVE_PILL &&
                transition.targetState == MimoreHudState.HUD_ACTIVE_PILL
            ) {
                onCollapseWindowSettled()
            } else if (transition.currentState == MimoreHudState.HIDDEN &&
                transition.targetState == MimoreHudState.HIDDEN
            ) {
                onHiddenSettled()
            }
        }

        val morphAlpha by transition.animateFloat(
            transitionSpec = {
                spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                )
            },
            label = "hud_alpha",
        ) { state -> if (state == MimoreHudState.HIDDEN) 0f else 1f }

        val morphScale by transition.animateFloat(
            transitionSpec = {
                spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                )
            },
            label = "hud_scale",
        ) { state -> if (state == MimoreHudState.HIDDEN) 0.92f else 1f }

        val morphTranslateY by transition.animateDp(
            transitionSpec = {
                spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                )
            },
            label = "hud_ty",
        ) { state -> if (state == MimoreHudState.HIDDEN) 24.dp else 0.dp }

        val density = LocalDensity.current
        val translateYPx = with(density) { morphTranslateY.toPx() }

        // Render via AnimatedContent tied to the exact same transition so GPU collapse runs
        // smoothly inside the expanded window before WindowManager shrinks in one shot.
        AnimatedContent(
            targetState = data.hudState,
            transitionSpec = {
                val expandSpec = spring<androidx.compose.ui.unit.IntOffset>(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                )
                (fadeIn(tween(190, easing = FastOutSlowInEasing)) +
                    slideInVertically(expandSpec) { it / 4 }) togetherWith
                    (fadeOut(tween(160, easing = FastOutSlowInEasing)) +
                        slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { it / 4 })
            },
            label = "hud_state_gpu_content",
        ) { renderedState ->
            when (renderedState) {
                MimoreHudState.HIDDEN -> {
                    Box(modifier = Modifier.size(1.dp))
                }

                MimoreHudState.HUD_ACTIVE_PILL -> {
                    // 18dp transparent bleed zone on all sides prevents ambient shadow clipping.
                    Box(
                        modifier = Modifier
                            .padding(FloatingHudManager.SHADOW_BLEED_DP.dp)
                            .graphicsLayer {
                                alpha = morphAlpha
                                scaleX = morphScale
                                scaleY = morphScale
                                translationY = translateYPx
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        LivingCapsulePill(
                            data = data,
                            ip = ip,
                            onTapExpand = onExpandSteer,
                            onSwipeDownStop = onKillSwitch,
                            onStopClick = onKillSwitch,
                            onSurfaceBoundsInWindow = onSurfaceBoundsInWindow,
                        )
                    }
                }

                MimoreHudState.HUD_STEER_SHEET,
                MimoreHudState.HUD_WAKE,
                MimoreHudState.HUD_RESULT,
                MimoreHudState.HUD_CONFIRM -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .imePadding()
                            .graphicsLayer {
                                alpha = morphAlpha
                                scaleX = 0.985f + 0.015f * morphScale
                                scaleY = morphScale
                                translationY = translateYPx
                            },
                    ) {
                        // Subtle dismissible tap zone right above the docked sheet (upper app stays interactive).
                        if (renderedState != MimoreHudState.HUD_CONFIRM) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(28.dp)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) {
                                        if (renderedState == MimoreHudState.HUD_STEER_SHEET) onCollapseToPill()
                                        else onDismiss()
                                    },
                            )
                        }

                        DockedDeckShell(
                            ip = ip,
                            onSwipeDown = {
                                if (renderedState == MimoreHudState.HUD_STEER_SHEET) onCollapseToPill()
                                else if (renderedState != MimoreHudState.HUD_CONFIRM) onDismiss()
                            },
                        ) {
                            when (renderedState) {
                                MimoreHudState.HUD_STEER_SHEET -> DockedControlDeckContent(
                                    data = data,
                                    ip = ip,
                                    onCollapse = onCollapseToPill,
                                    onStop = onKillSwitch,
                                    onTogglePause = onTogglePause,
                                    onRequestKeyboardFocus = onRequestKeyboardFocus,
                                    onSubmitSteering = onSubmitSteering,
                                )

                                MimoreHudState.HUD_WAKE -> WakeDeckContent(
                                    data = data,
                                    ip = ip,
                                    onToggleKeyboardMode = onToggleKeyboardMode,
                                    onSubmit = onSubmitPrompt,
                                )

                                MimoreHudState.HUD_RESULT -> ResultDeckContent(
                                    data = data,
                                    runtimeState = runtimeState,
                                    ip = ip,
                                    onOpenCardTarget = onOpenCardTarget,
                                    onOpenInDesk = onOpenInDesk,
                                    onDismiss = onDismiss,
                                )

                                MimoreHudState.HUD_CONFIRM -> ConfirmDeckContent(
                                    data = data,
                                    ip = ip,
                                    onConfirm = onConfirm,
                                    onCancel = onCancelConfirm,
                                )

                                else -> Unit
                            }
                        }
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* Collapsed State: The "Living Capsule" (54dp, 18dp shadow bleed zone)       */
/* -------------------------------------------------------------------------- */

@Composable
private fun LivingCapsulePill(
    data: HudLiveOverlayData,
    ip: InstrumentPalette,
    onTapExpand: () -> Unit,
    onSwipeDownStop: () -> Unit,
    onStopClick: () -> Unit,
    onSurfaceBoundsInWindow: (Int, Int, Int, Int) -> Unit,
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val dismissThresholdPx = with(density) { 48.dp.toPx() }
    val dragOffset = remember { Animatable(0f) }
    var lastVelocityY by remember { mutableFloatStateOf(0f) }

    val showHeartbeat = !data.isPaused &&
        (data.orbMode == HudOrbMode.THINKING || data.orbMode == HudOrbMode.ACTING)

    val traceTransition = rememberInfiniteTransition(label = "capsule_heartbeat")
    val headFraction by traceTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2300, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "comet_head",
    )

    val capsulePath = remember { Path() }
    val trailPath = remember { Path() }
    val headPath = remember { Path() }
    val pathMeasure = remember { PathMeasure() }
    val traceStrokePx = with(density) { 1.5.dp.toPx() }
    val rimBrush = remember(ip) {
        Brush.verticalGradient(listOf(ip.borderTopRim, ip.borderBase))
    }

    Box(
        modifier = Modifier
            .widthIn(min = 256.dp, max = 336.dp)
            .height(54.dp)
            .offset { IntOffset(0, dragOffset.value.roundToInt().coerceIn(-10, 140)) }
            .onGloballyPositioned { coords ->
                val b = coords.boundsInWindow()
                onSurfaceBoundsInWindow(
                    b.left.roundToInt(),
                    b.top.roundToInt(),
                    b.right.roundToInt(),
                    b.bottom.roundToInt(),
                )
            }
            .editorialAmbientShadow(
                cornerRadius = 27.dp,
                blurRadius = 14.dp,
                offsetY = 5.dp,
                color = ip.shadowColor,
            )
            .clip(CircleShape)
            .background(ip.pillFill, CircleShape)
            .border(1.dp, rimBrush, CircleShape)
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { lastVelocityY = 0f },
                    onDragEnd = {
                        if (dragOffset.value >= dismissThresholdPx || lastVelocityY > 18f) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onSwipeDownStop()
                        } else {
                            scope.launch { dragOffset.animateTo(0f, spring(dampingRatio = 0.80f)) }
                        }
                    },
                    onDragCancel = {
                        scope.launch { dragOffset.animateTo(0f, spring(dampingRatio = 0.80f)) }
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        lastVelocityY = dragAmount
                        val next = if (dragAmount < 0f && dragOffset.value <= 0f) {
                            (dragOffset.value + dragAmount * 0.2f).coerceAtLeast(-8f)
                        } else {
                            (dragOffset.value + dragAmount).coerceAtLeast(-8f)
                        }
                        scope.launch { dragOffset.snapTo(next) }
                    },
                )
            }
            .clickable(onClick = onTapExpand)
            .drawWithContent {
                drawContent()
                if (showHeartbeat && size.width > 0f && size.height > 0f) {
                    val inset = traceStrokePx * 0.5f
                    val r = (size.height * 0.5f) - inset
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
                    val total = pathMeasure.length
                    if (total > 0f) {
                        val headPos = headFraction * total
                        drawWrappedSegment(pathMeasure, trailPath, total, headPos - total * 0.24f, headPos)
                        drawPath(
                            path = trailPath,
                            color = ip.accent.copy(alpha = 0.34f),
                            style = Stroke(width = traceStrokePx, cap = StrokeCap.Round),
                        )
                        drawWrappedSegment(pathMeasure, headPath, total, headPos - total * 0.08f, headPos)
                        drawPath(
                            path = headPath,
                            color = ip.accent,
                            style = Stroke(width = traceStrokePx, cap = StrokeCap.Round),
                        )
                    }
                }
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            // 1. Left — Reactive Fluid Orb (30dp)
            LivingInstrumentOrb(
                orbMode = if (data.isPaused) HudOrbMode.WAITING else data.orbMode,
                accentColor = ip.accent,
                inkColor = ip.textPrimary,
                size = 30.dp,
            )

            // 2. Center — Vertical Rolling Action Ticker (human-readable labels only)
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                AnimatedContent(
                    targetState = data.tickerText.ifBlank { "Working…" },
                    transitionSpec = {
                        (slideInVertically(tween(180, easing = FastOutSlowInEasing)) { it } +
                            fadeIn(tween(160))) togetherWith
                            (slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { -it } +
                                fadeOut(tween(130)))
                    },
                    label = "capsule_ticker",
                ) { text ->
                    Text(
                        text = text,
                        style = TextStyle(
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = ip.textPrimary,
                            letterSpacing = (-0.15).sp,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 3. Right-Center — Tabular Step Counter Badge ("03")
            val displayStep = data.currentStep.coerceAtLeast(1)
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(ip.badgeBg)
                    .border(1.dp, ip.borderBase, CircleShape)
                    .padding(horizontal = 7.dp, vertical = 3.dp),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = displayStep,
                    transitionSpec = {
                        (slideInVertically(tween(160, easing = FastOutSlowInEasing)) { it } +
                            fadeIn(tween(120))) togetherWith
                            (slideOutVertically(tween(160, easing = FastOutSlowInEasing)) { -it } +
                                fadeOut(tween(100)))
                    },
                    label = "step_badge_tick",
                ) { num ->
                    Text(
                        text = num.toString().padStart(2, '0'),
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ip.textSecondary,
                            fontFeatureSettings = "tnum",
                        ),
                        maxLines = 1,
                    )
                }
            }

            // 4. Right — Tactile Circular Stop (■) Button (34dp)
            CircleControlButton(
                size = 34.dp,
                bg = ip.stopBg,
                border = ip.borderBase.copy(alpha = 0.6f),
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onStopClick()
                },
            ) {
                StopGlyph(color = ip.stopFg, size = 10.dp)
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* Flush-Bottom Docked Deck Shell (topStart/topEnd = 28dp, bottom = 0dp)      */
/* -------------------------------------------------------------------------- */

@Composable
private fun DockedDeckShell(
    ip: InstrumentPalette,
    onSwipeDown: () -> Unit,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dismissThresholdPx = with(density) { 56.dp.toPx() }
    val dragOffset = remember { Animatable(0f) }

    val deckShape = remember {
        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 0.dp, bottomEnd = 0.dp)
    }
    val borderBrush = remember(ip) {
        Brush.verticalGradient(
            0f to ip.borderTopRim,
            0.22f to ip.borderBase,
            1f to ip.borderBase,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .offset { IntOffset(0, dragOffset.value.roundToInt().coerceAtLeast(0)) }
            .editorialAmbientShadow(
                cornerRadius = 28.dp,
                blurRadius = 18.dp,
                offsetY = (-4).dp,
                color = ip.shadowColor,
            )
            .clip(deckShape)
            .background(ip.deckFill, deckShape)
            .border(1.dp, borderBrush, deckShape)
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = {
                        if (dragOffset.value >= dismissThresholdPx) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onSwipeDown()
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
                            scope.launch {
                                dragOffset.snapTo((dragOffset.value + dragAmount).coerceAtLeast(0f))
                            }
                        }
                    },
                )
            }
            .navigationBarsPadding()
            .padding(horizontal = 18.dp)
            .padding(top = 10.dp, bottom = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Centered drag handle pill (36dp × 4dp)
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(ip.textMuted.copy(alpha = 0.38f)),
        )
        Spacer(modifier = Modifier.height(14.dp))
        content()
    }
}

/* -------------------------------------------------------------------------- */
/* State B: Expanded "Docked Control Deck" (Header + Timeline + Steering Bar) */
/* -------------------------------------------------------------------------- */

@Composable
private fun DockedControlDeckContent(
    data: HudLiveOverlayData,
    ip: InstrumentPalette,
    onCollapse: () -> Unit,
    onStop: () -> Unit,
    onTogglePause: () -> Unit,
    onRequestKeyboardFocus: () -> Unit,
    onSubmitSteering: (String) -> Unit,
) {
    val view = LocalView.current
    var draft by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    // Smooth live elapsed clock ("4.2s") inside subtitle while task is running
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(data.taskStartedAtMs, data.isPaused) {
        if (data.taskStartedAtMs > 0L && !data.isPaused) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(200L)
            }
        }
    }
    val elapsedTenths = if (data.taskStartedAtMs > 0L) {
        ((nowMs - data.taskStartedAtMs).coerceAtLeast(0L) / 100L) / 10.0
    } else 0.0

    val timeline = data.stepTimeline
    LaunchedEffect(timeline.size) {
        if (timeline.isNotEmpty()) {
            listState.animateScrollToItem(timeline.lastIndex)
        }
    }

    LaunchedEffect(data.isKeyboardInputMode) {
        if (data.isKeyboardInputMode) {
            delay(40L)
            runCatching { focusRequester.requestFocus() }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Header Row: Living Orb + Title + Stats Subtitle + Collapse + Stop
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            LivingInstrumentOrb(
                orbMode = if (data.isPaused) HudOrbMode.WAITING else data.orbMode,
                accentColor = ip.accent,
                inkColor = ip.textPrimary,
                size = 32.dp,
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = data.tickerText.ifBlank { "Working…" },
                    style = TextStyle(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ip.textPrimary,
                        letterSpacing = (-0.2).sp,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val appSuffix = if (data.currentAppLabel.isNotBlank()) " · ${data.currentAppLabel}" else ""
                val stepLabel = "Step ${data.currentStep.coerceAtLeast(1)}/${data.maxSteps}"
                val stateLabel = if (data.isPaused) "Paused" else "${elapsedTenths}s"
                Text(
                    text = "$stepLabel · $stateLabel$appSuffix",
                    style = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        color = ip.textSecondary,
                        fontFeatureSettings = "tnum",
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            CircleControlButton(
                size = 34.dp,
                bg = ip.controlFill,
                border = ip.borderBase,
                onClick = onCollapse,
            ) {
                ChevronDownGlyph(color = ip.textPrimary, size = 14.dp)
            }
            CircleControlButton(
                size = 34.dp,
                bg = ip.stopBg,
                border = ip.borderBase.copy(alpha = 0.6f),
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onStop()
                },
            ) {
                StopGlyph(color = ip.stopFg, size = 10.dp)
            }
        }

        // Subtle divider hairline
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(ip.borderBase.copy(alpha = 0.7f)),
        )

        // 2. Clean Step Timeline (LazyColumn with thin vertical rail, max 170dp)
        if (timeline.isNotEmpty()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp, max = 170.dp),
                contentPadding = PaddingValues(vertical = 2.dp),
            ) {
                itemsIndexed(timeline) { idx, entry ->
                    val isLast = idx == timeline.lastIndex
                    val isActive = entry.isCurrent || isLast
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // Step dot + vertical rail
                        Box(
                            modifier = Modifier
                                .width(14.dp)
                                .height(22.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Canvas(modifier = Modifier.matchParentSize()) {
                                val cx = size.width * 0.5f
                                val cy = size.height * 0.5f
                                if (idx > 0) {
                                    drawLine(
                                        color = ip.borderBase,
                                        start = Offset(cx, -12f),
                                        end = Offset(cx, cy - 5f),
                                        strokeWidth = 1.dp.toPx(),
                                    )
                                }
                                if (!isLast) {
                                    drawLine(
                                        color = ip.borderBase,
                                        start = Offset(cx, cy + 5f),
                                        end = Offset(cx, size.height + 12f),
                                        strokeWidth = 1.dp.toPx(),
                                    )
                                }
                                drawCircle(
                                    color = if (isActive) ip.accent else ip.textMuted.copy(alpha = 0.55f),
                                    radius = if (isActive) 4.dp.toPx() else 2.8.dp.toPx(),
                                    center = Offset(cx, cy),
                                )
                            }
                        }

                        // Tabular step number
                        Text(
                            text = entry.stepNumber.toString().padStart(2, '0'),
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isActive) ip.accent else ip.textMuted,
                                fontFeatureSettings = "tnum",
                            ),
                        )

                        // Clean human-readable step description
                        Text(
                            text = entry.label,
                            style = TextStyle(
                                fontSize = 13.sp,
                                fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
                                color = if (isActive) ip.textPrimary else ip.textSecondary,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // 3. Bottom Steering Bar (Pinned directly below timeline — NEVER clipped)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(ip.controlFill)
                    .border(1.dp, ip.borderBase, CircleShape)
                    .clickable(enabled = !data.isKeyboardInputMode) { onRequestKeyboardFocus() }
                    .padding(horizontal = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (data.isKeyboardInputMode) {
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 13.5.sp, color = ip.textPrimary),
                        cursorBrush = SolidColor(ip.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (draft.isNotBlank()) {
                                    val sent = draft
                                    draft = ""
                                    onSubmitSteering(sent)
                                }
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                        decorationBox = { inner ->
                            if (draft.isEmpty()) {
                                Text(
                                    text = "Steer Mimore or give a hint…",
                                    style = TextStyle(fontSize = 13.5.sp, color = ip.textMuted),
                                    maxLines = 1,
                                )
                            }
                            inner()
                        },
                    )
                } else {
                    Text(
                        text = "Steer Mimore or give a hint…",
                        style = TextStyle(fontSize = 13.5.sp, color = ip.textMuted),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Pause / Resume button
            CircleControlButton(
                size = 40.dp,
                bg = ip.controlFill,
                border = ip.borderBase,
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onTogglePause()
                },
            ) {
                if (data.isPaused) {
                    PlayGlyph(color = ip.accent, size = 13.dp)
                } else {
                    PauseGlyph(color = ip.textPrimary, size = 13.dp)
                }
            }

            // Warm-orange Send (↑) button
            val canSend = draft.isNotBlank()
            CircleControlButton(
                size = 40.dp,
                bg = if (canSend) ip.accent else ip.accent.copy(alpha = 0.42f),
                border = Color.Transparent,
                onClick = {
                    if (draft.isNotBlank()) {
                        val sent = draft
                        draft = ""
                        onSubmitSteering(sent)
                    } else {
                        onRequestKeyboardFocus()
                    }
                },
            ) {
                UpArrowGlyph(color = ip.onAccent, size = 16.dp)
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* Wake Sheet (Reuses exact Docked Deck Shell)                                */
/* -------------------------------------------------------------------------- */

@Composable
private fun WakeDeckContent(
    data: HudLiveOverlayData,
    ip: InstrumentPalette,
    onToggleKeyboardMode: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var draft by remember(data.hudState) { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val chips = remember(data.foregroundPackage) { quickChipsForPackage(data.foregroundPackage) }

    LaunchedEffect(data.isKeyboardInputMode) {
        if (data.isKeyboardInputMode) {
            delay(40L)
            runCatching { focusRequester.requestFocus() }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        LivingInstrumentOrb(
            orbMode = if (data.isKeyboardInputMode) HudOrbMode.IDLE else HudOrbMode.LISTENING,
            accentColor = ip.accent,
            inkColor = ip.textPrimary,
            amplitude = data.micAmplitude,
            size = 66.dp,
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(CircleShape)
                .background(ip.controlFill)
                .border(1.dp, ip.borderBase, CircleShape)
                .padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (data.isKeyboardInputMode) {
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 14.sp, color = ip.textPrimary),
                        cursorBrush = SolidColor(ip.accent),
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
                                    text = "Ask Mimore to do anything…",
                                    style = TextStyle(fontSize = 14.sp, color = ip.textMuted),
                                )
                            }
                            inner()
                        },
                    )
                } else {
                    Text(
                        text = data.transcript.ifBlank { "Listening… or tap keyboard" },
                        style = TextStyle(
                            fontSize = 14.sp,
                            color = if (data.transcript.isBlank()) ip.textMuted else ip.textPrimary,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            CircleControlButton(
                size = 34.dp,
                bg = ip.deckFill,
                border = ip.borderBase,
                onClick = onToggleKeyboardMode,
            ) {
                if (data.isKeyboardInputMode) MicGlyph(ip.textPrimary, 15.dp)
                else KeyboardGlyph(ip.textPrimary, 15.dp)
            }

            val promptReady = if (data.isKeyboardInputMode) draft.isNotBlank() else data.transcript.isNotBlank()
            CircleControlButton(
                size = 34.dp,
                bg = if (promptReady) ip.accent else ip.accent.copy(alpha = 0.42f),
                border = Color.Transparent,
                onClick = {
                    val prompt = if (data.isKeyboardInputMode) draft.also { draft = "" } else data.transcript
                    if (prompt.isNotBlank()) onSubmit(prompt)
                },
            ) {
                UpArrowGlyph(ip.onAccent, 15.dp)
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            chips.forEach { chip ->
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(ip.controlFill)
                        .border(1.dp, ip.borderBase, CircleShape)
                        .clickable { onSubmit(chip.prompt) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = chip.label,
                        style = TextStyle(
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = ip.textSecondary,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* Result & Safety-Brake Cards (Reuse exact Docked Deck Shell)                */
/* -------------------------------------------------------------------------- */

@Composable
private fun ResultDeckContent(
    data: HudLiveOverlayData,
    runtimeState: AgentRuntimeState,
    ip: InstrumentPalette,
    onOpenCardTarget: (SummaryCard) -> Unit,
    onOpenInDesk: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val dotColor = when (runtimeState) {
        is AgentRuntimeState.Failed -> ip.stopFg
        is AgentRuntimeState.PausedBlocked -> ip.warning
        else -> ip.success
    }
    val topCard = (runtimeState as? AgentRuntimeState.Completed)?.summaryCards?.firstOrNull()

    Column(
        modifier = Modifier.fillMaxWidth(),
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
                    .background(dotColor),
            )
            Text(
                text = data.resultTitle.ifBlank { "Done" },
                style = TextStyle(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ip.textPrimary,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            CircleControlButton(
                size = 30.dp,
                bg = ip.controlFill,
                border = ip.borderBase,
                onClick = onDismiss,
            ) {
                CloseGlyph(color = ip.textSecondary, size = 11.dp)
            }
        }

        Text(
            text = data.resultBody,
            style = TextStyle(
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                color = ip.textSecondary,
            ),
            maxLines = 6,
            overflow = TextOverflow.Ellipsis,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (data.resultUrl != null) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(ip.controlFill)
                        .border(1.dp, ip.borderBase, CircleShape)
                        .clickable { onOpenInDesk(data.resultUrl) }
                        .padding(horizontal = 15.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = "Open in Desk ↗",
                        style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = ip.textPrimary),
                    )
                }
            } else if (topCard != null) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(ip.controlFill)
                        .border(1.dp, ip.borderBase, CircleShape)
                        .clickable { onOpenCardTarget(topCard) }
                        .padding(horizontal = 15.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = topCard.actionLabel.ifBlank { "Open" },
                        style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, color = ip.textPrimary),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(ip.accent)
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 18.dp, vertical = 9.dp),
            ) {
                Text(
                    text = "Done",
                    style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ip.onAccent),
                )
            }
        }
    }
}

@Composable
private fun ConfirmDeckContent(
    data: HudLiveOverlayData,
    ip: InstrumentPalette,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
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
                    .background(ip.accent),
            )
            Text(
                text = "Safety check",
                style = TextStyle(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ip.accent,
                    letterSpacing = 0.2.sp,
                ),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = data.confirmPrompt.ifBlank { "Ready to continue — confirm?" },
                style = TextStyle(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = ip.textPrimary,
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (data.confirmDetail.isNotBlank()) {
                Text(
                    text = data.confirmDetail,
                    style = TextStyle(fontSize = 13.sp, lineHeight = 19.sp, color = ip.textSecondary),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(CircleShape)
                    .border(1.dp, ip.borderBase, CircleShape)
                    .clickable(onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Cancel",
                    style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = ip.textPrimary),
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(ip.accent)
                    .clickable(onClick = onConfirm),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Confirm",
                    style = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = ip.onAccent),
                )
            }
        }
    }
}

/* -------------------------------------------------------------------------- */
/* Custom 120fps Living Fluid Orb (zero GC per frame)                         */
/* -------------------------------------------------------------------------- */

@Composable
private fun LivingInstrumentOrb(
    orbMode: HudOrbMode,
    accentColor: Color,
    inkColor: Color,
    size: Dp,
    amplitude: Float = 0.25f,
) {
    val transition = rememberInfiniteTransition(label = "living_orb")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (orbMode) {
                    HudOrbMode.THINKING -> 2400
                    HudOrbMode.ACTING -> 1600
                    HudOrbMode.LISTENING -> 2100
                    HudOrbMode.WAITING,
                    HudOrbMode.IDLE -> 3600
                },
                easing = LinearEasing,
            ),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orb_phase",
    )
    val ripple by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1150, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "orb_ripple",
    )

    val blobPath = remember { Path() }

    Canvas(modifier = Modifier.size(size)) {
        val cx = this.size.width * 0.5f
        val cy = this.size.height * 0.5f
        val baseMax = minOf(cx, cy)
        val breath = sin(phase)

        // Concentric outward ink ripple during ACTING
        if (orbMode == HudOrbMode.ACTING) {
            drawCircle(
                color = accentColor.copy(alpha = (1f - ripple) * 0.45f),
                radius = baseMax * (0.48f + ripple * 0.50f),
                style = Stroke(width = 1.2.dp.toPx()),
            )
        }

        // Soft ambient halo
        val ampBoost = if (orbMode == HudOrbMode.LISTENING) amplitude.coerceIn(0f, 1f) * 0.14f else 0f
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    accentColor.copy(alpha = if (orbMode == HudOrbMode.WAITING) 0.20f else 0.30f + ampBoost),
                    Color.Transparent,
                ),
                center = Offset(cx, cy),
                radius = baseMax * 0.98f,
            ),
            radius = baseMax * 0.98f,
        )

        // Smooth morphing liquid core silhouette
        val coreBaseR = baseMax * (when (orbMode) {
            HudOrbMode.WAITING -> 0.50f + breath * 0.04f
            HudOrbMode.THINKING -> 0.54f + breath * 0.03f
            HudOrbMode.ACTING -> 0.56f + breath * 0.05f
            HudOrbMode.LISTENING -> 0.52f + ampBoost * 0.55f + breath * 0.03f
            HudOrbMode.IDLE -> 0.50f + breath * 0.02f
        })
        val morphAmp = when (orbMode) {
            HudOrbMode.THINKING -> 0.09f
            HudOrbMode.ACTING -> 0.11f
            HudOrbMode.LISTENING -> 0.06f + ampBoost * 0.5f
            HudOrbMode.WAITING,
            HudOrbMode.IDLE -> 0.04f
        }

        buildFluidOrbPath(blobPath, cx, cy, coreBaseR, morphAmp, phase)
        drawPath(
            path = blobPath,
            color = accentColor.copy(alpha = if (orbMode == HudOrbMode.WAITING) 0.72f else 0.95f),
        )

        // Rotating inner highlight dot/crescent (distinct hardware instrument look)
        val orbitR = coreBaseR * (if (orbMode == HudOrbMode.THINKING) 0.34f else 0.20f)
        val hx = cx + cos(phase * 1.4f) * orbitR
        val hy = cy + sin(phase * 1.4f) * orbitR
        drawCircle(
            color = inkColor.copy(alpha = 0.28f),
            radius = coreBaseR * 0.26f,
            center = Offset(hx, hy),
        )
    }
}

private fun buildFluidOrbPath(
    path: Path,
    cx: Float,
    cy: Float,
    baseRadius: Float,
    morphAmp: Float,
    phase: Float,
) {
    val count = 16
    val step = (2.0 * PI) / count.toDouble()
    val xs = FloatArray(count)
    val ys = FloatArray(count)
    for (i in 0 until count) {
        val a = (i * step).toFloat()
        val wave = sin(a * 3f + phase) * 0.7f + cos(a * 2f - phase * 1.2f) * 0.3f
        val r = baseRadius * (1f + wave * morphAmp)
        xs[i] = cx + cos(a) * r
        ys[i] = cy + sin(a) * r
    }
    path.reset()
    path.moveTo((xs[count - 1] + xs[0]) * 0.5f, (ys[count - 1] + ys[0]) * 0.5f)
    for (i in 0 until count) {
        val next = (i + 1) % count
        path.quadraticTo(xs[i], ys[i], (xs[i] + xs[next]) * 0.5f, (ys[i] + ys[next]) * 0.5f)
    }
    path.close()
}

/* -------------------------------------------------------------------------- */
/* Custom Ambient Shadow Modifier (replaces broken Modifier.shadow on overlay)*/
/* -------------------------------------------------------------------------- */

private fun Modifier.editorialAmbientShadow(
    cornerRadius: Dp,
    blurRadius: Dp,
    offsetY: Dp,
    color: Color,
): Modifier = drawWithCache {
    val blurPx = blurRadius.toPx()
    val offsetYPx = offsetY.toPx()
    val radiusPx = cornerRadius.toPx()
    val paint = AndroidPaint().apply {
        isAntiAlias = true
        this.color = android.graphics.Color.TRANSPARENT
        setShadowLayer(blurPx, 0f, offsetYPx, color.toArgb())
    }
    onDrawBehind {
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRoundRect(
                0f,
                0f,
                size.width,
                size.height,
                radiusPx,
                radiusPx,
                paint,
            )
        }
    }
}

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

/* -------------------------------------------------------------------------- */
/* Tactile Circular Button & Vector Glyphs                                    */
/* -------------------------------------------------------------------------- */

@Composable
private fun CircleControlButton(
    size: Dp,
    bg: Color,
    border: Color,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bg, CircleShape)
            .then(
                if (border.alpha > 0f) Modifier.border(1.dp, border, CircleShape)
                else Modifier,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun StopGlyph(color: Color, size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        drawRoundRect(
            color = color,
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
        )
    }
}

@Composable
private fun PauseGlyph(color: Color, size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val barW = w * 0.28f
        drawRoundRect(color, Offset(w * 0.14f, h * 0.08f), Size(barW, h * 0.84f), CornerRadius(1.2.dp.toPx()))
        drawRoundRect(color, Offset(w * 0.58f, h * 0.08f), Size(barW, h * 0.84f), CornerRadius(1.2.dp.toPx()))
    }
}

@Composable
private fun PlayGlyph(color: Color, size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.22f, h * 0.12f)
            lineTo(w * 0.88f, h * 0.50f)
            lineTo(w * 0.22f, h * 0.88f)
            close()
        }
        drawPath(path, color)
    }
}

@Composable
private fun UpArrowGlyph(color: Color, size: Dp) {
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
private fun CloseGlyph(color: Color, size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = 1.8.dp.toPx()
        drawLine(color, Offset(0f, 0f), Offset(w, h), strokeWidth = sw, cap = StrokeCap.Round)
        drawLine(color, Offset(w, 0f), Offset(0f, h), strokeWidth = sw, cap = StrokeCap.Round)
    }
}

@Composable
private fun ChevronDownGlyph(color: Color, size: Dp) {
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
private fun KeyboardGlyph(color: Color, size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = 1.4.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.06f, h * 0.22f),
            size = Size(w * 0.88f, h * 0.56f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = Stroke(width = sw),
        )
        val dotR = 0.9.dp.toPx()
        for (i in 0..3) {
            drawCircle(color, dotR, Offset(w * (0.24f + i * 0.17f), h * 0.42f))
        }
        drawLine(color, Offset(w * 0.28f, h * 0.62f), Offset(w * 0.72f, h * 0.62f), sw, StrokeCap.Round)
    }
}

@Composable
private fun MicGlyph(color: Color, size: Dp) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = 1.5.dp.toPx()
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.34f, h * 0.10f),
            size = Size(w * 0.32f, h * 0.48f),
            cornerRadius = CornerRadius(w * 0.16f, w * 0.16f),
            style = Stroke(width = sw),
        )
        val arcPath = Path().apply {
            moveTo(w * 0.20f, h * 0.48f)
            cubicTo(w * 0.20f, h * 0.76f, w * 0.80f, h * 0.76f, w * 0.80f, h * 0.48f)
        }
        drawPath(arcPath, color, style = Stroke(width = sw, cap = StrokeCap.Round))
        drawLine(color, Offset(w * 0.5f, h * 0.70f), Offset(w * 0.5f, h * 0.90f), sw, StrokeCap.Round)
    }
}
