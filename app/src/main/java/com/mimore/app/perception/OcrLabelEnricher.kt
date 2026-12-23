package com.mimore.app.perception

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

/**
 * Pure bounding-box + text element extracted by local OCR so matching logic
 * stays deterministic and testable on the JVM without ML Kit runtime.
 */
data class OcrTextElement(
    val text: String,
    val bounds: NodeBounds,
)

/**
 * Runs on-device Google ML Kit Text Recognition v2 (~20-30ms offline, zero API cost)
 * when a screen has unlabeled clickable XML nodes or sparse readable elements.
 * Always passes extracted OCR strings through [PiiRedactor] before leaving device.
 */
@Singleton
class OcrLabelEnricher @Inject constructor(
    private val piiRedactor: PiiRedactor,
    private val uiTreePruner: UiTreePruner,
) {
    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    fun needsOcr(screen: PrunedScreen): Boolean {
        if (screen.isEmptyOrUnclickable) return true
        val unlabeledClickables = countUnlabeledClickables(screen)
        val readableNodes = screen.nodes.count {
            !it.text.isNullOrBlank() || !it.desc.isNullOrBlank()
        }
        // Only pay local screenshot + OCR cost when the XML tree is genuinely sparse or icon-heavy.
        if (readableNodes >= 8 && unlabeledClickables < 4) return false
        return unlabeledClickables >= 3 || readableNodes < 3
    }

    fun countUnlabeledClickables(screen: PrunedScreen): Int {
        return screen.nodes.count { node ->
            node.clickable &&
                node.enabled &&
                node.text.isNullOrBlank() &&
                node.desc.isNullOrBlank() &&
                node.ocrLabel.isNullOrBlank() &&
                uiTreePruner.cleanResourceId(node.resId) == null
        }
    }

    /**
     * Runs ML Kit OCR on a password-redacted Bitmap (optionally already downscaled by [coordScale])
     * and injects matched text into unlabeled clickable XML nodes as `[OCR: "..."]`.
     */
    suspend fun enrichFromBitmap(
        screen: PrunedScreen,
        redactedBitmap: Bitmap,
        coordScale: Float = 1f,
    ): PrunedScreen {
        if (!needsOcr(screen)) return screen
        val elements = extractElements(redactedBitmap, coordScale)
        if (elements.isEmpty()) return screen
        return enrichWithElements(screen, elements)
    }

    fun enrichWithElements(screen: PrunedScreen, rawElements: List<OcrTextElement>): PrunedScreen {
        if (rawElements.isEmpty()) return screen
        val sanitized = rawElements.mapNotNull { el ->
            val cleaned = piiRedactor.redactText(el.text.trim().replace(Regex("\\s+"), " "))
            if (cleaned.length < 2) null else OcrTextElement(cleaned.take(60), el.bounds)
        }
        if (sanitized.isEmpty()) return screen

        val ocrByNodeId = linkedMapOf<Int, String>()
        val usedIndices = mutableSetOf<Int>()

        for (node in screen.nodes) {
            if (!node.clickable || !node.enabled) continue
            val isUnlabeled = node.text.isNullOrBlank() &&
                node.desc.isNullOrBlank() &&
                node.ocrLabel.isNullOrBlank() &&
                uiTreePruner.cleanResourceId(node.resId) == null
            if (!isUnlabeled) continue
            val targetBounds = screen.nodeTargets[node.nodeId]?.bounds ?: continue
            val matched = mutableListOf<String>()
            sanitized.forEachIndexed { idx, el ->
                if (intersects(el.bounds, targetBounds)) {
                    matched += el.text
                    usedIndices += idx
                }
            }
            if (matched.isNotEmpty()) {
                ocrByNodeId[node.nodeId] = matched.distinct().take(2).joinToString(" · ").take(56)
            }
        }

        val isSparse = screen.clickableCount < 3 ||
            screen.nodes.isEmpty() ||
            screen.nodes.count { !it.text.isNullOrBlank() || !it.desc.isNullOrBlank() } < 3

        // Synthesize [OCR_VIRTUAL] nodes whenever XML clickables < 3 (e.g. Blinkit nodes=0, ocr=8)
        // OR when an OCR element does not overlap any existing XML node.
        val virtualNodes = mutableListOf<OcrTextElement>()
        val existingBounds = screen.nodes.mapNotNull { screen.nodeTargets[it.nodeId]?.bounds }
        if (isSparse || sanitized.size > usedIndices.size) {
            for (idx in sanitized.indices) {
                if (idx in usedIndices) continue
                val el = sanitized[idx]
                val overlapsAnyXml = existingBounds.any { intersects(el.bounds, it) }
                if (isSparse || !overlapsAnyXml) {
                    virtualNodes += el
                    if (virtualNodes.size >= MAX_VIRTUAL_OCR_NODES) break
                }
            }
        }

        val sparseLines = if (isSparse && virtualNodes.isEmpty()) {
            sanitized.filterIndexed { idx, _ -> idx !in usedIndices }
                .map { it.text }
                .distinct()
                .take(8)
        } else {
            emptyList()
        }

        return uiTreePruner.applyOcrEnrichment(
            screen = screen,
            ocrByNodeId = ocrByNodeId,
            sparseOcrLines = sparseLines,
            virtualOcrNodes = virtualNodes,
        )
    }

    companion object {
        private const val MAX_VIRTUAL_OCR_NODES = 24
    }

    private suspend fun extractElements(bitmap: Bitmap, coordScale: Float = 1f): List<OcrTextElement> {
        val invScale = if (coordScale > 0f && coordScale != 1f) 1f / coordScale else 1f
        return suspendCancellableCoroutine { cont ->
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer.process(image)
                .addOnSuccessListener { visionText ->
                    val elements = mutableListOf<OcrTextElement>()
                    for (block in visionText.textBlocks) {
                        for (line in block.lines) {
                            val box = line.boundingBox ?: continue
                            val text = line.text.trim()
                            if (text.isNotEmpty() && box.width() > 0 && box.height() > 0) {
                                elements += OcrTextElement(
                                    text = text,
                                    bounds = NodeBounds(
                                        (box.left * invScale).toInt(),
                                        (box.top * invScale).toInt(),
                                        (box.right * invScale).toInt(),
                                        (box.bottom * invScale).toInt(),
                                    ),
                                )
                            }
                        }
                    }
                    if (cont.isActive) cont.resume(elements)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(emptyList())
                }
        }
    }

    private fun intersects(ocr: NodeBounds, node: NodeBounds): Boolean {
        if (!ocr.isValidArea || !node.isValidArea) return false
        val cx = ocr.centerX
        val cy = ocr.centerY
        if (cx in node.left..node.right && cy in node.top..node.bottom) {
            return true
        }
        val overlapW = (min(ocr.right, node.right) - max(ocr.left, node.left)).coerceAtLeast(0)
        val overlapH = (min(ocr.bottom, node.bottom) - max(ocr.top, node.top)).coerceAtLeast(0)
        val overlapArea = overlapW * overlapH
        val ocrArea = (ocr.width * ocr.height).coerceAtLeast(1)
        return overlapArea.toFloat() / ocrArea.toFloat() >= 0.30f
    }
}
