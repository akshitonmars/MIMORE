package com.mimore.app.perception

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Base64
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import javax.inject.Singleton

data class SomCaptureResult(
    val jpegBytes: ByteArray,
    val widthPx: Int,
    val heightPx: Int,
    val markedNodeCount: Int,
) {
    val base64: String
        get() = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
}

/**
 * Fast 720px Set-of-Mark (SoM) pipeline:
 * 1. Blacks out any `isPassword == true` region directly on the source Bitmap locally.
 * 2. Resizes to 720px width (preserving aspect ratio).
 * 3. Draws thin semi-transparent bounding boxes + crisp InkPrimary numbered pills.
 * 4. Compresses to JPEG quality=70 (~50-80 KB) for fast multimodal upload.
 */
@Singleton
class SomRenderer @Inject constructor() {

    fun redactPasswordRegionsInPlace(bitmap: Bitmap, passwordBounds: List<NodeBounds>) {
        if (passwordBounds.isEmpty() || !bitmap.isMutable) return
        val canvas = Canvas(bitmap)
        val paint = Paint().apply {
            color = Color.BLACK
            style = Paint.Style.FILL
        }
        for (bounds in passwordBounds) {
            if (!bounds.isValidArea) continue
            canvas.drawRect(
                bounds.left.toFloat().coerceIn(0f, bitmap.width.toFloat()),
                bounds.top.toFloat().coerceIn(0f, bitmap.height.toFloat()),
                bounds.right.toFloat().coerceIn(0f, bitmap.width.toFloat()),
                bounds.bottom.toFloat().coerceIn(0f, bitmap.height.toFloat()),
                paint,
            )
        }
    }

    fun renderSomJpeg(
        redactedBitmap: Bitmap,
        screen: PrunedScreen,
        maxWidthPx: Int = TARGET_WIDTH_PX,
        jpegQuality: Int = JPEG_QUALITY,
    ): SomCaptureResult {
        val srcW = redactedBitmap.width.coerceAtLeast(1)
        val srcH = redactedBitmap.height.coerceAtLeast(1)
        val scale = if (srcW > maxWidthPx) maxWidthPx.toFloat() / srcW.toFloat() else 1f
        val dstW = (srcW * scale).toInt().coerceAtLeast(1)
        val dstH = (srcH * scale).toInt().coerceAtLeast(1)

        val resized = if (scale < 1f) {
            Bitmap.createScaledBitmap(redactedBitmap, dstW, dstH, true)
        } else {
            redactedBitmap.copy(Bitmap.Config.ARGB_8888, true)
        }
        val canvasBitmap = if (resized.isMutable) resized else {
            val copy = resized.copy(Bitmap.Config.ARGB_8888, true)
            if (resized !== redactedBitmap) resized.recycle()
            copy
        }

        try {
            val canvas = Canvas(canvasBitmap)
            val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = BOX_STROKE_COLOR
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = INK_PRIMARY_COLOR
                style = Paint.Style.FILL
            }
            val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(190, 255, 255, 255)
                style = Paint.Style.STROKE
                strokeWidth = 1f
            }
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                textSize = 18f
                textAlign = Paint.Align.CENTER
            }

            val virtualBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(180, 0xD9, 0x4E, 0x3B)
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
            val textBounds = Rect()
            var markedCount = 0
            // Prioritise real clickable/editable/virtual OCR targets; skip redundant parentClickable
            // child duplicates so Blinkit/Zepto product ADD buttons never get cut off past the cap.
            val badgeCandidates = screen.nodes.filter { node ->
                (node.clickable || node.editable || node.isVirtualOcr) &&
                    node.enabled &&
                    screen.nodeTargets[node.nodeId]?.bounds?.isValidArea == true
            }.sortedByDescending { node ->
                val txt = "${node.text.orEmpty()} ${node.desc.orEmpty()} ${node.resId.orEmpty()}".lowercase()
                when {
                    txt.contains("add (") || txt == "add" || txt.contains("stepper") || txt.contains("view cart") || txt.contains("add to cart") -> 3
                    txt.contains("search") -> 2
                    node.isVirtualOcr -> 1
                    else -> 0
                }
            }.take(MAX_SOM_BADGES)

            for (node in badgeCandidates) {
                val rawBounds = screen.nodeTargets[node.nodeId]?.bounds ?: continue
                if (!rawBounds.isValidArea) continue

                val left = (rawBounds.left * scale).coerceIn(0f, dstW.toFloat() - 1f)
                val top = (rawBounds.top * scale).coerceIn(0f, dstH.toFloat() - 1f)
                val right = (rawBounds.right * scale).coerceIn(left + 1f, dstW.toFloat())
                val bottom = (rawBounds.bottom * scale).coerceIn(top + 1f, dstH.toFloat())

                canvas.drawRect(left, top, right, bottom, if (node.isVirtualOcr) virtualBoxPaint else boxPaint)

                val label = node.nodeId.toString()
                textPaint.getTextBounds(label, 0, label.length, textBounds)
                val padX = 7f
                val pillW = (textBounds.width() + padX * 2f).coerceAtLeast(24f)
                val pillH = 22f
                // Offset badge slightly above-left so it never covers the first letters of button/item text.
                val pillLeft = (left - 4f).coerceIn(1f, (dstW - pillW - 1f).coerceAtLeast(1f))
                val pillTop = (top - pillH - 2f).coerceAtLeast(1f).coerceIn(1f, (dstH - pillH - 1f).coerceAtLeast(1f))
                val pillRect = RectF(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH)

                canvas.drawRoundRect(pillRect, 6f, 6f, pillPaint)
                canvas.drawRoundRect(pillRect, 6f, 6f, pillStrokePaint)
                val baseline = pillRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(label, pillRect.centerX(), baseline, textPaint)
                markedCount++
            }

            val out = ByteArrayOutputStream()
            canvasBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality, out)
            return SomCaptureResult(
                jpegBytes = out.toByteArray(),
                widthPx = dstW,
                heightPx = dstH,
                markedNodeCount = markedCount,
            )
        } finally {
            if (canvasBitmap !== redactedBitmap) {
                canvasBitmap.recycle()
            }
        }
    }

    companion object {
        const val TARGET_WIDTH_PX = 720
        const val JPEG_QUALITY = 55
        const val MAX_SOM_BADGES = 45
        private val INK_PRIMARY_COLOR = Color.argb(217, 0x19, 0x18, 0x15)
        private val BOX_STROKE_COLOR = Color.argb(120, 0x19, 0x18, 0x15)
    }
}
