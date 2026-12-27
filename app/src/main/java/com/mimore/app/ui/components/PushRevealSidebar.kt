package com.mimore.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.offset
import com.mimore.app.ui.theme.MimoreTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Qwen / DeepSeek Android-style push-reveal sidebar.
 *
 * - Reveals the sidebar on the left (~80% screen width, max 340.dp) while smoothly
 *   translating the main pane horizontally to the right with 1:1 finger tracking and spring snap.
 * - Immediately dismisses the soft keyboard and clears input focus the instant an open drag
 *   begins or [isOpen] toggles to true.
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

    // Ensure keyboard & focus are dismissed immediately when opened via button or gesture.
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
        val maxWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val sidebarWidthDp = minOf(maxWidth * 0.80f, 340.dp)
        val sidebarWidthPx = with(density) { sidebarWidthDp.toPx() }.coerceAtLeast(1f)
        val edgeWidthPx = with(density) { 44.dp.toPx() }

        val currentProgress = progress.value.coerceIn(0f, 1f)
        val cornerRadius = (24f * currentProgress).dp
        val shiftedShape = RoundedCornerShape(cornerRadius)

        // Left-side revealed sidebar pane
        Box(
            modifier = Modifier
                .fillMaxHeight()
                .width(sidebarWidthDp)
                .graphicsLayer {
                    translationX = -sidebarWidthPx * 0.22f * (1f - currentProgress)
                    alpha = 0.72f + 0.28f * currentProgress
                },
        ) {
            sidebarContent()
        }

        // Main pane translates right smoothly alongside the sidebar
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

            // Conflict-free left-edge drag zone when closed so vertical lists & horizontal carousels stay responsive.
            if (!isOpen && gesturesEnabled) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(28.dp)
                        .pointerInput(sidebarWidthPx) {
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    isDragging = true
                                    keyboardController?.hide()
                                    focusManager.clearFocus(force = true)
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    val next = (progress.value + dragAmount / sidebarWidthPx).coerceIn(0f, 1f)
                                    scope.launch { progress.snapTo(next) }
                                },
                                onDragEnd = {
                                    isDragging = false
                                    val shouldOpen = progress.value >= 0.30f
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
                                },
                                onDragCancel = {
                                    isDragging = false
                                    scope.launch { progress.animateTo(0f, spring(stiffness = 380f)) }
                                },
                            )
                        },
                )
            }

            // Full-pane tap-to-dismiss & drag-left-to-close overlay when sidebar is revealed.
            if (currentProgress > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = (if (p.isDark) 0.24f else 0.12f) * currentProgress))
                        .pointerInput(sidebarWidthPx) {
                            detectHorizontalDragGestures(
                                onDragStart = { isDragging = true },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    val next = (progress.value + dragAmount / sidebarWidthPx).coerceIn(0f, 1f)
                                    scope.launch { progress.snapTo(next) }
                                },
                                onDragEnd = {
                                    isDragging = false
                                    val shouldStayOpen = progress.value >= 0.60f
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
                                },
                                onDragCancel = {
                                    isDragging = false
                                    scope.launch { progress.animateTo(1f, spring(stiffness = 380f)) }
                                },
                            )
                        }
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
