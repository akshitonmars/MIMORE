package com.mimore.app.brain

import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.PrunedUiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionStateTrackerTest {

    private fun screen(
        fingerprint: String = "fp-1",
        hash: String = "h-1",
        scrollable: Boolean = true,
    ): PrunedScreen {
        return PrunedScreen(
            packageName = "com.application.zomato",
            nodes = listOf(
                PrunedUiNode(
                    nodeId = 1,
                    cls = "EditText",
                    text = "Search",
                    bounds = "[0,0,100,40]",
                    clickable = true,
                    scrollable = scrollable,
                ),
            ),
            nodeTargets = emptyMap(),
            compactText = "PKG:com.application.zomato",
            screenHash = hash,
            structuralFingerprint = fingerprint,
            clickableCount = 1,
            estimatedTokens = 10,
        )
    }

    @Test
    fun `blocks repeated failed action and forces recovery then graceful stop`() {
        val tracker = ExecutionStateTracker()
        val scr = screen()
        val badTap = AgentDecision(thought = "Tap search", action = "tap", nodeId = 1)

        tracker.onScreenObserved(scr)
        val rec1 = tracker.recordOutcome(1, scr, badTap, succeeded = false, "Node not clickable")
        assertEquals(null, rec1)
        assertTrue(tracker.blockedActionsFor(scr).contains("tap#1"))

        val eval1 = tracker.evaluateProposedAction(scr, badTap)
        assertTrue(eval1 is LoopDecision.ForceRecovery)

        val eval2 = tracker.evaluateProposedAction(scr, badTap)
        assertTrue(eval2 is LoopDecision.ForceRecovery)

        val eval3 = tracker.evaluateProposedAction(scr, badTap)
        assertTrue(eval3 is LoopDecision.GracefulStop)
    }

    @Test
    fun `recovers from repeated scrolls when the screen does not change`() {
        val tracker = ExecutionStateTracker()
        val scr = screen()
        val scrollDown = AgentDecision(thought = "Scroll down", action = "scroll", direction = "down")

        tracker.onScreenObserved(scr)
        tracker.recordOutcome(1, scr, scrollDown, succeeded = true, "Scrolled DOWN")
        tracker.onScreenObserved(scr)
        tracker.recordOutcome(2, scr, scrollDown, succeeded = true, "Scrolled DOWN")
        tracker.onScreenObserved(scr)

        val evaluation = tracker.evaluateProposedAction(scr, scrollDown)
        assertTrue(evaluation is LoopDecision.ForceRecovery)
        assertEquals(AgentActionType.BACK, (evaluation as LoopDecision.ForceRecovery).fallbackAction?.actionType)
    }

    @Test
    fun `blocks a failed scroll and recovers with back instead of scrolling again`() {
        val tracker = ExecutionStateTracker()
        val scr = screen()
        val scrollDown = AgentDecision(thought = "Scroll down", action = "scroll", direction = "down")

        tracker.onScreenObserved(scr)
        tracker.recordOutcome(1, scr, scrollDown, succeeded = false, "Scroll failed")

        assertTrue(tracker.blockedActionsFor(scr).contains("scroll:down"))
        val evaluation = tracker.evaluateProposedAction(scr, scrollDown)
        assertTrue(evaluation is LoopDecision.ForceRecovery)
        assertEquals(AgentActionType.BACK, (evaluation as LoopDecision.ForceRecovery).fallbackAction?.actionType)
    }

    @Test
    fun `allows promo dismiss only once per screen fingerprint`() {
        val tracker = ExecutionStateTracker()
        val scr = screen(fingerprint = "promo-fp")

        assertTrue(tracker.shouldTryPromoDismiss(scr))
        tracker.markPromoDismissed(scr)
        assertFalse(tracker.shouldTryPromoDismiss(scr))
    }

    @Test
    fun `detects 2-step ping-pong cycle and blocks repeat of tried action`() {
        val tracker = ExecutionStateTracker()
        val screenA = screen(fingerprint = "fp-a", hash = "hash-a")
        val screenB = screen(fingerprint = "fp-b", hash = "hash-b")
        val tap1 = AgentDecision(thought = "Tap item", action = "tap", nodeId = 1)
        val goBack = AgentDecision(thought = "Back", action = "back")

        tracker.onScreenObserved(screenA)
        tracker.recordOutcome(1, screenA, tap1, succeeded = true, "Opened detail")
        tracker.onScreenObserved(screenB)
        tracker.recordOutcome(2, screenB, goBack, succeeded = true, "Went back")
        tracker.onScreenObserved(screenA)

        val eval = tracker.evaluateProposedAction(screenA, tap1)
        assertTrue(eval is LoopDecision.ForceRecovery)
        assertTrue(tracker.loopGuardTriggerCount >= 1)
        assertEquals(AgentActionType.SCROLL, (eval as LoopDecision.ForceRecovery).fallbackAction?.actionType)
    }

    @Test
    fun `formats app labels cleanly and detects search-only goals`() {
        assertEquals("Zepto", com.mimore.app.overlay.AppLabelResolver.fallbackHumanLabel("com.zeptoconsumerapp"))
        assertEquals("Home", com.mimore.app.overlay.AppLabelResolver.fallbackHumanLabel("com.android.systemui"))
        assertEquals("Zepto", com.mimore.app.overlay.AppLabelResolver.sanitizeLabelText("Zeptoconsumera"))

        val searchOnly = com.mimore.app.intelligence.planning.TaskGoalContract.parse("go to zepto and search for chocolate")
        assertEquals(com.mimore.app.intelligence.planning.TaskIntentKind.SEARCH_IN_APP, searchOnly.kind)
        assertTrue(searchOnly.isSearchOnlyGoal)
        assertEquals("chocolate", searchOnly.itemQuery)

        val cartGoal = com.mimore.app.intelligence.planning.TaskGoalContract.parse("go to zepto and add chocolate to cart")
        assertEquals(com.mimore.app.intelligence.planning.TaskIntentKind.ACQUIRE_ITEMS_TO_CART, cartGoal.kind)
        assertFalse(cartGoal.isSearchOnlyGoal)
    }

    @Test
    fun `resets stall counter when screen structural fingerprint changes`() {
        val tracker = ExecutionStateTracker()
        val scr1 = screen(fingerprint = "fp-1", hash = "h-1")
        val scr2 = screen(fingerprint = "fp-2", hash = "h-2")
        val tap = AgentDecision(thought = "Tap item", action = "tap", nodeId = 1)

        tracker.onScreenObserved(scr1)
        tracker.recordOutcome(1, scr1, tap, succeeded = true, "Tapped")
        tracker.onScreenObserved(scr1)
        tracker.recordOutcome(2, scr1, tap, succeeded = true, "Tapped")
        tracker.onScreenObserved(scr1)
        assertTrue(tracker.isInStallOrLoop)

        tracker.onScreenObserved(scr2)
        assertFalse(tracker.isInStallOrLoop)
    }
}
