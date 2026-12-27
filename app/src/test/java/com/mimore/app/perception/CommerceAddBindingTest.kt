package com.mimore.app.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommerceAddBindingTest {

    @Test
    fun `binds bare ADD button in Blinkit product card to product title and tags card container`() {
        val pruner = UiTreePruner(PiiRedactor())
        val card = RawUiNode(
            packageName = "com.grofers.customerapp",
            className = "android.widget.LinearLayout",
            isClickable = true,
            bounds = NodeBounds(20, 400, 500, 920),
            children = listOf(
                RawUiNode(
                    packageName = "com.grofers.customerapp",
                    className = "android.widget.TextView",
                    text = "Harvest Gold White Bread",
                    bounds = NodeBounds(40, 620, 480, 680),
                ),
                RawUiNode(
                    packageName = "com.grofers.customerapp",
                    className = "android.widget.TextView",
                    text = "₹45",
                    bounds = NodeBounds(40, 700, 140, 740),
                ),
                RawUiNode(
                    packageName = "com.grofers.customerapp",
                    className = "android.widget.Button",
                    text = "ADD",
                    isClickable = true,
                    bounds = NodeBounds(320, 780, 470, 860),
                ),
            ),
        )
        val root = RawUiNode(
            packageName = "com.grofers.customerapp",
            className = "android.widget.FrameLayout",
            bounds = NodeBounds(0, 0, 1080, 2400),
            children = listOf(card),
        )

        val pruned = pruner.prune(root, screenWidthPx = 1080, screenHeightPx = 2400)
        assertTrue(pruned.compactText.contains("ADD (Harvest Gold White Bread)"))
        assertTrue(pruned.compactText.contains("PRODUCT_CARD"))
        val addNode = pruned.nodes.firstOrNull { it.text?.contains("ADD (Harvest Gold White Bread)") == true }
        assertEquals(UiSemanticRole.ADD_TO_CART.wireValue, addNode?.semanticRole)
        assertEquals(
            "Harvest Gold White Bread",
            com.mimore.app.intelligence.planning.ActionPreconditionGuard.relatedProductTitle(pruned, addNode!!),
        )
    }

    @Test
    fun `binds virtual OCR ADD button to nearest product title above or left`() {
        val pruner = UiTreePruner(PiiRedactor())
        val enricher = OcrLabelEnricher(PiiRedactor(), pruner)
        val empty = pruner.prune(null, screenWidthPx = 1080, screenHeightPx = 2400)
        val elements = listOf(
            OcrTextElement("Verka Full Cream Milk", NodeBounds(40, 500, 460, 560)),
            OcrTextElement("500 ml", NodeBounds(40, 570, 180, 610)),
            OcrTextElement("ADD", NodeBounds(320, 640, 460, 700)),
        )
        val enriched = enricher.enrichWithElements(empty, elements)
        assertTrue(enriched.compactText.contains("ADD (Verka Full Cream Milk)"))
    }

    @Test
    fun `inline action button detection matches ADD, +, -, Buy, Share, Like, Close without false positives`() {
        assertTrue(ActionExecutor.isInlineActionButton("ADD"))
        assertTrue(ActionExecutor.isInlineActionButton("ADD (Harvest Gold White Bread)"))
        assertTrue(ActionExecutor.isInlineActionButton("+"))
        assertTrue(ActionExecutor.isInlineActionButton("-"))
        assertTrue(ActionExecutor.isInlineActionButton("Buy"))
        assertTrue(ActionExecutor.isInlineActionButton("Share"))
        assertTrue(ActionExecutor.isInlineActionButton("Like"))
        assertTrue(ActionExecutor.isInlineActionButton("Close"))
        assertFalse(ActionExecutor.isInlineActionButton("Address"))
        assertFalse(ActionExecutor.isInlineActionButton("Harvest Gold White Bread"))
        assertTrue(ActionExecutor.isSignificantlySmallerArea(childArea = 12_000, parentArea = 250_000))
        assertFalse(ActionExecutor.isSignificantlySmallerArea(childArea = 180_000, parentArea = 250_000))
    }
}
