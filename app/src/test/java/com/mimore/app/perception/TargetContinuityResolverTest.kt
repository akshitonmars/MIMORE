package com.mimore.app.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TargetContinuityResolverTest {

    private val pruner = UiTreePruner(PiiRedactor(), SemanticUiAnalyzer())

    @Test
    fun `matches YouTube video target even when preview timer ticks mutate screenHash`() {
        val pkg = "com.google.android.youtube"
        val preTree = RawUiNode(
            pkg,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(pkg, "android.widget.TextView", viewIdResourceName = "$pkg:id/search_bar", text = "ashke video", isClickable = true, bounds = NodeBounds(20, 80, 1000, 170)),
                RawUiNode(pkg, "android.widget.LinearLayout", viewIdResourceName = "$pkg:id/video_card", contentDescription = "Ashke Official Full Video Song - 3 minutes 12 seconds", isClickable = true, bounds = NodeBounds(20, 220, 1060, 760)),
                RawUiNode(pkg, "android.widget.TextView", viewIdResourceName = "$pkg:id/preview_timer", text = "0:02", isClickable = false, bounds = NodeBounds(900, 680, 1020, 730)),
            ),
        )
        val postTree = RawUiNode(
            pkg,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(pkg, "android.widget.TextView", viewIdResourceName = "$pkg:id/search_bar", text = "ashke video", isClickable = true, bounds = NodeBounds(20, 80, 1000, 170)),
                RawUiNode(pkg, "android.widget.LinearLayout", viewIdResourceName = "$pkg:id/video_card", contentDescription = "Ashke Official Full Video Song - 3 minutes 12 seconds", isClickable = true, bounds = NodeBounds(20, 220, 1060, 760)),
                RawUiNode(pkg, "android.widget.TextView", viewIdResourceName = "$pkg:id/preview_timer", text = "0:05", isClickable = false, bounds = NodeBounds(900, 680, 1020, 730)),
            ),
        )

        val preScreen = pruner.prune(preTree, screenHeightPx = 2400)
        val freshScreen = pruner.prune(postTree, screenHeightPx = 2400)

        assertTrue(preScreen.screenHash != freshScreen.screenHash)
        val result = TargetContinuityResolver.verifyAndResolve(
            plannedScreen = preScreen,
            plannedNodeId = 2,
            expectedScreenHash = preScreen.screenHash,
            freshScreen = freshScreen,
        )

        assertTrue(result is TargetContinuityResult.Matched)
        assertEquals(2, (result as TargetContinuityResult.Matched).resolvedNodeId)
    }

    @Test
    fun `remaps target nodeId when dynamic chip inserted above shifts node ordering`() {
        val pkg = "com.google.android.youtube"
        val preTree = RawUiNode(
            pkg,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(pkg, "android.widget.LinearLayout", viewIdResourceName = "$pkg:id/video_card", contentDescription = "Ashke Full Video", isClickable = true, bounds = NodeBounds(20, 240, 1060, 760)),
            ),
        )
        val freshTree = RawUiNode(
            pkg,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(pkg, "android.widget.Button", text = "Shorts", isClickable = true, bounds = NodeBounds(20, 150, 200, 210)),
                RawUiNode(pkg, "android.widget.LinearLayout", viewIdResourceName = "$pkg:id/video_card", contentDescription = "Ashke Full Video", isClickable = true, bounds = NodeBounds(20, 240, 1060, 760)),
            ),
        )

        val preScreen = pruner.prune(preTree)
        val freshScreen = pruner.prune(freshTree)

        val result = TargetContinuityResolver.verifyAndResolve(
            plannedScreen = preScreen,
            plannedNodeId = 1,
            expectedScreenHash = preScreen.screenHash,
            freshScreen = freshScreen,
        )

        assertTrue(result is TargetContinuityResult.Matched)
        val matched = result as TargetContinuityResult.Matched
        assertEquals(2, matched.resolvedNodeId)
        assertTrue(matched.remapped)
    }

    @Test
    fun `detects genuine drift when modal or different app takes over`() {
        val ytScreen = pruner.prune(
            RawUiNode(
                "com.google.android.youtube",
                "android.widget.FrameLayout",
                children = listOf(
                    RawUiNode("com.google.android.youtube", "android.widget.Button", text = "Play Ashke", isClickable = true, bounds = NodeBounds(20, 300, 500, 420)),
                ),
            ),
        )
        val otherDialog = pruner.prune(
            RawUiNode(
                "com.google.android.youtube",
                "android.widget.FrameLayout",
                children = listOf(
                    RawUiNode("com.google.android.youtube", "android.widget.TextView", text = "Limited time offer! Subscribe now", isClickable = false, bounds = NodeBounds(40, 500, 1000, 620)),
                    RawUiNode("com.google.android.youtube", "android.widget.Button", text = "Not now", isClickable = true, bounds = NodeBounds(200, 800, 500, 900)),
                ),
            ),
        )

        val result = TargetContinuityResolver.verifyAndResolve(
            plannedScreen = ytScreen,
            plannedNodeId = 1,
            expectedScreenHash = ytScreen.screenHash,
            freshScreen = otherDialog,
        )

        assertTrue(result is TargetContinuityResult.Drifted)
    }
}
