package com.mimore.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.R
import com.mimore.app.ui.theme.FigtreeFontFamily
import com.mimore.app.ui.theme.MimoreColors
import kotlin.math.roundToInt

enum class MimoreTab(val label: String) {
    COMMAND("Command"),
    LIBRARY("Library"),
    ACTIONS("Actions"),
    SETTINGS("Settings"),
}

@Composable
fun MimorePorcupineMark(
    size: Dp = 26.dp,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = painterResource(id = R.drawable.ic_mimore_mark),
        contentDescription = "Mimore",
        modifier = modifier.size(size),
    )
}

/**
 * Floating pill dock supporting tap AND touch-gliding across tabs
 * with a continuously sliding indicator and animated vector icons.
 */
@Composable
fun MimoreFloatingPillDock(
    pagerState: PagerState,
    onSelectTab: (Int) -> Unit,
    onGlideToTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabCount = MimoreTab.entries.size
    var rowWidthPx by remember { mutableIntStateOf(0) }
    var lastGlideIndex by remember { mutableIntStateOf(-1) }
    var isGliding by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current

    val pagePosition = (pagerState.currentPage + pagerState.currentPageOffsetFraction)
        .coerceIn(0f, (tabCount - 1).toFloat())

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Surface(
            color = MimoreColors.SurfaceCard,
            shape = RoundedCornerShape(28.dp),
            border = BorderStroke(0.8.dp, MimoreColors.DockBorder),
            shadowElevation = if (isGliding) 8.dp else 4.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(6.dp)
                    .onSizeChanged { rowWidthPx = it.width }
                    .pointerInput(tabCount) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                isGliding = true
                                if (rowWidthPx > 0) {
                                    val idx = ((offset.x / rowWidthPx) * tabCount)
                                        .toInt()
                                        .coerceIn(0, tabCount - 1)
                                    lastGlideIndex = idx
                                    onGlideToTab(idx)
                                }
                            },
                            onDragEnd = {
                                isGliding = false
                                lastGlideIndex = -1
                            },
                            onDragCancel = {
                                isGliding = false
                                lastGlideIndex = -1
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                if (rowWidthPx > 0) {
                                    val idx = ((change.position.x / rowWidthPx) * tabCount)
                                        .toInt()
                                        .coerceIn(0, tabCount - 1)
                                    if (idx != lastGlideIndex) {
                                        lastGlideIndex = idx
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onGlideToTab(idx)
                                    }
                                }
                            },
                        )
                    },
            ) {
                // Continuous sliding indicator pill
                if (rowWidthPx > 0) {
                    val tabWidthPx = rowWidthPx.toFloat() / tabCount
                    val tabWidthDp = with(density) { tabWidthPx.toDp() }
                    val indicatorScale by animateFloatAsState(
                        targetValue = if (isGliding) 1.04f else 1f,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        label = "pill_scale",
                    )

                    Box(
                        modifier = Modifier
                            .offset { IntOffset((pagePosition * tabWidthPx).roundToInt(), 0) }
                            .width(tabWidthDp)
                            .height(54.dp)
                            .graphicsLayer {
                                scaleX = indicatorScale
                                scaleY = indicatorScale
                            }
                            .background(MimoreColors.SurfaceWell, RoundedCornerShape(22.dp)),
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MimoreTab.entries.forEachIndexed { index, tab ->
                        val selected = index == pagerState.currentPage
                        val fgColor by animateColorAsState(
                            targetValue = if (selected) MimoreColors.InkPrimary else MimoreColors.InkMuted,
                            animationSpec = tween(durationMillis = 180),
                            label = "dock_fg",
                        )
                        val iconScale by animateFloatAsState(
                            targetValue = if (selected) 1.07f else 1.0f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium,
                            ),
                            label = "icon_scale",
                        )
                        val selectionAnim by animateFloatAsState(
                            targetValue = if (selected) 1f else 0f,
                            animationSpec = tween(durationMillis = 200),
                            label = "icon_morph",
                        )

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { onSelectTab(index) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                DockVectorGlyph(
                                    tab = tab,
                                    tint = fgColor,
                                    animProgress = selectionAnim,
                                    modifier = Modifier.graphicsLayer {
                                        scaleX = iconScale
                                        scaleY = iconScale
                                    },
                                )
                                Text(
                                    text = tab.label,
                                    fontFamily = FigtreeFontFamily,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    color = fgColor,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DockVectorGlyph(
    tab: MimoreTab,
    tint: Color,
    animProgress: Float,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(21.dp)) {
        val stroke = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = size.width
        val h = size.height
        when (tab) {
            MimoreTab.COMMAND -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.14f, h * 0.16f),
                    size = Size(w * 0.72f, h * 0.68f),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    style = stroke,
                )
                val nudge = animProgress * w * 0.04f
                drawLine(tint, Offset(w * 0.28f + nudge, h * 0.40f), Offset(w * 0.42f + nudge, h * 0.50f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.42f + nudge, h * 0.50f), Offset(w * 0.28f + nudge, h * 0.60f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.52f, h * 0.60f), Offset(w * (0.66f + animProgress * 0.06f), h * 0.60f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            MimoreTab.LIBRARY -> {
                val lift = animProgress * h * 0.04f
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.22f, h * 0.14f - lift),
                    size = Size(w * 0.56f, h * 0.20f),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    style = stroke,
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.14f, h * 0.40f),
                    size = Size(w * 0.72f, h * 0.44f),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.34f, h * 0.62f), Offset(w * (0.60f + animProgress * 0.08f), h * 0.62f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            MimoreTab.ACTIONS -> {
                // Keep strokes cleanly inside 0.20..0.80 bounds at all animation values
                val shift = animProgress * w * 0.06f
                drawLine(tint, Offset(w * 0.20f, h * 0.28f), Offset(w * (0.72f + shift), h * 0.28f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.20f, h * 0.50f), Offset(w * (0.60f + shift), h * 0.50f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.20f, h * 0.72f), Offset(w * (0.78f - shift * 0.5f), h * 0.72f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            MimoreTab.SETTINGS -> {
                val topKnob = w * (0.34f + animProgress * 0.30f)
                val botKnob = w * (0.66f - animProgress * 0.30f)
                drawLine(tint, Offset(w * 0.16f, h * 0.32f), Offset(w * 0.84f, h * 0.32f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawCircle(MimoreColors.SurfaceCard, radius = 3.dp.toPx(), center = Offset(topKnob, h * 0.32f))
                drawCircle(tint, radius = 3.dp.toPx(), center = Offset(topKnob, h * 0.32f), style = stroke)
                drawLine(tint, Offset(w * 0.16f, h * 0.68f), Offset(w * 0.84f, h * 0.68f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawCircle(MimoreColors.SurfaceCard, radius = 3.dp.toPx(), center = Offset(botKnob, h * 0.68f))
                drawCircle(tint, radius = 3.dp.toPx(), center = Offset(botKnob, h * 0.68f), style = stroke)
            }
        }
    }
}

@Composable
fun ArrowUpwardIcon(tint: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val stroke = 2.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawLine(tint, Offset(w * 0.5f, h * 0.82f), Offset(w * 0.5f, h * 0.20f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.24f, h * 0.44f), Offset(w * 0.5f, h * 0.18f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.76f, h * 0.44f), Offset(w * 0.5f, h * 0.18f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun NorthEastArrowIcon(tint: Color, size: Dp = 16.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val stroke = 1.6.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawLine(tint, Offset(w * 0.25f, h * 0.75f), Offset(w * 0.75f, h * 0.25f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.38f, h * 0.25f), Offset(w * 0.75f, h * 0.25f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.75f, h * 0.25f), Offset(w * 0.75f, h * 0.62f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun ChevronRightIcon(tint: Color, size: Dp = 16.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val stroke = 1.6.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawLine(tint, Offset(w * 0.36f, h * 0.24f), Offset(w * 0.64f, h * 0.50f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.64f, h * 0.50f), Offset(w * 0.36f, h * 0.76f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun KeyboardOutlineIcon(tint: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val stroke = 1.5.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.10f, h * 0.24f),
            size = Size(w * 0.80f, h * 0.52f),
            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        // Top key row
        for (x in listOf(0.26f, 0.42f, 0.58f, 0.74f)) {
            drawCircle(tint, radius = 0.9.dp.toPx(), center = Offset(w * x, h * 0.42f))
        }
        // Spacebar
        drawLine(tint, Offset(w * 0.30f, h * 0.60f), Offset(w * 0.70f, h * 0.60f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun MuteSpeakerIcon(tint: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val stroke = 1.6.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val speakerPath = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.16f, h * 0.40f)
            lineTo(w * 0.34f, h * 0.40f)
            lineTo(w * 0.54f, h * 0.22f)
            lineTo(w * 0.54f, h * 0.78f)
            lineTo(w * 0.34f, h * 0.60f)
            lineTo(w * 0.16f, h * 0.60f)
            close()
        }
        drawPath(speakerPath, color = tint, style = Stroke(width = stroke, join = StrokeJoin.Round))
        drawLine(tint, Offset(w * 0.68f, h * 0.36f), Offset(w * 0.88f, h * 0.64f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.88f, h * 0.36f), Offset(w * 0.68f, h * 0.64f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun MicOutlineIcon(tint: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val stroke = 1.6.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.36f, h * 0.14f),
            size = Size(w * 0.28f, h * 0.44f),
            cornerRadius = CornerRadius(w * 0.14f, w * 0.14f),
            style = Stroke(width = stroke),
        )
        drawArc(
            color = tint,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.24f, h * 0.34f),
            size = Size(w * 0.52f, h * 0.36f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(tint, Offset(w * 0.50f, h * 0.70f), Offset(w * 0.50f, h * 0.86f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.34f, h * 0.86f), Offset(w * 0.66f, h * 0.86f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}
