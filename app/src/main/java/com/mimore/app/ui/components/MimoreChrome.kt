package com.mimore.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mimore.app.R
import com.mimore.app.ui.theme.MimoreColors
import com.mimore.app.ui.theme.MimoreTheme
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Primary 3-tab floating pill dock: Commands (Mimore mark), Library, Privacy.
 */
enum class MimoreTab(val label: String, val contentDescription: String) {
    COMMANDS("Commands", "Commands"),
    LIBRARY("Library", "Library"),
    PRIVACY("Privacy", "Privacy"),
}

@Composable
fun MimorePorcupineMark(
    size: Dp = 26.dp,
    tint: Color? = MimoreTheme.palette.accent,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = painterResource(id = R.drawable.ic_mimore_mark),
        contentDescription = "Mimore",
        colorFilter = tint?.let { ColorFilter.tint(it) },
        modifier = modifier.size(size),
    )
}

/**
 * Tactile stationery backdrop with a subtle natural vertical light falloff —
 * zero neon orbs or artificial glows.
 */
@Composable
fun MimorePaperBackdrop(
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") animated: Boolean = true,
) {
    val p = MimoreTheme.palette
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(p.backgroundTop, p.background),
                ),
            ),
    )
}

@Composable
fun MimorePulseDot(
    active: Boolean,
    color: Color = MimoreColors.StatusGreen,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = rememberReducedMotion()
    val pulse = if (active && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "pulse_dot")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1300, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "pulse_ring",
        )
        value
    } else {
        0f
    }

    Box(
        modifier = modifier.size(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (active && !reducedMotion) {
            Box(
                modifier = Modifier
                    .size((6f + pulse * 6f).dp)
                    .graphicsLayer { alpha = (1f - pulse) * 0.42f }
                    .background(color, CircleShape),
            )
        }
        Box(
            modifier = Modifier
                .size(6.dp)
                .background(color, CircleShape),
        )
    }
}

@Composable
fun MimoreVoiceWaveBars(
    isPlaying: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = rememberReducedMotion()
    val phase = if (isPlaying && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "voice_wave")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900),
                repeatMode = RepeatMode.Restart,
            ),
            label = "wave_phase",
        )
        value
    } else {
        0f
    }

    Row(
        modifier = modifier.height(16.dp),
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val offsets = listOf(0f, 1.3f, 2.6f, 0.7f)
        val idleHeights = listOf(5f, 10f, 13f, 7f)
        offsets.forEachIndexed { idx, shift ->
            val targetDp = if (isPlaying && !reducedMotion) {
                val wave = (sin((phase + shift).toDouble()).toFloat() + 1f) * 0.5f
                (4f + wave * 11f).dp
            } else {
                idleHeights[idx].dp
            }
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height(targetDp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(tint),
            )
        }
    }
}

