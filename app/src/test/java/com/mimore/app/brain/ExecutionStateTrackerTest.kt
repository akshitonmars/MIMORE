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
