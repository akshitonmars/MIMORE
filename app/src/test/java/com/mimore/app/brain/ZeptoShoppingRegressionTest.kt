package com.mimore.app.brain

import com.mimore.app.data.db.MemoryApprovalStatus
import com.mimore.app.data.db.MemoryCategory
import com.mimore.app.data.db.MemoryRecordEntity
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.intelligence.fastpath.DeterministicFastPathEngine
import com.mimore.app.intelligence.knowledge.AndroidKnowledgeEngine
import com.mimore.app.intelligence.knowledge.AppKnowledgeRegistry
import com.mimore.app.intelligence.learning.LearningEngine
import com.mimore.app.intelligence.memory.MemoryProposal
import com.mimore.app.intelligence.memory.MemoryStore
import com.mimore.app.intelligence.retrieval.IntelligenceRetriever
import com.mimore.app.intelligence.verification.ActionVerificationEngine
import com.mimore.app.perception.ActionResult
import com.mimore.app.perception.NodeBounds
import com.mimore.app.perception.PerceptionState
import com.mimore.app.perception.PiiRedactor
import com.mimore.app.perception.RawUiNode
import com.mimore.app.perception.ScrollDirection
import com.mimore.app.perception.SemanticUiAnalyzer
import com.mimore.app.perception.UiSemanticRole
import com.mimore.app.perception.UiTreePruner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for multi-product Zepto shopping workflows:
 * - Dense screen truncation from verbose role tags
 * - Substring misclassification ("Garbage Bag" != cart_button)
 * - Slow loading screen not triggering false FAILED_NO_CHANGE blocking
 * - Fresh live screen observation on every step (never stale cached postScreen)
 */
class ZeptoShoppingRegressionTest {

    private class FakeConfig : BackendConfigSource {
        private val flow = MutableStateFlow(AppPreferencesState(maxStepsCap = 15))
        override val configFlow: StateFlow<AppPreferencesState> = flow
        override fun currentConfig(): AppPreferencesState = flow.value
        override fun updateConfig(transform: (AppPreferencesState) -> AppPreferencesState) {
            flow.value = transform(flow.value)
        }
    }

    private class EmptyMemoryStore : MemoryStore {
        override fun observeManageable(): Flow<List<MemoryRecordEntity>> = MutableStateFlow(emptyList())
        override fun observePendingApprovals(): Flow<List<MemoryRecordEntity>> = MutableStateFlow(emptyList())
        override suspend fun getActiveApproved(nowMs: Long): List<MemoryRecordEntity> = emptyList()
        override suspend fun findByCategoryAndScope(category: MemoryCategory, scopePackage: String): List<MemoryRecordEntity> = emptyList()
        override suspend fun proposeOrReinforce(proposal: MemoryProposal, nowMs: Long): Long? = 1L
        override suspend fun approveMemory(id: Long, nowMs: Long) {}
        override suspend fun rejectMemory(id: Long) {}
        override suspend fun updateMemoryContent(id: Long, newTitle: String, newContent: String, nowMs: Long) {}
        override suspend fun deleteMemory(id: Long) {}
        override suspend fun markUsedAndVerified(ids: List<Long>, verified: Boolean, nowMs: Long) {}
        override suspend fun purgeExpired(nowMs: Long): Int = 0
    }

    @Test
    fun `dense Zepto tree preserves bottom cart bar and avoids misclassifying product names`() {
        val pkg = "com.zeptoconsumerapp"
        val pruner = UiTreePruner(PiiRedactor(), SemanticUiAnalyzer())
        val items = mutableListOf(
            RawUiNode(pkg, "android.widget.TextView", text = "Deliver to Home 560001", isClickable = true, bounds = NodeBounds(20, 80, 700, 140)),
            RawUiNode(pkg, "android.widget.TextView", viewIdResourceName = "$pkg:id/search_bar", text = "Search for products", isClickable = true, bounds = NodeBounds(20, 160, 1060, 240)),
        )
        repeat(24) { idx ->
            val title = if (idx == 0) "Garbage Bag Pack" else "Daily Essential Item #$idx ₹${40 + idx}"
            items += RawUiNode(pkg, "android.widget.TextView", text = title, isClickable = true, bounds = NodeBounds(20, 300 + idx * 60, 700, 355 + idx * 60))
            items += RawUiNode(pkg, "android.widget.Button", text = "Add", isClickable = true, bounds = NodeBounds(760, 300 + idx * 60, 960, 355 + idx * 60))
        }
        items += RawUiNode(pkg, "android.widget.Button", text = "View Cart (2)", isClickable = true, bounds = NodeBounds(40, 2100, 1040, 2220))

        val pruned = pruner.prune(RawUiNode(pkg, "android.widget.FrameLayout", children = items), screenHeightPx = 2400)

        val garbageNode = pruned.nodes.first { it.text == "Garbage Bag Pack" }
        assertFalse(garbageNode.semanticRole == UiSemanticRole.CART_BUTTON.wireValue)
        assertTrue(
            "Bottom View Cart CTA must not be truncated on dense Zepto screen",
            pruned.nodes.any { it.text == "View Cart (2)" && it.semanticRole == UiSemanticRole.CART_BUTTON.wireValue },
        )
    }

