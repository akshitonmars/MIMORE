package com.mimore.app.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SemanticUiAnalyzerTest {

    private val analyzer = SemanticUiAnalyzer()
    private val pruner = UiTreePruner(PiiRedactor(), analyzer)

    @Test
    fun `classifies a compact Add control as add-to-cart rather than cart navigation`() {
        val screen = pruner.prune(
            RawUiNode(
                packageName = "com.example.shop",
                className = "android.widget.FrameLayout",
                children = listOf(
                    RawUiNode(
                        packageName = "com.example.shop",
                        className = "android.widget.Button",
                        text = "Add",
                        isClickable = true,
                        bounds = NodeBounds(100, 900, 500, 1000),
                    ),
                ),
            ),
        )
        assertEquals(UiSemanticRole.ADD_TO_CART.wireValue, screen.nodes.single().semanticRole)
    }

    @Test
    fun `distinguishes search trigger vs search input and location selector vs cart vs checkout in ecommerce`() {
        val tree = RawUiNode(
            packageName = "in.amazon.mShop.android.shopping",
            className = "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(
                    packageName = "in.amazon.mShop.android.shopping",
                    className = "android.widget.TextView",
                    text = "Deliver to Bengaluru 560001",
                    isClickable = true,
                    bounds = NodeBounds(20, 80, 620, 140),
                ),
                RawUiNode(
                    packageName = "in.amazon.mShop.android.shopping",
                    className = "android.widget.TextView",
                    viewIdResourceName = "in.amazon:id/search_bar",
                    text = "Search Amazon.in",
                    isClickable = true,
                    isEditable = false,
                    bounds = NodeBounds(20, 160, 1060, 250),
                ),
                RawUiNode(
                    packageName = "in.amazon.mShop.android.shopping",
                    className = "android.widget.Button",
                    text = "Filter",
                    isClickable = true,
                    bounds = NodeBounds(20, 270, 260, 340),
                ),
                RawUiNode(
                    packageName = "in.amazon.mShop.android.shopping",
                    className = "android.widget.Button",
                    text = "View Cart",
                    isClickable = true,
                    bounds = NodeBounds(40, 1320, 500, 1390),
                ),
                RawUiNode(
                    packageName = "in.amazon.mShop.android.shopping",
                    className = "android.widget.Button",
                    text = "Add to Cart",
                    isClickable = true,
                    bounds = NodeBounds(40, 1400, 500, 1500),
                ),
                RawUiNode(
                    packageName = "in.amazon.mShop.android.shopping",
                    className = "android.widget.Button",
                    text = "Proceed to Buy",
                    isClickable = true,
                    bounds = NodeBounds(540, 1400, 1040, 1500),
                ),
            ),
        )

        val pruned = pruner.prune(tree, screenHeightPx = 2400)

        assertEquals(UiSemanticRole.LOCATION_SELECTOR.wireValue, pruned.nodes[0].semanticRole)
        assertEquals(UiSemanticRole.SEARCH_TRIGGER.wireValue, pruned.nodes[1].semanticRole)
        assertEquals(UiSemanticRole.FILTER_SORT_CONTROL.wireValue, pruned.nodes[2].semanticRole)
        assertEquals(UiSemanticRole.CART_BUTTON.wireValue, pruned.nodes[3].semanticRole)
        assertEquals(UiSemanticRole.ADD_TO_CART.wireValue, pruned.nodes[4].semanticRole)
        assertEquals(UiSemanticRole.CHECKOUT_CTA.wireValue, pruned.nodes[5].semanticRole)
        assertTrue(pruned.compactText.contains("role=search_trigger"))
        assertTrue(pruned.compactText.contains("role=cart_button"))
        assertFalse(pruned.compactText.contains("role=add"))
        assertTrue(pruned.compactText.contains("role=checkout_cta"))
    }

    @Test
    fun `distinguishes WhatsApp attachment button, document picker vs gallery, and message input vs send`() {
        val threadScreen = RawUiNode(
            packageName = "com.whatsapp",
            className = "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(
                    packageName = "com.whatsapp",
                    className = "android.widget.EditText",
                    viewIdResourceName = "com.whatsapp:id/entry",
                    hintText = "Message",
                    isClickable = true,
                    isEditable = true,
                    bounds = NodeBounds(120, 2100, 760, 2220),
                ),
                RawUiNode(
                    packageName = "com.whatsapp",
                    className = "android.widget.ImageButton",
                    viewIdResourceName = "com.whatsapp:id/attach_btn",
                    contentDescription = "Attach",
                    isClickable = true,
                    bounds = NodeBounds(770, 2100, 880, 2220),
                ),
                RawUiNode(
                    packageName = "com.whatsapp",
                    className = "android.widget.ImageButton",
                    viewIdResourceName = "com.whatsapp:id/send",
                    contentDescription = "Send",
                    isClickable = true,
                    bounds = NodeBounds(900, 2100, 1040, 2220),
                ),
            ),
        )
        val threadPruned = pruner.prune(threadScreen, screenHeightPx = 2400)
        assertEquals(ScreenNavigationState.CONVERSATION_THREAD, threadPruned.navigationState)
        assertEquals(UiSemanticRole.MESSAGE_INPUT.wireValue, threadPruned.nodes[0].semanticRole)
        assertEquals(UiSemanticRole.ATTACHMENT_BUTTON.wireValue, threadPruned.nodes[1].semanticRole)
        assertEquals(UiSemanticRole.SEND_ACTION.wireValue, threadPruned.nodes[2].semanticRole)

        val attachmentSheet = RawUiNode(
            packageName = "com.whatsapp",
            className = "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(
                    packageName = "com.whatsapp",
                    className = "android.widget.LinearLayout",
                    text = "Document",
                    isClickable = true,
                    bounds = NodeBounds(80, 1500, 320, 1680),
                ),
                RawUiNode(
                    packageName = "com.whatsapp",
                    className = "android.widget.LinearLayout",
                    text = "Gallery",
                    isClickable = true,
                    bounds = NodeBounds(380, 1500, 620, 1680),
                ),
            ),
        )
        val sheetPruned = pruner.prune(attachmentSheet, screenHeightPx = 2400)
        assertEquals(ScreenNavigationState.ATTACHMENT_SHEET, sheetPruned.navigationState)
        assertEquals(UiSemanticRole.FILE_PICKER_OPTION.wireValue, sheetPruned.nodes[0].semanticRole)
        assertEquals(UiSemanticRole.MEDIA_OR_GALLERY.wireValue, sheetPruned.nodes[1].semanticRole)
    }

    @Test
    fun `classifies permission prompt vs confirmation dialog vs promo nudge`() {
        val permScreen = pruner.prune(
            RawUiNode(
                packageName = "com.google.android.permissioncontroller",
                className = "android.widget.FrameLayout",
                children = listOf(
                    RawUiNode(
                        packageName = "com.google.android.permissioncontroller",
                        className = "android.widget.TextView",
                        text = "Allow Mimore to record audio?",
                        bounds = NodeBounds(80, 900, 1000, 1020),
                    ),
                    RawUiNode(
                        packageName = "com.google.android.permissioncontroller",
                        className = "android.widget.Button",
                        text = "While using the app",
                        isClickable = true,
                        bounds = NodeBounds(80, 1100, 1000, 1220),
                    ),
                    RawUiNode(
                        packageName = "com.google.android.permissioncontroller",
                        className = "android.widget.Button",
                        text = "Don't allow",
                        isClickable = true,
                        bounds = NodeBounds(80, 1240, 1000, 1360),
                    ),
                ),
            ),
        )
        assertEquals(ScreenDialogKind.PERMISSION, permScreen.dialogKind)
        assertEquals(ScreenNavigationState.PERMISSION_PROMPT, permScreen.navigationState)

        val promoScreen = pruner.prune(
            RawUiNode(
                packageName = "com.application.zomato",
                className = "android.widget.FrameLayout",
                children = listOf(
                    RawUiNode("com.application.zomato", "android.widget.TextView", text = "Upgrade Gold offer 50% off", bounds = NodeBounds(100, 700, 980, 820)),
                    RawUiNode("com.application.zomato", "android.widget.Button", text = "Not now", isClickable = true, bounds = NodeBounds(100, 900, 500, 1000)),
                ),
            ),
        )
        assertEquals(ScreenDialogKind.PROMO_NUDGE, promoScreen.dialogKind)
    }
}
