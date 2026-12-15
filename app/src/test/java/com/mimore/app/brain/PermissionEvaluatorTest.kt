package com.mimore.app.brain

import com.mimore.app.perception.PrunedUiNode
import org.junit.Assert.assertEquals
import org.junit.Test

class PermissionEvaluatorTest {

    @Test
    fun `allows browsing taps autonomously as LEVEL_1_READ`() {
        val decision = AgentDecision(thought = "Open search bar", action = "tap", nodeId = 1)
        val node = PrunedUiNode(nodeId = 1, cls = "EditText", text = "Search dishes", bounds = "[0,0,100,40]", clickable = true)

        assertEquals(PermissionLevel.LEVEL_1_READ, PermissionEvaluator.classify(decision, node))
    }

    @Test
    fun `requires LEVEL_3_CONFIRM before tapping Send Pay Order or Delete`() {
        val payDecision = AgentDecision(thought = "Complete checkout", action = "tap", nodeId = 4)
        val payNode = PrunedUiNode(nodeId = 4, cls = "Button", text = "Place Order", bounds = "[0,0,100,40]", clickable = true)
        assertEquals(PermissionLevel.LEVEL_3_CONFIRM, PermissionEvaluator.classify(payDecision, payNode))

        val shareDecision = AgentDecision(thought = "Share train tickets pdf", action = "share_file", text = "tickets")
        assertEquals(PermissionLevel.LEVEL_3_CONFIRM, PermissionEvaluator.classify(shareDecision, null, vipAutoApproved = false))
    }

    @Test
    fun `permits LEVEL_2_VIP_AUTO when VIP rule explicitly approves`() {
        val shareDecision = AgentDecision(thought = "Send tickets pdf to Mom", action = "share_file", text = "tickets")
        assertEquals(PermissionLevel.LEVEL_2_VIP_AUTO, PermissionEvaluator.classify(shareDecision, null, vipAutoApproved = true))
    }
}
