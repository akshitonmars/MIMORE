package com.mimore.app.perception

import com.mimore.app.brain.AgentDecision
import com.mimore.app.brain.AgentOrchestrator
import com.mimore.app.brain.LoopDecision
import com.mimore.app.intelligence.planning.LoopDetectionEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V054PrimitivesTest {

    @Test
    fun `detects Play Store Pending and Cancel with disabled Open as install in progress`() {
        val screen = PrunedScreen(
            packageName = "com.android.vending",
            nodes = listOf(
                PrunedUiNode(1, "TextView", text = "Pending…", bounds = "[40,500,300,560]"),
                PrunedUiNode(2, "Button", text = "Cancel", bounds = "[40,600,480,700]", clickable = true),
                PrunedUiNode(3, "Button", text = "Open", bounds = "[520,600,1040,700]", clickable = true, enabled = false),
            ),
            nodeTargets = emptyMap(),
            compactText = "",
            screenHash = "ps1",
            structuralFingerprint = "psf1",
            clickableCount = 1,
            estimatedTokens = 10,
        )
        assertTrue(AgentOrchestrator.isInstallInProgressScreen(screen))
    }

    @Test
    fun `LoopGuard never hijacks home_feed or address chrome nodes and never repeats forced tap on same screen`() {
        val engine = LoopDetectionEngine()
        engine.recordSubmittedSearch("com.zeptoconsumerapp", "milk bread")

        val homeScreen = PrunedScreen(
            packageName = "com.zeptoconsumerapp",
            nodes = listOf(
                PrunedUiNode(12, "ViewGroup", desc = "Deliver to home", resId = "eta-address-details", bounds = "[20,80,700,160]", clickable = true),
                PrunedUiNode(20, "Button", text = "Home", bounds = "[0,2200,250,2350]", clickable = true, semanticRole = UiSemanticRole.NAV_TAB.wireValue),
                PrunedUiNode(30, "TextView", text = "Search", bounds = "[40,220,900,300]", clickable = true, semanticRole = UiSemanticRole.SEARCH_TRIGGER.wireValue),
            ),
            nodeTargets = emptyMap(),
            compactText = "",
            screenHash = "zepto_home",
            structuralFingerprint = "z_fp",
            clickableCount = 3,
            estimatedTokens = 20,
            navigationState = ScreenNavigationState.HOME_FEED,
            screenHeightPx = 2400,
        )
        val searchDecision = AgentDecision(action = "tap", nodeId = 30)
        assertNull(engine.evaluateLoop(homeScreen, searchDecision, "tap#30", "Add milk bread to cart"))

        val resultsScreen = homeScreen.copy(
            navigationState = ScreenNavigationState.SEARCH_RESULTS,
            nodes = listOf(
                PrunedUiNode(12, "ViewGroup", desc = "milk bread address", resId = "eta-address-details", bounds = "[20,80,700,160]", clickable = true),
                PrunedUiNode(30, "TextView", text = "Search", bounds = "[40,220,900,300]", clickable = true, semanticRole = UiSemanticRole.SEARCH_TRIGGER.wireValue),
                PrunedUiNode(40, "TextView", text = "Amul Milk Bread 400g", bounds = "[40,500,900,620]", clickable = true, semanticRole = UiSemanticRole.LIST_ITEM.wireValue),
            ),
        )
        val first = engine.evaluateLoop(resultsScreen, searchDecision, "tap#30", "Add milk bread to cart")
        assertTrue(first is LoopDecision.ForceRecovery)
        assertEquals(40, (first as LoopDecision.ForceRecovery).fallbackAction?.nodeId)
        // Second time on same screen hash must NOT repeat forced tap#40.
        assertNull(engine.evaluateLoop(resultsScreen, searchDecision, "tap#30", "Add milk bread to cart"))
    }

    @Test
    fun `SemanticUiAnalyzer classifies keyboard search as search_input and sparse search screen as loading`() {
        val analyzer = SemanticUiAnalyzer()
        val kbSearch = analyzer.assessScreen(
            packageName = "com.zeptoconsumerapp",
            nodes = listOf(
                PrunedUiNode(1, "EditText", hint = "Search products", bounds = "[100,120,900,220]", clickable = true, editable = true, semanticRole = UiSemanticRole.SEARCH_INPUT.wireValue),
                PrunedUiNode(2, "TextView", text = "Cart promo", bounds = "[40,1200,900,1300]"),
            ),
            isLoading = false,
            keyboardOpen = true,
            screenHeightPx = 2400,
        )
        assertEquals(ScreenNavigationState.SEARCH_INPUT, kbSearch.navigationState)

        val sparseLoading = analyzer.assessScreen(
            packageName = "com.zeptoconsumerapp",
            nodes = listOf(
                PrunedUiNode(1, "ImageButton", desc = "Back", bounds = "[0,100,120,220]", clickable = true),
                PrunedUiNode(2, "ImageButton", desc = "Clear", bounds = "[900,100,1020,220]", clickable = true),
                PrunedUiNode(3, "TextView", text = "milk bread", bounds = "[140,120,700,200]"),
            ),
            isLoading = false,
            keyboardOpen = false,
            screenHeightPx = 2400,
        )
        assertEquals(ScreenNavigationState.LOADING, sparseLoading.navigationState)
        assertFalse(sparseLoading.dialogKind == ScreenDialogKind.INFORMATIONAL)
    }

    @Test
    fun `OcrLabelEnricher masks soft keyboard keys when keyboardOpen is true`() {
        val pruner = UiTreePruner(PiiRedactor())
        val enricher = OcrLabelEnricher(PiiRedactor(), pruner)
        val empty = pruner.prune(null, screenWidthPx = 1080, screenHeightPx = 2400, keyboardOpen = true)
        val enriched = enricher.enrichWithElements(
            empty,
            listOf(
                OcrTextElement("Search milk", NodeBounds(80, 300, 700, 380)),
                OcrTextElement("QWERTY", NodeBounds(100, 1700, 900, 1800)),
                OcrTextElement("?123", NodeBounds(40, 2100, 200, 2200)),
            ),
        )
        assertTrue(enriched.compactText.contains("Search milk"))
        assertFalse(enriched.compactText.contains("QWERTY"))
        assertFalse(enriched.compactText.contains("?123"))
    }
}
