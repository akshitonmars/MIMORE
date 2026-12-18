package com.mimore.app.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiTreePrunerTest {

    private val pruner = UiTreePruner(PiiRedactor())

    @Test
    fun `strips layout wrappers and indexes only visible meaningful nodes`() {
        val tree = RawUiNode(
            packageName = "com.application.zomato",
            className = "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(
                    packageName = "com.application.zomato",
                    className = "android.widget.LinearLayout",
                    children = listOf(
                        RawUiNode(
                            packageName = "com.application.zomato",
                            className = "androidx.appcompat.widget.AppCompatEditText",
                            viewIdResourceName = "com.application.zomato:id/search_bar",
                            hintText = "Search for sweets",
                            isClickable = true,
                            isEditable = true,
                            bounds = NodeBounds(40, 120, 1040, 220),
                        ),
                        RawUiNode(
                            packageName = "com.application.zomato",
                            className = "android.widget.TextView",
                            text = "Hidden Promo",
                            isVisibleToUser = false,
                            bounds = NodeBounds(0, 0, 100, 50),
                        ),
                        RawUiNode(
                            packageName = "com.application.zomato",
                            className = "android.widget.Button",
                            text = "Order Now",
                            isClickable = true,
                            bounds = NodeBounds(60, 400, 400, 490),
                        ),
                    ),
                ),
            ),
        )

        val pruned = pruner.prune(tree)

        assertEquals("com.application.zomato", pruned.packageName)
        assertEquals(2, pruned.nodes.size)
        assertEquals(2, pruned.clickableCount)
        assertFalse(pruned.isEmptyOrUnclickable)

        val first = pruned.nodes[0]
        assertEquals(1, first.nodeId)
        assertEquals("EditText", first.cls)
        assertEquals("search_bar", first.resId)
        assertTrue(first.editable)

        val second = pruned.nodes[1]
        assertEquals(2, second.nodeId)
        assertEquals("Button", second.cls)
        assertEquals("Order Now", second.text)

        assertFalse(pruned.compactText.contains("FrameLayout"))
        assertFalse(pruned.compactText.contains("LinearLayout"))
        assertFalse(pruned.compactText.contains("Hidden Promo"))
    }

    @Test
    fun `enforces token budget under 800 tokens on dense screen`() {
        val manyRows = (1..120).map { idx ->
            RawUiNode(
                packageName = "com.application.zomato",
                className = "android.widget.TextView",
                text = "Sweet Shop #$idx · Fresh Rasgulla 250g pack ₹${120 + idx} · ${20 + (idx % 20)} mins delivery",
                isClickable = idx % 2 == 0,
                bounds = NodeBounds(24, idx * 40, 1056, idx * 40 + 36),
            )
        }
        val root = RawUiNode(
            packageName = "com.application.zomato",
            className = "androidx.recyclerview.widget.RecyclerView",
            isScrollable = true,
            children = manyRows,
        )

        val pruned = pruner.prune(root)

        assertTrue(
            "Expected estimatedTokens <= 800, got ${pruned.estimatedTokens}",
            pruned.estimatedTokens <= 800,
        )
        assertTrue(pruned.nodes.size <= UiTreePruner.DEFAULT_MAX_NODES)
    }

    @Test
    fun `flags empty or zero clickable screens for screenshot fallback`() {
        val unclickable = RawUiNode(
            packageName = "com.example.canvas",
            className = "android.view.View",
            text = "Rendered canvas",
            isClickable = false,
            bounds = NodeBounds(0, 0, 1080, 1920),
        )

        val pruned = pruner.prune(unclickable)
        assertTrue(pruned.isEmptyOrUnclickable)
        assertTrue(pruner.prune(null).isEmptyOrUnclickable)
    }

    @Test
    fun `keeps later actionable controls when an earlier text node exceeds the character budget`() {
        val tree = RawUiNode(
            packageName = "com.example",
            className = "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(
                    packageName = "com.example",
                    className = "android.widget.TextView",
                    text = "x".repeat(100),
                    bounds = NodeBounds(0, 0, 300, 40),
                ),
                RawUiNode(
                    packageName = "com.example",
                    className = "android.widget.Button",
                    text = "Continue",
                    isClickable = true,
                    bounds = NodeBounds(0, 50, 200, 90),
                ),
            ),
        )

        val pruned = pruner.prune(tree, maxNodes = 10, maxChars = 100)

        assertTrue(pruned.nodes.any { it.text == "Continue" && it.clickable })
        assertEquals(1, pruned.clickableCount)
        assertTrue(pruned.compactText.length <= 100)
    }
}
