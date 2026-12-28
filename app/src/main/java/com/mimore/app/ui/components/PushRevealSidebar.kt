package com.mimore.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mimore.app.ui.theme.MimoreTheme
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val SIDEBAR_OPEN_PROGRESS_THRESHOLD = 0.14f
internal const val SIDEBAR_CLOSE_PROGRESS_THRESHOLD = 0.62f
internal const val SIDEBAR_OPEN_VELOCITY_DP = 160f
internal const val SIDEBAR_CLOSE_VELOCITY_DP = 160f
internal const val SIDEBAR_HORIZONTAL_SLOPE_RATIO = 1.10f

internal fun resolveSidebarOpenState(
    isCurrentlyOpen: Boolean,
    progress: Float,
    velocityXPx: Float,
    openVelocityThresholdPx: Float,
    closeVelocityThresholdPx: Float,
): Boolean = when {
    velocityXPx > openVelocityThresholdPx -> true
    velocityXPx < -closeVelocityThresholdPx -> false
    isCurrentlyOpen -> progress >= SIDEBAR_CLOSE_PROGRESS_THRESHOLD
    else -> progress >= SIDEBAR_OPEN_PROGRESS_THRESHOLD
}

/**
 * Qwen / DeepSeek Android-style push-reveal sidebar with full-screen horizontal swipe support.
 *
 * - Swipe right from anywhere on the main screen (avoids fighting Android's left-edge Back gesture)
 *   to push the main pane horizontally right and reveal the ~80% sidebar underneath.
 * - Uses a stationary gesture container so drag deltas and flick velocity stay accurate 1:1 while
 *   the sidebar and main pane translate underneath.
 * - Yields cleanly to vertical scrolling and inner horizontal carousels (e.g. LazyRow pills).
 * - Immediately hides the IME keyboard and clears focus the instant a swipe-to-open gesture begins.
 */
@Composable
fun PushRevealSidebarLayout(
    isOpen: Boolean,
    onOpenChange: (Boolean) -> Unit,
    gesturesEnabled: Boolean,
    sidebarContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    mainContent: @Composable () -> Unit,
) {
    val p = MimoreTheme.palette
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()

    val progress = remember { Animatable(if (isOpen) 1f else 0f) }
    var isDragging by remember { mutableStateOf(false) }

    val snapSpring = remember {
        spring<Float>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = 380f,
        )
    }

    LaunchedEffect(isOpen) {
        if (isOpen) {
            keyboardController?.hide()
            focusManager.clearFocus(force = true)
        }
        if (!isDragging) {
            progress.animateTo(
                targetValue = if (isOpen) 1f else 0f,
                animationSpec = snapSpring,
            )
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(p.background),
    ) {
        val sidebarWidthDp = minOf(maxWidth * 0.80f, 340.dp)
        val sidebarWidthPx = with(density) { sidebarWidthDp.toPx() }.coerceAtLeast(1f)
        val openVelocityPx = with(density) { SIDEBAR_OPEN_VELOCITY_DP.dp.toPx() }
        val closeVelocityPx = with(density) { SIDEBAR_CLOSE_VELOCITY_DP.dp.toPx() }

        val currentProgress = progress.value.coerceIn(0f, 1f)
        val cornerRadius = (24f * currentProgress).dp
        val shiftedShape = RoundedCornerShape(cornerRadius)

        // Stationary gesture wrapper keeps pointer coordinates and VelocityTracker accurate 1:1
        // instead of shifting underneath the finger as the main/sidebar panes translate.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(gesturesEnabled, isOpen, sidebarWidthPx, openVelocityPx, closeVelocityPx) {
                    if (!gesturesEnabled && !isOpen) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val touchSlop = viewConfiguration.touchSlop
                        var totalDx = 0f
                        var totalDy = 0f
                        var dragging = false
                        var dragProgress = progress.value
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)

                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val change = event.changes.firstOrNull { it.id == down.id }
                                if (change == null || !change.pressed) {
                                    if (dragging) {
                                        isDragging = false
                                        dragging = false
                                        val shouldOpen = resolveSidebarOpenState(
                                            isCurrentlyOpen = isOpen,
                                            progress = dragProgress,
                                            velocityXPx = tracker.calculateVelocity().x,
                                            openVelocityThresholdPx = openVelocityPx,
                                            closeVelocityThresholdPx = closeVelocityPx,
                                        )
                                        onOpenChange(shouldOpen)
                                        scope.launch {
                                            progress.animateTo(
                                                targetValue = if (shouldOpen) 1f else 0f,
                                                animationSpec = snapSpring,
                                            )
                                        }
                                    }
                                    break
                                }
                                tracker.addPosition(change.uptimeMillis, change.position)
                                val delta = change.positionChange()
                                if (!dragging) {
                                    // Respect inner scrollable lists/carousels (e.g. LazyRow pills, LazyColumn) and sliders.
                                    if (change.isConsumed) break
                                    totalDx += delta.x
                                    totalDy += delta.y
                                    if (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx)) {
                                        // Vertical scroll gesture — yield cleanly.
                                        break
                                    }
                                    val wantsOpen = !isOpen &&
                                        totalDx > touchSlop &&
                                        abs(totalDx) > abs(totalDy) * SIDEBAR_HORIZONTAL_SLOPE_RATIO
                                    val wantsClose = isOpen &&
                                        totalDx < -touchSlop &&
                                        abs(totalDx) > abs(totalDy) * SIDEBAR_HORIZONTAL_SLOPE_RATIO
                                    if (wantsOpen || wantsClose) {
                                        dragging = true
                                        isDragging = true
                                        keyboardController?.hide()
                                        focusManager.clearFocus(force = true)
                                        change.consume()
                                        dragProgress = (progress.value + totalDx / sidebarWidthPx).coerceIn(0f, 1f)
                                        val target = dragProgress
                                        scope.launch { progress.snapTo(target) }
                                    }
                                } else {
                                    change.consume()
                                    dragProgress = (dragProgress + delta.x / sidebarWidthPx).coerceIn(0f, 1f)
                                    val target = dragProgress
                                    scope.launch { progress.snapTo(target) }
                                }
                            }
                        } finally {
                            if (dragging) {
                                isDragging = false
                            }
                        }
                    }
                },
        ) {
            // Left-side revealed sidebar pane
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(sidebarWidthDp)
                    .graphicsLayer {
                        translationX = -sidebarWidthPx * 0.18f * (1f - currentProgress)
                        alpha = 0.78f + 0.22f * currentProgress
                    },
            ) {
                sidebarContent()
            }

            // Main pane translates right smoothly alongside the sidebar.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .offset { IntOffset((sidebarWidthPx * currentProgress).roundToInt(), 0) }
                    .clip(shiftedShape)
                    .then(
                        if (currentProgress > 0.01f) {
                            Modifier.border(0.8.dp, p.hairline, shiftedShape)
                        } else {
                            Modifier
                        },
                    )
                    .background(p.background),
            ) {
                mainContent()

                // Subtle tap-to-dismiss scrim over shifted main content
                if (currentProgress > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = (if (p.isDark) 0.24f else 0.12f) * currentProgress))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onOpenChange(false) },
                            ),
                    )
                }
            }
        }
    }
}
