package com.mimore.app.perception

import com.mimore.app.brain.AgentDecision
import com.mimore.app.intelligence.verification.ActionVerificationEngine
import com.mimore.app.intelligence.verification.VerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V053PrimitivesTest {

    private val pruner = UiTreePruner(PiiRedactor())

    @Test
    fun `never assigns #id numbers to static non-clickable text and emits TEXT lines`() {
        val pkg = "com.whatsapp"
        val root = RawUiNode(
            packageName = pkg,
            className = "android.widget.FrameLayout",
            bounds = NodeBounds(0, 0, 1080, 2400),
            children = listOf(
                RawUiNode(pkg, "android.widget.TextView", text = "Forward to…", isClickable = false, bounds = NodeBounds(120, 120, 600, 180)),
                RawUiNode(pkg, "android.widget.ImageButton", contentDescription = "Search", isClickable = true, bounds = NodeBounds(900, 110, 1020, 190)),
            ),
        )
        val pruned = pruner.prune(root, screenWidthPx = 1080, screenHeightPx = 2400)
        assertTrue(pruned.compactText.contains("TEXT: \"Forward to…\""))
        assertFalse(pruned.compactText.contains("#1 TextView \"Forward to…\""))
        assertTrue(pruned.compactText.contains("#1 ImageButton"))
        assertEquals(1, pruned.nodeTargets.size)
    }

    @Test
    fun `ADD binder never grabs Increase quantity from adjacent stepper`() {
        val pkg = "com.grofers.customerapp"
        val grid = RawUiNode(
            packageName = pkg,
            className = "android.widget.LinearLayout",
            bounds = NodeBounds(0, 300, 1080, 900),
            children = listOf(
                RawUiNode(pkg, "android.widget.TextView", text = "Increase quantity", bounds = NodeBounds(100, 500, 360, 560)),
                RawUiNode(pkg, "android.widget.Button", text = "ADD", isClickable = true, bounds = NodeBounds(760, 500, 960, 560)),
            ),
        )
        val pruned = pruner.prune(grid, screenWidthPx = 1080, screenHeightPx = 2400)
        assertFalse(pruned.compactText.contains("ADD (Increase quantity)"))
    }

    @Test
    fun `stepper quantity transition is verified immediately as VERIFIED`() {
        val engine = ActionVerificationEngine()
        val pre = PrunedScreen(
            packageName = "com.grofers.customerapp",
            nodes = listOf(
                PrunedUiNode(1, "Button", text = "ADD", bounds = "[0,0,100,50]", clickable = true, semanticRole = UiSemanticRole.ADD_TO_CART.wireValue),
            ),
            nodeTargets = emptyMap(),
            compactText = "#1 Button \"ADD\"",
            screenHash = "pre",
            structuralFingerprint = "fp1",
            clickableCount = 1,
            estimatedTokens = 10,
        )
        val post = pre.copy(
            nodes = listOf(
                PrunedUiNode(1, "TextView", text = "quantity 1", bounds = "[0,0,100,50]", clickable = false),
                PrunedUiNode(2, "ImageButton", desc = "Increase quantity", bounds = "[100,0,150,50]", clickable = true),
            ),
            compactText = "TEXT: \"quantity 1\"\n#2 ImageButton desc=\"Increase quantity\"",
            screenHash = "post",
            structuralFingerprint = "fp2",
        )
        val decision = AgentDecision(action = "tap", nodeId = 1)
        val exp = engine.buildExpectation(decision, pre.nodes[0], pre, isCartTask = true)
        val result = engine.verify(pre, decision, exp, executionSucceeded = true, executionDetail = "Tapped", postScreen = post)
        assertEquals(VerificationStatus.VERIFIED, result.status)
    }
}