fun Modifier.springyPressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.97f,
): Modifier = composed {
    val reducedMotion = rememberReducedMotion()
    val haptics = LocalHapticFeedback.current
    val pressed by interactionSource.collectIsPressedAsState()
    LaunchedEffect(pressed) {
        if (pressed) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "press_scale",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Tactile floating draggable pill dock with smooth cobalt-washed active indicator
 * and Mimore's porcupine mark for Commands (zero generic sparkles).
 */
@Composable
fun MimoreIconBottomNav(
    activeTab: MimoreTab,
    onSelectTab: (MimoreTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = MimoreTheme.palette
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val reducedMotion = rememberReducedMotion()
    val tabs = MimoreTab.entries
    val tabCount = tabs.size
    val itemWidth = 70.dp
    val itemWidthPx = with(density) { itemWidth.toPx() }
    val maxOffsetPx = itemWidthPx * (tabCount - 1)

    var isDragging by remember { mutableStateOf(false) }
    var dragOffsetPx by remember { mutableFloatStateOf(activeTab.ordinal * itemWidthPx) }
    var lastHapticIndex by remember { mutableIntStateOf(activeTab.ordinal) }

    val animatedOffsetPx by animateFloatAsState(
        targetValue = if (isDragging) dragOffsetPx else activeTab.ordinal * itemWidthPx,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = if (isDragging) Spring.StiffnessHigh else Spring.StiffnessMediumLow,
        ),
        label = "nav_indicator_offset_px",
    )
    val pillScale by animateFloatAsState(
        targetValue = if (isDragging && !reducedMotion) 1.05f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "nav_pill_scale",
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(top = 4.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = p.dockSurface,
            shape = CircleShape,
            border = BorderStroke(0.65.dp, if (p.isDark) p.dockBorder else p.border),
            shadowElevation = 0.dp,
            modifier = Modifier.mimoreSoftShadow(
                shape = CircleShape,
                elevation = if (isDragging) 12.dp else if (p.isDark) 6.dp else 8.dp,
                isDark = p.isDark,
                tint = p.primaryText,
            ),
        ) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 5.dp, vertical = 5.dp)
                    .height(44.dp)
                    .pointerInput(tabCount, itemWidthPx) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                isDragging = true
                                val clamped = (offset.x - itemWidthPx * 0.5f).coerceIn(0f, maxOffsetPx)
                                dragOffsetPx = clamped
                                val idx = (offset.x / itemWidthPx).toInt().coerceIn(0, tabCount - 1)
                                lastHapticIndex = idx
                                if (tabs[idx] != activeTab) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectTab(tabs[idx])
                                }
                            },
                            onDragEnd = {
                                val finalIdx = (dragOffsetPx / itemWidthPx).roundToInt().coerceIn(0, tabCount - 1)
                                isDragging = false
                                if (tabs[finalIdx] != activeTab) {
                                    onSelectTab(tabs[finalIdx])
                                }
                            },
                            onDragCancel = {
                                isDragging = false
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val clamped = (change.position.x - itemWidthPx * 0.5f).coerceIn(0f, maxOffsetPx)
                                dragOffsetPx = clamped
                                val idx = (change.position.x / itemWidthPx).toInt().coerceIn(0, tabCount - 1)
                                if (idx != lastHapticIndex) {
                                    lastHapticIndex = idx
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectTab(tabs[idx])
                                }
                            },
                        )
                    },
            ) {
                Box(
                    modifier = Modifier
                        .offset { IntOffset(animatedOffsetPx.roundToInt(), 0) }
                        .width(itemWidth)
                        .height(44.dp)
                        .graphicsLayer {
                            scaleX = pillScale
                            scaleY = pillScale
                        }
                        .clip(CircleShape)
                        .background(p.accentSubtle),
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    tabs.forEach { tab ->
                        val isSelected = tab == activeTab
                        val tint by animateColorAsState(
                            targetValue = if (isSelected) p.accent else p.mutedText,
                            animationSpec = tween(180),
                            label = "nav_icon_tint",
                        )
                        val interaction = remember { MutableInteractionSource() }
                        val iconScale by animateFloatAsState(
                            targetValue = if (isSelected) 1.10f else 1f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium,
                            ),
                            label = "nav_icon_scale",
                        )
                        Box(
                            modifier = Modifier
                                .width(itemWidth)
                                .height(44.dp)
                                .semantics {
                                    contentDescription = tab.contentDescription
                                    selected = isSelected
                                }
                                .springyPressScale(interaction, pressedScale = 0.90f)
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                    role = Role.Tab,
                                ) {
                                    onSelectTab(tab)
                                }
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            NavGlyph(
                                tab = tab,
                                tint = tint,
                                active = isSelected,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavGlyph(
    tab: MimoreTab,
    tint: Color,
    active: Boolean,
) {
    when (tab) {
        MimoreTab.COMMANDS -> {
            // Mimore's own porcupine mark — unmistakable brand character, zero sparkle
            MimorePorcupineMark(
                size = if (active) 26.dp else 21.dp,
                tint = tint,
            )
        }
        MimoreTab.LIBRARY -> {
            val strokeWidthDp = if (active) 1.85.dp else 1.55.dp
            Canvas(modifier = Modifier.size(if (active) 24.dp else 21.dp).clipToBounds()) {
                val stroke = Stroke(width = strokeWidthDp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val w = size.width
                val h = size.height
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.19f, h * 0.16f),
                    size = Size(w * 0.62f, h * 0.19f),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    style = stroke,
                )
                if (active) {
                    drawRoundRect(
                        color = tint.copy(alpha = 0.14f),
                        topLeft = Offset(w * 0.14f, h * 0.41f),
                        size = Size(w * 0.72f, h * 0.43f),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    )
                }
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.14f, h * 0.41f),
                    size = Size(w * 0.72f, h * 0.43f),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                    style = stroke,
                )
                drawLine(
                    color = tint,
                    start = Offset(w * 0.36f, h * 0.62f),
                    end = Offset(w * 0.64f, h * 0.62f),
                    strokeWidth = stroke.width,
                    cap = StrokeCap.Round,
                )
            }
        }
        MimoreTab.PRIVACY -> {
            val strokeWidthDp = if (active) 1.85.dp else 1.55.dp
            Canvas(modifier = Modifier.size(if (active) 24.dp else 21.dp).clipToBounds()) {
                val stroke = Stroke(width = strokeWidthDp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val w = size.width
                val h = size.height
                val shield = Path().apply {
                    moveTo(w * 0.50f, h * 0.13f)
                    lineTo(w * 0.82f, h * 0.25f)
                    lineTo(w * 0.82f, h * 0.50f)
                    cubicTo(w * 0.82f, h * 0.72f, w * 0.67f, h * 0.82f, w * 0.50f, h * 0.89f)
                    cubicTo(w * 0.33f, h * 0.82f, w * 0.18f, h * 0.72f, w * 0.18f, h * 0.50f)
                    lineTo(w * 0.18f, h * 0.25f)
                    close()
                }
                if (active) {
                    drawPath(shield, color = tint.copy(alpha = 0.14f))
                }
                drawPath(shield, color = tint, style = stroke)
                if (active) {
                    drawLine(
                        color = tint,
                        start = Offset(w * 0.38f, h * 0.52f),
                        end = Offset(w * 0.47f, h * 0.61f),
                        strokeWidth = stroke.width,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = tint,
                        start = Offset(w * 0.47f, h * 0.61f),
                        end = Offset(w * 0.64f, h * 0.42f),
                        strokeWidth = stroke.width,
                        cap = StrokeCap.Round,
                    )
                }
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
        drawLine(tint, Offset(w * 0.26f, h * 0.74f), Offset(w * 0.74f, h * 0.26f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.40f, h * 0.26f), Offset(w * 0.74f, h * 0.26f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.74f, h * 0.26f), Offset(w * 0.74f, h * 0.60f), strokeWidth = stroke, cap = StrokeCap.Round)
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
        val stroke = 1.55.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.10f, h * 0.24f),
            size = Size(w * 0.80f, h * 0.52f),
            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        for (x in listOf(0.26f, 0.42f, 0.58f, 0.74f)) {
            drawCircle(tint, radius = 0.9.dp.toPx(), center = Offset(w * x, h * 0.42f))
        }
        drawLine(tint, Offset(w * 0.30f, h * 0.60f), Offset(w * 0.70f, h * 0.60f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun MuteSpeakerIcon(tint: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val stroke = 1.6.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val speakerPath = Path().apply {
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
