package com.mimore.app.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V052FixesTest {

    private val pruner = UiTreePruner(PiiRedactor())
    private val analyzer = SemanticUiAnalyzer()

    @Test
    fun `rolls up WhatsApp contact_row_container text, tags avatar, and drops redundant child TextView`() {
        val pkg = "com.whatsapp"
        val row = RawUiNode(
            packageName = pkg,
            className = "android.widget.LinearLayout",
            viewIdResourceName = "$pkg:id/contact_row_container",
            isClickable = true,
            bounds = NodeBounds(0, 300, 1080, 460),
            children = listOf(
                RawUiNode(
                    packageName = pkg,
                    className = "android.widget.ImageView",
                    viewIdResourceName = "$pkg:id/contact_photo",
                    contentDescription = "11 Avenger Gravitas, group profile icon",
                    isClickable = true,
                    bounds = NodeBounds(24, 320, 144, 440),
                ),
                RawUiNode(
                    packageName = pkg,
                    className = "android.widget.TextView",
                    text = "11 Avenger Gravitas",
                    bounds = NodeBounds(180, 330, 820, 385),
                ),
                RawUiNode(
                    packageName = pkg,
                    className = "android.widget.TextView",
                    text = "Check the deck!",
                    bounds = NodeBounds(180, 390, 760, 435),
                ),
            ),
        )
        val root = RawUiNode(pkg, "android.widget.FrameLayout", bounds = NodeBounds(0, 0, 1080, 2400), children = listOf(row))
        val pruned = pruner.prune(root, screenWidthPx = 1080, screenHeightPx = 2400)

        assertTrue(pruned.compactText.contains("11 Avenger Gravitas"))
        assertTrue(pruned.compactText.contains("AVATAR"))
        // Redundant child TextViews inside contact_row_container should be collapsed into the row.
        assertFalse(pruned.nodes.any { it.cls == "TextView" && it.text == "11 Avenger Gravitas" })
    }

    @Test
    fun `classifies 3-node image viewer as media_viewer instead of home_feed`() {
        val nodes = listOf(
            PrunedUiNode(1, "ImageButton", desc = "Navigate up", bounds = "[0,100,120,220]", clickable = true, semanticRole = UiSemanticRole.BACK_OR_CLOSE.wireValue),
            PrunedUiNode(2, "ImageView", desc = "Group icon", bounds = "[140,100,260,220]", clickable = false),
            PrunedUiNode(3, "ImageButton", desc = "Share", bounds = "[900,100,1040,220]", clickable = true, semanticRole = UiSemanticRole.SEND_ACTION.wireValue),
        )
        val assessed = analyzer.assessScreen("com.whatsapp", nodes, isLoading = false)
        assertEquals(ScreenNavigationState.MEDIA_VIEWER, assessed.navigationState)
    }

    @Test
    fun `binds Blinkit ADD button to ancestor PRODUCT_CARD desc and ignores chip and ImageView noise`() {
        val pkg = "com.grofers.customerapp"
        val card = RawUiNode(
            packageName = pkg,
            className = "android.widget.LinearLayout",
            contentDescription = "Coca-Cola Diet Coke Soft Drink, 330 ml",
            isClickable = true,
            bounds = NodeBounds(40, 400, 520, 960),
            children = listOf(
                RawUiNode(pkg, "android.widget.ImageView", contentDescription = "View nutritional information", bounds = NodeBounds(60, 420, 500, 620)),
                RawUiNode(pkg, "android.widget.TextView", text = "Chilled", bounds = NodeBounds(60, 640, 180, 680)),
                RawUiNode(pkg, "android.widget.TextView", text = "Zero Sugar", bounds = NodeBounds(200, 640, 360, 680)),
                RawUiNode(pkg, "android.widget.Button", text = "ADD", isClickable = true, bounds = NodeBounds(340, 820, 490, 900)),
            ),
        )
        val root = RawUiNode(pkg, "android.widget.FrameLayout", bounds = NodeBounds(0, 0, 1080, 2400), children = listOf(card))
        val pruned = pruner.prune(root, screenWidthPx = 1080, screenHeightPx = 2400)
        assertTrue(pruned.compactText.contains("ADD (Coca-Cola Diet Coke Soft Drink"))
        assertFalse(pruned.compactText.contains("ADD (View nutritional"))
        assertFalse(pruned.compactText.contains("ADD (Zero Sugar"))
    }

    @Test
    fun `excludes top status bar and bottom navigation bar from virtual OCR nodes`() {
        val enricher = OcrLabelEnricher(PiiRedactor(), pruner)
        val empty = pruner.prune(null, screenWidthPx = 1080, screenHeightPx = 2400)
        val enriched = enricher.enrichWithElements(
            empty,
            listOf(
                OcrTextElement("12:04 5G", NodeBounds(40, 12, 300, 72)),
                OcrTextElement("Diet Coke Can", NodeBounds(100, 700, 600, 780)),
                OcrTextElement("Home Back", NodeBounds(100, 2300, 900, 2380)),
            ),
        )
        assertTrue(enriched.compactText.contains("Diet Coke Can"))
        assertFalse(enriched.compactText.contains("12:04 5G"))
        assertFalse(enriched.compactText.contains("Home Back"))
    }
}
