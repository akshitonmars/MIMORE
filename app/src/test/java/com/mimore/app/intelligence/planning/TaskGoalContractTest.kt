package com.mimore.app.intelligence.planning

import com.mimore.app.brain.AgentDecision
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.PrunedUiNode
import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.UiSemanticRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskGoalContractTest {
    @Test
    fun parsesWebsiteNavigationAsWebsiteNotNativeAppLaunch() {
        val goal = TaskGoalContract.parse("Open Amazon website.")
        assertEquals(TaskIntentKind.NAVIGATE_WEBSITE, goal.kind)
        assertEquals("amazon.com", goal.websiteHost)
        assertEquals("https://www.amazon.com", goal.websiteUrl)
    }

    @Test
    fun recognizesAlreadyOpenWebsiteFromVisibleBrowserAddress() {
        val goal = TaskGoalContract.parse("Open Amazon website")
        val screen = screen(
            packageName = "com.android.chrome",
            state = ScreenNavigationState.WEBVIEW_OR_CUSTOM,
            text = "Address bar https://www.amazon.com",
        )
        assertTrue(goal.isDestinationSatisfied(screen))
    }

    @Test
    fun doesNotTreatASearchResultMentioningTheDomainAsAnAlreadyOpenWebsite() {
        val goal = TaskGoalContract.parse("Open Amazon website")
        val screen = screen(
            packageName = "com.android.chrome",
            state = ScreenNavigationState.SEARCH_RESULTS,
            text = "Search results for shopping amazon.in",
        )
        assertFalse(goal.isDestinationSatisfied(screen))
    }

    @Test
    fun parsesTwoDistinctTypesOfBreadAsExactQuota() {
        val goal = TaskGoalContract.parse("Add any two different kinds of bread to the cart")
        assertEquals(TaskIntentKind.ACQUIRE_ITEMS_TO_CART, goal.kind)
        assertEquals("bread", goal.itemQuery)
        assertEquals(2, goal.targetItemCount)
        assertTrue(goal.distinctVariantsRequired)
    }

    @Test
    fun requiresAllMeaningfulQueryTokensToMatchProductTitle() {
        val goal = TaskGoalContract.parse("Add two different types of milk bread to cart")
        val progress = TaskProgressLedger(goal)
        assertTrue(progress.recordVerifiedAdd("Amul Milk Bread"))
        assertFalse(progress.recordVerifiedAdd("Sweet Bun"))
        assertFalse(progress.recordVerifiedAdd("Milk Bun"))
    }

    @Test
    fun pendingAddForcesCartInspectionInsteadOfAddingAnotherProduct() {
        val goal = TaskGoalContract.parse("Add two different types of bread to cart")
        val progress = TaskProgressLedger(goal)
        assertTrue(progress.markPendingAdd("Amul Milk Bread"))
        val screen = screen(
            state = ScreenNavigationState.SEARCH_RESULTS,
            nodes = listOf(
                node(1, "Sweet Bun", UiSemanticRole.TEXT_LABEL),
                node(2, "Add", UiSemanticRole.ADD_TO_CART, clickable = true),
                node(3, "View Cart", UiSemanticRole.CART_BUTTON, clickable = true),
            ),
        )
        val guarded = ActionPreconditionGuard.enforce(
            goal, progress, screen, AgentDecision(action = "tap", nodeId = 2)
        )
        assertEquals("tap", guarded.action)
        assertEquals(3, guarded.nodeId)
    }

    @Test
    fun pendingAddIsConfirmedOnlyWhenItsTitleIsVisibleInCart() {
        val goal = TaskGoalContract.parse("Add two different types of bread to cart")
        val progress = TaskProgressLedger(goal)
        assertTrue(progress.markPendingAdd("Amul Milk Bread"))
        assertFalse(progress.reconcilePendingFromCart(screen(
            state = ScreenNavigationState.SEARCH_RESULTS,
            text = "Amul Milk Bread View Cart",
        )))
        assertTrue(progress.reconcilePendingFromCart(screen(
            state = ScreenNavigationState.CART_OR_REVIEW,
            text = "Amul Milk Bread Bill Summary To Pay",
        )))
        assertEquals(listOf("Amul Milk Bread"), progress.verifiedItems)
        assertEquals(null, progress.pendingItemTitle)
    }

    @Test
    fun cartVerificationDoesNotCombineWordsFromSeparateLineItems() {
        val goal = TaskGoalContract.parse("Add one type of bread to cart")
        val progress = TaskProgressLedger(goal)
        assertTrue(progress.recordVerifiedAdd("Harvest Gold Bread"))
        val cart = screen(
            state = ScreenNavigationState.CART_OR_REVIEW,
            text = "Harvest Gold Biscuit Amul Milk Bread Bill Summary",
        )
        assertFalse(goal.cartContentsVerified(progress, cart))
    }

    @Test
    fun verifiedQuotaForcesCartButtonInsteadOfAnotherAdd() {
        val goal = TaskGoalContract.parse("Add two different types of bread to cart")
        val progress = TaskProgressLedger(goal)
        assertTrue(progress.recordVerifiedAdd("Amul Milk Bread"))
        assertTrue(progress.recordVerifiedAdd("Harvest Gold Bread"))
        assertTrue(progress.quotaMet)

        val screen = screen(
            state = ScreenNavigationState.SEARCH_RESULTS,
            nodes = listOf(
                node(1, "Sweet Bun", UiSemanticRole.TEXT_LABEL),
                node(2, "Add", UiSemanticRole.ADD_TO_CART, clickable = true),
                node(3, "View Cart", UiSemanticRole.CART_BUTTON, clickable = true),
            ),
        )
        val guarded = ActionPreconditionGuard.enforce(goal, progress, screen, AgentDecision(action = "tap", nodeId = 2))
        assertEquals("tap", guarded.action)
        assertEquals(3, guarded.nodeId)
    }

    @Test
    fun doesNotCountUnknownTitlesAndDoesNotOverrideAddTapWithScroll() {
        val goal = TaskGoalContract.parse("Add two types of bread to cart")
        val progress = TaskProgressLedger(goal)
        assertFalse(progress.recordVerifiedAdd(""))
        val screen = screen(
            state = ScreenNavigationState.SEARCH_RESULTS,
            nodes = listOf(
                node(1, "Coca-Cola Diet Coke Soft Drink", UiSemanticRole.TEXT_LABEL),
                node(2, "Add", UiSemanticRole.ADD_TO_CART, clickable = true),
            ),
        )
        // v0.5.2: category scroll override removed so valid ADD taps execute directly.
        val guarded = ActionPreconditionGuard.enforce(goal, progress, screen, AgentDecision(action = "tap", nodeId = 2))
        assertEquals("tap", guarded.action)
        assertEquals(2, guarded.nodeId)
        assertFalse(progress.quotaMet)
    }

    @Test
    fun navigationGoalDoesNotBecomeSearchInsideDestination() {
        val goal = TaskGoalContract.parse("Open Amazon website")
        val screen = screen(
            state = ScreenNavigationState.HOME_FEED,
            nodes = listOf(node(1, "Search Amazon", UiSemanticRole.SEARCH_TRIGGER, clickable = true)),
        )
        val guarded = ActionPreconditionGuard.enforce(
            goal,
            TaskProgressLedger(goal),
            screen,
            AgentDecision(action = "tap", nodeId = 1, text = "Amazon"),
        )
        assertEquals("ask_user", guarded.action)
    }

    @Test
    fun rejectsDoneWhenRequestedLineItemsAreNotVisibleInCart() {
        val goal = TaskGoalContract.parse("Add two different types of bread to cart")
        val progress = TaskProgressLedger(goal)
        assertTrue(progress.recordVerifiedAdd("Amul Milk Bread"))
        assertTrue(progress.recordVerifiedAdd("Harvest Gold Bread"))
        val screen = screen(
            state = ScreenNavigationState.CART_OR_REVIEW,
            text = "View Cart Bill Summary To Pay ₹120",
        )
        val guarded = ActionPreconditionGuard.enforce(
            goal, progress, screen, AgentDecision(action = "done")
        )
        assertEquals("ask_user", guarded.action)
    }

    @Test
    fun allowsDoneOnlyWhenAllRequestedProductsAreVisibleInCart() {
        val goal = TaskGoalContract.parse("Add two different types of bread to cart")
        val progress = TaskProgressLedger(goal)
        assertTrue(progress.recordVerifiedAdd("Amul Milk Bread"))
        assertTrue(progress.recordVerifiedAdd("Harvest Gold Bread"))
        val screen = screen(
            state = ScreenNavigationState.CART_OR_REVIEW,
            text = "Amul Milk Bread Harvest Gold Bread Bill Summary To Pay ₹120",
        )
        assertTrue(goal.cartContentsVerified(progress, screen))
        val guarded = ActionPreconditionGuard.enforce(
            goal, progress, screen, AgentDecision(action = "done")
        )
        assertEquals("done", guarded.action)
    }

    @Test
    fun allowsReadOnlyScrollingInsideCartAfterQuotaIsMet() {
        val goal = TaskGoalContract.parse("Add two types of bread to cart")
        val progress = TaskProgressLedger(goal)
        assertTrue(progress.recordVerifiedAdd("Amul Milk Bread"))
        assertTrue(progress.recordVerifiedAdd("Harvest Gold Bread"))
        val screen = screen(
            state = ScreenNavigationState.CART_OR_REVIEW,
            nodes = emptyList(),
        )
        val guarded = ActionPreconditionGuard.enforce(
            goal, progress, screen, AgentDecision(action = "scroll", direction = "down")
        )
        assertEquals("scroll", guarded.action)
    }

    @Test
    fun blocksNativeAppLaunchWhenTheGoalExplicitlyRequestsAWebsite() {
        val goal = TaskGoalContract.parse("Open the Amazon website")
        val screen = screen(
            state = ScreenNavigationState.HOME_FEED,
            text = "Chrome new tab",
        )
        val guarded = ActionPreconditionGuard.enforce(
            goal,
            TaskProgressLedger(goal),
            screen,
            AgentDecision(action = "open_app", text = "in.amazon.mShop.android.shopping"),
        )
        assertEquals("ask_user", guarded.action)
    }

    @Test
    fun blocksOpeningAnotherBrowserTabForSingleDestinationGoal() {
        val goal = TaskGoalContract.parse("Open Amazon website")
        val screen = screen(
            state = ScreenNavigationState.WEBVIEW_OR_CUSTOM,
            nodes = listOf(node(1, "New tab", UiSemanticRole.UNKNOWN, clickable = true)),
        )
        val guarded = ActionPreconditionGuard.enforce(
            goal,
            TaskProgressLedger(goal),
            screen,
            AgentDecision(action = "tap", nodeId = 1),
        )
        assertEquals("ask_user", guarded.action)
    }

    @Test
    fun checkoutIsNotAllowedWhenOnlyCartInspectionWasRequested() {
        val goal = TaskGoalContract.parse("Add bread to cart")
        val progress = TaskProgressLedger(goal)
        val screen = screen(
            state = ScreenNavigationState.CART_OR_REVIEW,
            nodes = listOf(node(1, "Checkout", UiSemanticRole.CHECKOUT_CTA, clickable = true)),
        )
        val guarded = ActionPreconditionGuard.enforce(goal, progress, screen, AgentDecision(action = "tap", nodeId = 1))
        assertEquals("ask_user", guarded.action)
    }

    private fun screen(
        packageName: String = "com.android.chrome",
        state: ScreenNavigationState,
        text: String = "",
        nodes: List<PrunedUiNode> = emptyList(),
    ) = PrunedScreen(
        packageName = packageName,
        nodes = nodes,
        nodeTargets = emptyMap(),
        compactText = text.ifBlank { nodes.joinToString(" ") { it.text.orEmpty() } },
        screenHash = "hash",
        structuralFingerprint = "fingerprint",
        clickableCount = nodes.count { it.clickable },
        estimatedTokens = 20,
        navigationState = state,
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
        bounds = "[0,0,10,10]",
        clickable = clickable,
        semanticRole = role.wireValue,
    )
}