    @Test
    fun `multi-product Zepto workflow ignores fast path, tolerates loading transitions, and never acts on stale screens`() = runTest {
        val pkg = "com.zeptoconsumerapp"
        val fastPath = DeterministicFastPathEngine()
        assertNull(fastPath.extractSimpleSearchQuery("Search milk, bread on Zepto"))
        assertNull(fastPath.extractSimpleSearchQuery("Add Amul milk and Britannia bread on Zepto"))

        val pruner = UiTreePruner(PiiRedactor(), SemanticUiAnalyzer())
        val homeScreen = RawUiNode(
            pkg,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(pkg, "android.widget.TextView", viewIdResourceName = "$pkg:id/search_bar", text = "Search Zepto", isClickable = true, bounds = NodeBounds(20, 160, 1060, 240)),
            ),
        )
        val searchPrompt = RawUiNode(
            pkg,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(pkg, "android.widget.EditText", viewIdResourceName = "$pkg:id/search_input", hintText = "Search for over 5000 products", isClickable = true, isEditable = true, bounds = NodeBounds(20, 160, 1060, 240)),
            ),
        )
        val milkResults = RawUiNode(
            pkg,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(pkg, "android.widget.TextView", viewIdResourceName = "$pkg:id/search_bar", text = "milk", isClickable = true, bounds = NodeBounds(20, 160, 1060, 240)),
                RawUiNode(pkg, "android.widget.TextView", text = "Amul Taaza Milk 500ml ₹28", isClickable = true, bounds = NodeBounds(20, 320, 700, 420)),
                RawUiNode(pkg, "android.widget.Button", text = "Add", isClickable = true, bounds = NodeBounds(760, 320, 960, 410)),
            ),
        )
        val milkAddedBreadResults = RawUiNode(
            pkg,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(pkg, "android.widget.TextView", text = "Britannia Brown Bread ₹45", isClickable = true, bounds = NodeBounds(20, 320, 700, 420)),
                RawUiNode(pkg, "android.widget.Button", text = "Add", isClickable = true, bounds = NodeBounds(760, 320, 960, 410)),
                RawUiNode(pkg, "android.widget.Button", text = "View Cart (1)", isClickable = true, bounds = NodeBounds(40, 2100, 1040, 2220)),
            ),
        )
        val bothAddedScreen = RawUiNode(
            pkg,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(pkg, "android.widget.TextView", text = "Britannia Brown Bread ₹45", isClickable = true, bounds = NodeBounds(20, 320, 700, 420)),
                RawUiNode(pkg, "android.widget.Button", text = "- 1 +", isClickable = true, bounds = NodeBounds(760, 320, 960, 410)),
                RawUiNode(pkg, "android.widget.Button", text = "View Cart (2)", isClickable = true, bounds = NodeBounds(40, 2100, 1040, 2220)),
            ),
        )

        var currentRaw = homeScreen
        var captureCount = 0
        val memoryStore = EmptyMemoryStore()
        val pii = PiiRedactor()

        val orchestrator = AgentOrchestrator(
            perceptionGateway = object : ScreenPerceptionGateway {
                override fun captureScreen(): PerceptionState {
                    captureCount++
                    return PerceptionState.Ready(pruner.prune(currentRaw, screenHeightPx = 2400))
                }
                override suspend fun captureCompressedScreenshot(): ByteArray? = null
            },
            actionGateway = object : UiActionGateway {
                override suspend fun tap(nodeId: Int, expectedScreenHash: String?): ActionResult {
                    currentRaw = when {
                        currentRaw === homeScreen -> searchPrompt
                        currentRaw === milkResults -> milkAddedBreadResults
                        currentRaw === milkAddedBreadResults -> bothAddedScreen
                        else -> bothAddedScreen
                    }
                    return ActionResult.Success("Tapped #$nodeId")
                }
                override suspend fun tapNormalizedCoordinates(xPct: Float, yPct: Float, expectedScreenHash: String?) = ActionResult.Failed("N/A")
                override suspend fun typeText(nodeId: Int, text: String, submit: Boolean, expectedScreenHash: String?): ActionResult {
                    currentRaw = milkResults
                    return ActionResult.Success("Typed $text")
                }
                override suspend fun scroll(direction: ScrollDirection, nodeId: Int?, expectedScreenHash: String?) = ActionResult.Success("Scroll")
                override fun back() = ActionResult.Success("Back")
                override fun home() = ActionResult.Success("Home")
            },
            deviceContextGateway = object : DeviceContextGateway {
                override fun collect(foregroundPackage: String) = DeviceContextSnapshot(foregroundPackage = pkg, foregroundAppName = "Zepto")
            },
            inferenceGateway = object : InferenceGateway {
                private var turn = 0
                override suspend fun routeAndInfer(request: ModelRequest): Result<RoutedModelResult> {
                    turn++
                    assertTrue("No actions should be falsely blacklisted on valid progression", request.blockedActions.isEmpty())
                    val decision = when (turn) {
                        1 -> AgentDecision(thought = "Tap Zepto search", action = "tap", nodeId = 1)
                        2 -> AgentDecision(thought = "Search milk", action = "type", nodeId = 1, text = "milk", submit = true)
                        3 -> {
                            assertTrue(request.prunedScreenText.contains("Amul Taaza Milk"))
                            AgentDecision(thought = "Add Amul Milk", action = "tap", nodeId = 3)
                        }
                        4 -> {
                            assertTrue(request.prunedScreenText.contains("Britannia Brown Bread"))
                            AgentDecision(thought = "Add Britannia Bread", action = "tap", nodeId = 2)
                        }
                        else -> AgentDecision(
                            thought = "Added milk and bread to Zepto cart",
                            action = "done",
                            summaryCards = listOf(SummaryCard("Zepto Cart", "Amul Milk + Britannia Bread", "₹73", targetPackage = pkg)),
                        )
                    }
                    return Result.success(RoutedModelResult(decision, "FakeModel", false))
                }
            },
            piiRedactor = pii,
            configSource = FakeConfig(),
            tier0Gateway = object : Tier0Gateway {
                override fun resolvePackageHint(goalOrAppName: String) = pkg
                override suspend fun launchApp(appNameOrPackage: String) = Tier0ActionOutcome(true, "Launched Zepto")
                override suspend fun openSettings(target: String) = Tier0ActionOutcome(true, "Ok")
                override suspend fun shareLocalFile(keywordOrPath: String, targetPackage: String?, caption: String?) = Tier0ActionOutcome(true, "Ok")
            },
            hudGateway = object : HudGateway {
                override fun showHud() {}
                override fun hideHud() {}
                override fun publishState(state: AgentRuntimeState) {}
                override suspend fun requestUserConfirmation(prompt: String, detail: String, decision: AgentDecision) = true
            },
            taskLogSink = object : TaskLogSink {
                override suspend fun startTask(goal: String) = 1L
                override suspend fun recordStep(taskId: Long, step: Int, packageName: String, shortLabel: String, thought: String, action: String, result: String, provider: String) {}
                override suspend fun finishTask(taskId: Long, status: String, summary: String) {}
            },
            librarySink = StubLibrarySink(),
            intelligenceRetriever = IntelligenceRetriever(AndroidKnowledgeEngine(), AppKnowledgeRegistry(), memoryStore, pii),
            verificationEngine = ActionVerificationEngine(),
            learningEngine = LearningEngine(memoryStore, pii),
            memoryStore = memoryStore,
        )

        orchestrator.runTaskLoop(
            goal = "Add Amul milk and Britannia bread on Zepto",
            vipAutoApproved = false,
            maxSteps = 15,
            inputMode = "text",
            stepSettleMs = 0L,
            postActionVerifyMs = 0L,
        )
        orchestrator.awaitBackgroundLearning()

        val finalState = orchestrator.state.value
        assertTrue("Expected Completed, got $finalState", finalState is AgentRuntimeState.Completed)
        // Initial observe-first capture + 5 step captures + 1 fresh completion-verifier capture.
        assertEquals(7, captureCount)
    }
}
