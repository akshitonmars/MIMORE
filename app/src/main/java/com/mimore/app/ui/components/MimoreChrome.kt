package com.mimore.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mimore.app.R
import com.mimore.app.ui.theme.FigtreeFontFamily
import com.mimore.app.ui.theme.MimoreColors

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

@Composable
fun EditorialStamp(
    text: String,
    filled: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = if (filled) MimoreColors.InkPrimary else MimoreColors.SurfaceWell,
        shape = RoundedCornerShape(100.dp),
        modifier = if (onClick != null) modifier.clickable(onClick = onClick) else modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
            color = if (filled) MimoreColors.SurfaceCard else MimoreColors.InkSecondary,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
fun MimoreFloatingPillDock(
    selectedIndex: Int,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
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
            shadowElevation = 4.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MimoreTab.entries.forEachIndexed { index, tab ->
                    val selected = index == selectedIndex
                    val pillColor by animateColorAsState(
                        targetValue = if (selected) MimoreColors.SurfaceWell else Color.Transparent,
                        animationSpec = tween(durationMillis = 180),
                        label = "dock_pill",
                    )
                    val fgColor by animateColorAsState(
                        targetValue = if (selected) MimoreColors.InkPrimary else MimoreColors.InkMuted,
                        animationSpec = tween(durationMillis = 180),
                        label = "dock_fg",
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .background(pillColor, RoundedCornerShape(22.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onSelectTab(index) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            DockVectorGlyph(tab = tab, tint = fgColor)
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

@Composable
private fun DockVectorGlyph(
    tab: MimoreTab,
    tint: Color,
) {
    Canvas(modifier = Modifier.size(22.dp)) {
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
                drawLine(tint, Offset(w * 0.30f, h * 0.40f), Offset(w * 0.44f, h * 0.50f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.44f, h * 0.50f), Offset(w * 0.30f, h * 0.60f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.52f, h * 0.60f), Offset(w * 0.70f, h * 0.60f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            MimoreTab.LIBRARY -> {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.22f, h * 0.14f),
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
                drawLine(tint, Offset(w * 0.34f, h * 0.62f), Offset(w * 0.66f, h * 0.62f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            MimoreTab.ACTIONS -> {
                drawLine(tint, Offset(w * 0.28f, h * 0.20f), Offset(w * 0.28f, h * 0.80f), strokeWidth = 1.4.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(tint, radius = 2.3.dp.toPx(), center = Offset(w * 0.28f, h * 0.27f))
                drawCircle(tint, radius = 2.3.dp.toPx(), center = Offset(w * 0.28f, h * 0.51f))
                drawCircle(tint, radius = 2.3.dp.toPx(), center = Offset(w * 0.28f, h * 0.75f))
                drawLine(tint, Offset(w * 0.46f, h * 0.27f), Offset(w * 0.84f, h * 0.27f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.46f, h * 0.51f), Offset(w * 0.76f, h * 0.51f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.46f, h * 0.75f), Offset(w * 0.84f, h * 0.75f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            MimoreTab.SETTINGS -> {
                drawLine(tint, Offset(w * 0.16f, h * 0.32f), Offset(w * 0.84f, h * 0.32f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawCircle(MimoreColors.SurfaceCard, radius = 3.dp.toPx(), center = Offset(w * 0.36f, h * 0.32f))
                drawCircle(tint, radius = 3.dp.toPx(), center = Offset(w * 0.36f, h * 0.32f), style = stroke)
                drawLine(tint, Offset(w * 0.16f, h * 0.68f), Offset(w * 0.84f, h * 0.68f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawCircle(MimoreColors.SurfaceCard, radius = 3.dp.toPx(), center = Offset(w * 0.66f, h * 0.68f))
                drawCircle(tint, radius = 3.dp.toPx(), center = Offset(w * 0.66f, h * 0.68f), style = stroke)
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
fun MicGlyphIcon(tint: Color, size: Dp = 18.dp) {
    Canvas(modifier = Modifier.size(size)) {
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        val w = this.size.width
        val h = this.size.height
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.36f, h * 0.14f),
            size = Size(w * 0.28f, h * 0.44f),
            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
            style = stroke,
        )
        drawArc(
            color = tint,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.22f, h * 0.32f),
            size = Size(w * 0.56f, h * 0.40f),
            style = stroke,
        )
        drawLine(tint, Offset(w * 0.5f, h * 0.72f), Offset(w * 0.5f, h * 0.88f), strokeWidth = stroke.width, cap = StrokeCap.Round)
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
fun LiveStatusDot(color: Color = MimoreColors.StatusGreen, size: Dp = 7.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .background(color, CircleShape),
    )
}
