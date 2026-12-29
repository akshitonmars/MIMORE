package com.mimore.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun DeskCopyIcon(tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = Stroke(width = 1.45.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = this.size.width
        val h = this.size.height
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.34f, h * 0.32f),
            size = Size(w * 0.48f, h * 0.52f),
            cornerRadius = CornerRadius(2.2.dp.toPx(), 2.2.dp.toPx()),
            style = stroke,
        )
        val backPath = Path().apply {
            moveTo(w * 0.28f, h * 0.68f)
            lineTo(w * 0.22f, h * 0.68f)
            quadraticTo(w * 0.16f, h * 0.68f, w * 0.16f, h * 0.60f)
            lineTo(w * 0.16f, h * 0.24f)
            quadraticTo(w * 0.16f, h * 0.16f, w * 0.24f, h * 0.16f)
            lineTo(w * 0.58f, h * 0.16f)
            quadraticTo(w * 0.66f, h * 0.16f, w * 0.66f, h * 0.22f)
        }
        drawPath(backPath, color = tint, style = stroke)
    }
}

@Composable
fun DeskCheckIcon(tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.20f, h * 0.53f)
            lineTo(w * 0.41f, h * 0.74f)
            lineTo(w * 0.82f, h * 0.28f)
        }
        drawPath(path, color = tint, style = stroke)
    }
}

@Composable
fun DeskRefreshIcon(tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = this.size.width
        val h = this.size.height
        drawArc(
            color = tint,
            startAngle = -55f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = Offset(w * 0.17f, h * 0.17f),
            size = Size(w * 0.66f, h * 0.66f),
            style = stroke,
        )
        drawLine(tint, Offset(w * 0.64f, h * 0.12f), Offset(w * 0.74f, h * 0.30f), strokeWidth = stroke.width, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.88f, h * 0.26f), Offset(w * 0.74f, h * 0.30f), strokeWidth = stroke.width, cap = StrokeCap.Round)
    }
}

@Composable
fun DeskShareIcon(tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = this.size.width
        val h = this.size.height
        drawLine(tint, Offset(w * 0.50f, h * 0.58f), Offset(w * 0.50f, h * 0.16f), strokeWidth = stroke.width, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.32f, h * 0.34f), Offset(w * 0.50f, h * 0.16f), strokeWidth = stroke.width, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.68f, h * 0.34f), Offset(w * 0.50f, h * 0.16f), strokeWidth = stroke.width, cap = StrokeCap.Round)
        val tray = Path().apply {
            moveTo(w * 0.20f, h * 0.56f)
            lineTo(w * 0.20f, h * 0.78f)
            quadraticTo(w * 0.20f, h * 0.84f, w * 0.28f, h * 0.84f)
            lineTo(w * 0.72f, h * 0.84f)
            quadraticTo(w * 0.80f, h * 0.84f, w * 0.80f, h * 0.78f)
            lineTo(w * 0.80f, h * 0.56f)
        }
        drawPath(tray, color = tint, style = stroke)
    }
}

@Composable
fun DeskSpeakerIcon(tint: Color, active: Boolean = false, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = this.size.width
        val h = this.size.height
        val cone = Path().apply {
            moveTo(w * 0.14f, h * 0.40f)
            lineTo(w * 0.32f, h * 0.40f)
            lineTo(w * 0.52f, h * 0.22f)
            lineTo(w * 0.52f, h * 0.78f)
            lineTo(w * 0.32f, h * 0.60f)
            lineTo(w * 0.14f, h * 0.60f)
            close()
        }
        drawPath(cone, color = tint, style = if (active) Stroke(width = 1.7.dp.toPx(), join = StrokeJoin.Round) else stroke)
        drawArc(
            color = tint,
            startAngle = -45f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = Offset(w * 0.52f, h * 0.34f),
            size = Size(w * 0.20f, h * 0.32f),
            style = stroke,
        )
        drawArc(
            color = tint.copy(alpha = if (active) 1f else 0.7f),
            startAngle = -50f,
            sweepAngle = 100f,
            useCenter = false,
            topLeft = Offset(w * 0.52f, h * 0.21f),
            size = Size(w * 0.36f, h * 0.58f),
            style = stroke,
        )
    }
}

@Composable
fun DeskChevronDownIcon(tint: Color, flipped: Boolean = false, size: Dp = 14.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = 1.6.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val midY = if (flipped) h * 0.36f else h * 0.64f
        val endY = if (flipped) h * 0.64f else h * 0.36f
        drawLine(tint, Offset(w * 0.24f, endY), Offset(w * 0.50f, midY), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.76f, endY), Offset(w * 0.50f, midY), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun DeskBoltIcon(tint: Color, size: Dp = 14.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.58f, h * 0.10f)
            lineTo(w * 0.22f, h * 0.56f)
            lineTo(w * 0.49f, h * 0.56f)
            lineTo(w * 0.42f, h * 0.90f)
            lineTo(w * 0.78f, h * 0.44f)
            lineTo(w * 0.51f, h * 0.44f)
            close()
        }
        drawPath(path, color = tint, style = Stroke(width = 1.45.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round))
    }
}

@Composable
fun DeskArrowDownIcon(tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = 1.9.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        drawLine(tint, Offset(w * 0.5f, h * 0.18f), Offset(w * 0.5f, h * 0.80f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.24f, h * 0.56f), Offset(w * 0.5f, h * 0.82f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(tint, Offset(w * 0.76f, h * 0.56f), Offset(w * 0.5f, h * 0.82f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
fun DeskEditIcon(tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = this.size.width
        val h = this.size.height
        val pen = Path().apply {
            moveTo(w * 0.20f, h * 0.80f)
            lineTo(w * 0.26f, h * 0.56f)
            lineTo(w * 0.68f, h * 0.14f)
            lineTo(w * 0.86f, h * 0.32f)
            lineTo(w * 0.44f, h * 0.74f)
            close()
        }
        drawPath(pen, color = tint, style = stroke)
        drawLine(
            color = tint.copy(alpha = 0.75f),
            start = Offset(w * 0.59f, h * 0.23f),
            end = Offset(w * 0.77f, h * 0.41f),
            strokeWidth = 1.3.dp.toPx(),
            cap = StrokeCap.Round,
        )
    }
}

@Composable
fun DeskLinkIcon(tint: Color, size: Dp = 16.dp, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(size)) {
        val stroke = Stroke(width = 1.45.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val w = this.size.width
        val h = this.size.height
        drawLine(tint, Offset(w * 0.36f, h * 0.64f), Offset(w * 0.64f, h * 0.36f), strokeWidth = stroke.width, cap = StrokeCap.Round)
        drawArc(
            color = tint,
            startAngle = 135f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.12f, h * 0.38f),
            size = Size(w * 0.42f, h * 0.42f),
            style = stroke,
        )
        drawArc(
            color = tint,
            startAngle = -45f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.46f, h * 0.20f),
            size = Size(w * 0.42f, h * 0.42f),
            style = stroke,
        )
    }
}
