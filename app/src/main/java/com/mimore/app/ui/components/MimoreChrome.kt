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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mimore.app.R
import com.mimore.app.ui.theme.MimoreColors

enum class MimoreTab(val label: String) {
    COMMAND("CMD"),
    LIBRARY("LIB"),
    ACTIONS("LOG"),
    SETTINGS("SET"),
}

@Composable
fun MimorePorcupineMark(
    size: Dp = 28.dp,
    modifier: Modifier = Modifier,
) {
    Image(
        painter = painterResource(id = R.drawable.ic_mimore_mark),
        contentDescription = "Mimore emblem",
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
        color = if (filled) MimoreColors.InkBlack else MimoreColors.WarmLinen,
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, MimoreColors.InkBlack),
        modifier = if (onClick != null) modifier.clickable(onClick = onClick) else modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (filled) MimoreColors.PaperWhite else MimoreColors.InkBlack,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun MimoreBottomDock(
    selectedIndex: Int,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MimoreColors.PaperWhite,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column {
            HorizontalDivider(thickness = 1.dp, color = MimoreColors.InkBlack)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MimoreTab.entries.forEachIndexed { index, tab ->
                    val selected = index == selectedIndex
                    val bgColor by animateColorAsState(
                        targetValue = if (selected) MimoreColors.InkBlack else Color.Transparent,
                        animationSpec = tween(durationMillis = 180),
                        label = "tab_bg",
                    )
                    val fgColor by animateColorAsState(
                        targetValue = if (selected) MimoreColors.PaperWhite else MimoreColors.GraphiteGray,
                        animationSpec = tween(durationMillis = 180),
                        label = "tab_fg",
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                            .background(bgColor, RoundedCornerShape(8.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                            ) { onSelectTab(index) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            TabGlyph(tab = tab, tint = fgColor)
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelSmall,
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
private fun TabGlyph(
    tab: MimoreTab,
    tint: Color,
) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val stroke = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        val w = size.width
        val h = size.height
        when (tab) {
            MimoreTab.COMMAND -> {
                // Architectural terminal prompt / reticle
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.1f, h * 0.14f),
                    size = Size(w * 0.8f, h * 0.72f),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.28f, h * 0.38f), Offset(w * 0.44f, h * 0.50f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.44f, h * 0.50f), Offset(w * 0.28f, h * 0.62f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.52f, h * 0.62f), Offset(w * 0.72f, h * 0.62f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            MimoreTab.LIBRARY -> {
                // Stacked archive cards
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.18f, h * 0.12f),
                    size = Size(w * 0.64f, h * 0.22f),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                    style = stroke,
                )
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(w * 0.12f, h * 0.40f),
                    size = Size(w * 0.76f, h * 0.46f),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                    style = stroke,
                )
                drawLine(tint, Offset(w * 0.32f, h * 0.62f), Offset(w * 0.68f, h * 0.62f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            MimoreTab.ACTIONS -> {
                // Execution timeline nodes
                drawLine(tint, Offset(w * 0.28f, h * 0.18f), Offset(w * 0.28f, h * 0.82f), strokeWidth = 1.4.dp.toPx(), cap = StrokeCap.Round)
                drawCircle(tint, radius = 2.2.dp.toPx(), center = Offset(w * 0.28f, h * 0.26f))
                drawCircle(tint, radius = 2.2.dp.toPx(), center = Offset(w * 0.28f, h * 0.52f))
                drawCircle(tint, radius = 2.2.dp.toPx(), center = Offset(w * 0.28f, h * 0.76f))
                drawLine(tint, Offset(w * 0.45f, h * 0.26f), Offset(w * 0.84f, h * 0.26f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.45f, h * 0.52f), Offset(w * 0.76f, h * 0.52f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawLine(tint, Offset(w * 0.45f, h * 0.76f), Offset(w * 0.84f, h * 0.76f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }
            MimoreTab.SETTINGS -> {
                // Precision sliders
                drawLine(tint, Offset(w * 0.14f, h * 0.30f), Offset(w * 0.86f, h * 0.30f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawCircle(tint, radius = 2.4.dp.toPx(), center = Offset(w * 0.36f, h * 0.30f))
                drawLine(tint, Offset(w * 0.14f, h * 0.70f), Offset(w * 0.86f, h * 0.70f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawCircle(tint, radius = 2.4.dp.toPx(), center = Offset(w * 0.66f, h * 0.70f))
            }
        }
    }
}
