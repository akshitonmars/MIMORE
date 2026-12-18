package com.mimore.app.intelligence.verification

import com.mimore.app.brain.AgentDecision
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.PrunedUiNode
import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.UiSemanticRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionVerificationEngineTest {
    private val engine = ActionVerificationEngine()

    @Test
    fun genericScreenChangeDoesNotVerifyAnAddToCartMutation() {
        val pre = screen("before", listOf(
            node(1, "Harvest Gold Bread", UiSemanticRole.TEXT_LABEL),
            node(2, "Add", UiSemanticRole.ADD_TO_CART, clickable = true),
            node(3, "View Cart (1)", UiSemanticRole.CART_BUTTON, clickable = true),
        ))
        val post = screen("after", listOf(
            node(1, "Harvest Gold Bread", UiSemanticRole.TEXT_LABEL),
            node(2, "Add", UiSemanticRole.ADD_TO_CART, clickable = true),
            node(3, "View Cart (1)", UiSemanticRole.CART_BUTTON, clickable = true),
            node(4, "Sort by popularity", UiSemanticRole.TEXT_LABEL),
        ))
        val target = pre.nodes.first { it.nodeId == 2 }
        val decision = AgentDecision(action = "tap", nodeId = 2)
        val expectation = engine.buildExpectation(decision, target, pre, isCartTask = true)
        val result = engine.verify(pre, decision, expectation, true, "Tapped Add", post)

        assertFalse(expectation.expectedProductTitle.isNullOrBlank())
        assertEquals(VerificationStatus.PARTIAL, result.status)
        assertFalse(result.succeededAndVerified)
    }

    @Test
    fun increasedCartCounterVerifiesAnAddToCartMutation() {
        val pre = screen("before", listOf(
            node(1, "Amul Milk Bread", UiSemanticRole.TEXT_LABEL),
            node(2, "Add", UiSemanticRole.ADD_TO_CART, clickable = true),
            node(3, "View Cart (1)", UiSemanticRole.CART_BUTTON, clickable = true),
        ))
        val post = screen("after", listOf(
            node(1, "Amul Milk Bread", UiSemanticRole.TEXT_LABEL),
            node(2, "Added", UiSemanticRole.ACTION_BUTTON, clickable = true),
            node(3, "View Cart (2)", UiSemanticRole.CART_BUTTON, clickable = true),
        ))
        val decision = AgentDecision(action = "tap", nodeId = 2)
        val target = pre.nodes.first { it.nodeId == 2 }
        val expectation = engine.buildExpectation(decision, target, pre, isCartTask = true)
        val result = engine.verify(pre, decision, expectation, true, "Tapped Add", post)

        assertEquals(VerificationStatus.VERIFIED, result.status)
        assertTrue(result.summary.contains("cart count increased"))
    }

    @Test
    fun visibleAddedToCartConfirmationVerifiesTheMutation() {
        val pre = screen("before", listOf(
            node(1, "Amul Milk Bread", UiSemanticRole.TEXT_LABEL),
            node(2, "Add", UiSemanticRole.ADD_TO_CART, clickable = true),
        ))
        val post = screen("after", emptyList(), "Amul Milk Bread Added to cart")
        val decision = AgentDecision(action = "tap", nodeId = 2)
        val target = pre.nodes.first { it.nodeId == 2 }
        val result = engine.verify(pre, decision, engine.buildExpectation(decision, target, pre, isCartTask = true), true, "Tapped Add", post)

        assertEquals(VerificationStatus.VERIFIED, result.status)
        assertTrue(result.summary.contains("requested product and add confirmation"))
    }

    private fun screen(
        hash: String,
        nodes: List<PrunedUiNode>,
        text: String = "",
    ) = PrunedScreen(
        packageName = "com.example.shop",
        nodes = nodes,
        nodeTargets = emptyMap(),
        compactText = text.ifBlank { nodes.joinToString(" ") { it.text.orEmpty() } },
        screenHash = hash,
        structuralFingerprint = hash,
        clickableCount = nodes.count { it.clickable },
        estimatedTokens = 40,
        navigationState = ScreenNavigationState.SEARCH_RESULTS,
    )

    private fun node(
        id: Int,
        text: String,
        role: UiSemanticRole,
        clickable: Boolean = false,
    ) = PrunedUiNode(
        nodeId = id,
        cls = if (clickable) "Button" else "TextView",
        text = text,
        bounds = "[0,0,100,40]",
        clickable = clickable,
        semanticRole = role.wireValue,
    )
}
