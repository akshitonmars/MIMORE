package com.mimore.app.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenDiffAndVirtualOcrTest {

    @Test
    fun `dHash computes identical hash for same frame and high distance for inverted frame`() {
        val gradient = IntArray(72) { idx -> (idx % 9) * 28 }
        val slight = gradient.copyOf().apply { this[4] = (this[4] + 2).coerceAtMost(255) }
        val inverted = IntArray(72) { idx -> 255 - gradient[idx] }

        val h1 = ScreenDiffGuard.computeFromLumaGrid(gradient)
        val h2 = ScreenDiffGuard.computeFromLumaGrid(slight)
        val h3 = ScreenDiffGuard.computeFromLumaGrid(inverted)

        assertTrue(ScreenDiffGuard.isSameVisualFrame(h1, h2))
        assertEquals(0, ScreenDiffGuard.hammingDistance(h1, h1))
        assertFalse(ScreenDiffGuard.isSameVisualFrame(h1, h3))
        assertTrue(ScreenDiffGuard.hammingDistance(h1, h3) > 20)
    }

    @Test
    fun `synthesizes clickable OCR_VIRTUAL nodes when XML tree is empty (Blinkit case)`() {
        val pruner = UiTreePruner(PiiRedactor())
        val enricher = OcrLabelEnricher(PiiRedactor(), pruner)
        val emptyScreen = pruner.prune(null)
        assertTrue(enricher.needsOcr(emptyScreen))

        val ocrElements = listOf(
            OcrTextElement("Search milk", NodeBounds(40, 120, 600, 200)),
            OcrTextElement("Add to cart", NodeBounds(700, 900, 980, 980)),
            OcrTextElement("OTP 482910 is your code", NodeBounds(100, 400, 700, 460)),
        )
        val enriched = enricher.enrichWithElements(emptyScreen, ocrElements)

        assertEquals(3, enriched.nodes.size)
        assertEquals(3, enriched.clickableCount)
        assertTrue(enriched.nodes.all { it.isVirtualOcr && it.clickable })
        assertTrue(enriched.compactText.contains("OCR_VIRTUAL"))
        assertTrue(enriched.nodeTargets.values.all { it.isVirtualOcr })
        // PII must be redacted on virtual OCR text too.
        assertFalse(enriched.compactText.contains("482910"))
        assertTrue(enriched.compactText.contains(PiiRedactor.REDACTED_OTP))
    }
}
