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

/**
 * Qwen / DeepSeek Android-style push-reveal sidebar with full-screen horizontal swipe support.
 *
 * - Swipe right from anywhere on the main screen (avoids fighting Android's left-edge Back gesture)
 *   to push the main pane horizontally right and reveal the ~80% sidebar underneath.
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

    LaunchedEffect(isOpen) {
        if (isOpen) {
            keyboardController?.hide()
            focusManager.clearFocus(force = true)
        }
        if (!isDragging) {
            progress.animateTo(
                targetValue = if (isOpen) 1f else 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = 380f,
                ),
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

        val currentProgress = progress.value.coerceIn(0f, 1f)
        val cornerRadius = (24f * currentProgress).dp
        val shiftedShape = RoundedCornerShape(cornerRadius)

        // Left-side revealed sidebar pane (also supports swiping left to close)
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(sidebarWidthDp)
                .graphicsLayer {
                    translationX = -sidebarWidthPx * 0.18f * (1f - currentProgress)
                    alpha = 0.78f + 0.22f * currentProgress
                }
                .pointerInput(isOpen, sidebarWidthPx) {
                    if (!isOpen) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val touchSlop = viewConfiguration.touchSlop
                        var totalDx = 0f
                        var totalDy = 0f
                        var draggingSidebar = false
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (draggingSidebar) {
                                    isDragging = false
                                    val vx = tracker.calculateVelocity().x
                                    val shouldStayOpen = when {
                                        vx < -600f -> false
                                        vx > 600f -> true
                                        else -> progress.value >= 0.60f
                                    }
                                    onOpenChange(shouldStayOpen)
                                    scope.launch {
                                        progress.animateTo(
                                            targetValue = if (shouldStayOpen) 1f else 0f,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = 380f,
                                            ),
                                        )
                                    }
                                }
                                break
                            }
                            tracker.addPosition(change.uptimeMillis, change.position)
                            val delta = change.positionChange()
                            if (!draggingSidebar) {
                                if (change.isConsumed) break
                                totalDx += delta.x
                                totalDy += delta.y
                                if (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx)) {
                                    // Vertical scroll inside sidebar list — let it scroll normally.
                                    break
                                }
                                if (totalDx < -touchSlop && abs(totalDx) > abs(totalDy) * 1.25f) {
                                    draggingSidebar = true
                                    isDragging = true
                                    change.consume()
                                }
                            } else {
                                change.consume()
                                val next = (progress.value + delta.x / sidebarWidthPx).coerceIn(0f, 1f)
                                scope.launch { progress.snapTo(next) }
                            }
                        }
                        if (isDragging && draggingSidebar) {
                            isDragging = false
                        }
                    }
                },
        ) {
            sidebarContent()
        }

        // Main pane translates right smoothly alongside the sidebar.
        // Uses full-screen horizontal slop detection so users can swipe right anywhere on screen.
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
                .background(p.background)
                .pointerInput(gesturesEnabled, isOpen, sidebarWidthPx) {
                    if (!gesturesEnabled && !isOpen) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val touchSlop = viewConfiguration.touchSlop
                        var totalDx = 0f
                        var totalDy = 0f
                        var draggingMain = false
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)

                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (draggingMain) {
                                    isDragging = false
                                    val vx = tracker.calculateVelocity().x
                                    val shouldOpen = when {
                                        vx > 600f -> true
                                        vx < -600f -> false
                                        isOpen -> progress.value >= 0.62f
                                        else -> progress.value >= 0.28f
                                    }
                                    onOpenChange(shouldOpen)
                                    scope.launch {
                                        progress.animateTo(
                                            targetValue = if (shouldOpen) 1f else 0f,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = 380f,
                                            ),
                                        )
                                    }
                                }
                                break
                            }
                            tracker.addPosition(change.uptimeMillis, change.position)
                            val delta = change.positionChange()
                            if (!draggingMain) {
                                // Respect inner scrollable carousels (e.g. LazyRow suggestion pills) and sliders.
                                if (change.isConsumed) break
                                totalDx += delta.x
                                totalDy += delta.y
                                if (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx)) {
                                    // Vertical scroll gesture — yield cleanly.
                                    break
                                }
                                val wantsOpen = !isOpen && totalDx > touchSlop && abs(totalDx) > abs(totalDy) * 1.25f
                                val wantsClose = isOpen && totalDx < -touchSlop && abs(totalDx) > abs(totalDy) * 1.25f
                                if (wantsOpen || wantsClose) {
                                    draggingMain = true
                                    isDragging = true
                                    keyboardController?.hide()
                                    focusManager.clearFocus(force = true)
                                    change.consume()
                                    val next = (progress.value + totalDx / sidebarWidthPx).coerceIn(0f, 1f)
                                    scope.launch { progress.snapTo(next) }
                                }
                            } else {
                                change.consume()
                                val next = (progress.value + delta.x / sidebarWidthPx).coerceIn(0f, 1f)
                                scope.launch { progress.snapTo(next) }
                            }
                        }
                        if (isDragging && draggingMain) {
                            isDragging = false
                        }
                    }
                },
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
