package com.mimore.app.brain

import com.mimore.app.data.db.MemoryApprovalStatus
import com.mimore.app.data.db.MemoryCategory
import com.mimore.app.data.db.MemoryRecordEntity
import com.mimore.app.data.prefs.AppPreferencesState
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.intelligence.knowledge.AndroidKnowledgeEngine
import com.mimore.app.intelligence.knowledge.AppKnowledgeRegistry
import com.mimore.app.intelligence.learning.LearningEngine
import com.mimore.app.intelligence.memory.MemoryProposal
import com.mimore.app.intelligence.memory.MemoryStore
import com.mimore.app.intelligence.retrieval.IntelligenceRetriever
import com.mimore.app.intelligence.verification.ActionVerificationEngine
import com.mimore.app.perception.ActionResult
import com.mimore.app.perception.PerceptionState
import com.mimore.app.perception.PiiRedactor
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.PrunedUiNode
import com.mimore.app.perception.ScreenDialogKind
import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.ScrollDirection
import com.mimore.app.perception.UiSemanticRole
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrchestratorVerificationAndRecoveryIntegrationTest {

    private class FakeConfig(initial: AppPreferencesState = AppPreferencesState()) : BackendConfigSource {
        private val flow = MutableStateFlow(initial)
        override val configFlow: StateFlow<AppPreferencesState> = flow
        override fun currentConfig(): AppPreferencesState = flow.value
        override fun updateConfig(transform: (AppPreferencesState) -> AppPreferencesState) {
            flow.value = transform(flow.value)
        }
    }

    private class FakeMemoryStore : MemoryStore {
        val entries = mutableListOf<MemoryRecordEntity>()
        private var nextId = 1L

        override fun observeManageable(): Flow<List<MemoryRecordEntity>> = MutableStateFlow(entries.toList())
        override fun observePendingApprovals(): Flow<List<MemoryRecordEntity>> = MutableStateFlow(emptyList())
        override suspend fun getActiveApproved(nowMs: Long): List<MemoryRecordEntity> =
            entries.filter { it.userApproved && it.approvalStatus == MemoryApprovalStatus.APPROVED.wireValue }
        override suspend fun findByCategoryAndScope(category: MemoryCategory, scopePackage: String): List<MemoryRecordEntity> =
            entries.filter { it.category == category.wireValue && it.scopePackage == scopePackage }
        override suspend fun proposeOrReinforce(proposal: MemoryProposal, nowMs: Long): Long? {
            val id = nextId++
            val approval = if (proposal.requiresUserApproval || proposal.isSensitive) MemoryApprovalStatus.PENDING_APPROVAL else MemoryApprovalStatus.APPROVED
            entries += MemoryRecordEntity(
                id = id,
                category = proposal.category.wireValue,
                scopePackage = proposal.scopePackage,
                title = proposal.title,
                content = proposal.content,
                structuredPayloadJson = proposal.structuredPayloadJson,
                source = proposal.source.wireValue,
                confidence = proposal.confidence,
                relevanceScore = proposal.relevanceScore,
                userApproved = approval == MemoryApprovalStatus.APPROVED,
                approvalStatus = approval.wireValue,
            )
            return id
        }
        override suspend fun approveMemory(id: Long, nowMs: Long) {}
        override suspend fun rejectMemory(id: Long) {}
        override suspend fun updateMemoryContent(id: Long, newTitle: String, newContent: String, nowMs: Long) {}
        override suspend fun deleteMemory(id: Long) {}
        override suspend fun markUsedAndVerified(ids: List<Long>, verified: Boolean, nowMs: Long) {}
        override suspend fun purgeExpired(nowMs: Long): Int = 0
    }

    private fun makeScreen(
        pkg: String,
        hash: String,
        nav: ScreenNavigationState,
        nodes: List<PrunedUiNode>,
        dialog: ScreenDialogKind = ScreenDialogKind.NONE,
    ): PrunedScreen = PrunedScreen(
        packageName = pkg,
        nodes = nodes,
        nodeTargets = emptyMap(),
        compactText = "PKG:$pkg $hash",
        screenHash = hash,
        structuralFingerprint = "fp-$hash",
        clickableCount = nodes.count { it.clickable },
        estimatedTokens = 30,
        navigationState = nav,
        dialogKind = dialog,
        semanticSummary = "nav=${nav.wireValue}",
    )

    @Test
    fun `detects unverified no-change tap, blocks inert control, recovers on adapted UI, and learns semantic workflow`() = runTest {
        val inertSearchScreen = makeScreen(
            pkg = "in.amazon.mShop.android.shopping",
            hash = "home-1",
            nav = ScreenNavigationState.HOME_FEED,
            nodes = listOf(
                PrunedUiNode(1, "TextView", text = "Fake Banner", bounds = "[0,0,100,40]", clickable = true, semanticRole = UiSemanticRole.ACTION_BUTTON.wireValue),
                PrunedUiNode(2, "TextView", text = "Search Amazon", resId = "search_bar", bounds = "[0,120,900,210]", clickable = true, semanticRole = UiSemanticRole.SEARCH_TRIGGER.wireValue),
            ),
        )
        val searchInputScreen = makeScreen(
            pkg = "in.amazon.mShop.android.shopping",
            hash = "search-input-2",
            nav = ScreenNavigationState.SEARCH_PROMPT,
            nodes = listOf(
                PrunedUiNode(5, "EditText", hint = "Search products", resId = "search_src_text", bounds = "[20,120,900,210]", clickable = true, editable = true, semanticRole = UiSemanticRole.SEARCH_INPUT.wireValue),
            ),
        )
        val resultsScreen = makeScreen(
            pkg = "in.amazon.mShop.android.shopping",
            hash = "results-3",
            nav = ScreenNavigationState.SEARCH_RESULTS,
            nodes = listOf(
                PrunedUiNode(9, "TextView", text = "Logitech Mouse ₹799", bounds = "[20,400,900,520]", clickable = true, semanticRole = UiSemanticRole.LIST_ITEM.wireValue),
            ),
        )

        var currentScreen = inertSearchScreen
        val perception = object : ScreenPerceptionGateway {
            override fun captureScreen(): PerceptionState = PerceptionState.Ready(currentScreen)
            override suspend fun captureCompressedScreenshot(): ByteArray? = null
        }

        val actionGateway = object : UiActionGateway {
            override suspend fun tap(nodeId: Int, expectedScreenHash: String?): ActionResult {
                if (nodeId == 2) {
                    currentScreen = searchInputScreen
                }
                // Intentionally return Success for nodeId=1 WITHOUT changing currentScreen!
                return ActionResult.Success("Tapped #$nodeId")
            }
            override suspend fun tapNormalizedCoordinates(xPct: Float, yPct: Float, expectedScreenHash: String?) = ActionResult.Failed("Not used")
            override suspend fun typeText(nodeId: Int, text: String, submit: Boolean, expectedScreenHash: String?): ActionResult {
                currentScreen = resultsScreen
                return ActionResult.Success("Typed $text")
            }
            override suspend fun scroll(direction: ScrollDirection, nodeId: Int?, expectedScreenHash: String?) = ActionResult.Success("Scrolled")
            override fun back() = ActionResult.Success("Back")
            override fun home() = ActionResult.Success("Home")
        }

        val capturedRequests = mutableListOf<ModelRequest>()
        val inferenceGateway = object : InferenceGateway {
            private var callCount = 0
            override suspend fun routeAndInfer(request: ModelRequest): Result<RoutedModelResult> {
                capturedRequests += request
                callCount++
                val decision = when (callCount) {
                    // Step 1: picks wrong inert control #1 -> ActionVerifier catches FAILED_NO_CHANGE
                    1 -> AgentDecision(thought = "Tap banner #1", action = "tap", nodeId = 1, expectedOutcome = "Open search")
                    // Step 2: receives blockedActions=[tap#1] & intelligenceContext -> recovers and taps search trigger #2
                    2 -> {
                        assertTrue(request.blockedActions.contains("tap#1"))
                        assertNotNull(request.intelligenceContext)
                        AgentDecision(thought = "Tap search trigger", action = "tap", nodeId = 2, expectedOutcome = "Open search input")
                    }
                    // Step 3: types query into #5 -> verifies results screen
                    3 -> AgentDecision(thought = "Type mouse query", action = "type", nodeId = 5, text = "wireless mouse", submit = true)
                    // Step 4: completes with results
                    else -> AgentDecision(
                        thought = "Found wireless mouse at ₹799",
                        spokenResult = "Logitech wireless mouse is 799 rupees on Amazon.",
                        action = "done",
                        summaryCards = listOf(SummaryCard("Logitech Mouse", "Wireless", "₹799", targetPackage = "in.amazon.mShop.android.shopping")),
                    )
                }
                return Result.success(RoutedModelResult(decision, "FakeModel", escalatedToVision = false))
            }
        }

        val memoryStore = FakeMemoryStore()
        val pii = PiiRedactor()
        val retriever = IntelligenceRetriever(AndroidKnowledgeEngine(), AppKnowledgeRegistry(), memoryStore, pii)
        val learning = LearningEngine(memoryStore, pii)

        val orchestrator = AgentOrchestrator(
            perceptionGateway = perception,
            actionGateway = actionGateway,
            deviceContextGateway = object : DeviceContextGateway {
                override fun collect(foregroundPackage: String) = DeviceContextSnapshot(foregroundPackage = foregroundPackage, foregroundAppName = "Amazon")
            },
            inferenceGateway = inferenceGateway,
            piiRedactor = pii,
            configSource = FakeConfig(),
            tier0Gateway = object : Tier0Gateway {
                override fun resolvePackageHint(goalOrAppName: String): String? = null
                override suspend fun launchApp(appNameOrPackage: String) = Tier0ActionOutcome(true, "Launched")
                override suspend fun openSettings(target: String) = Tier0ActionOutcome(true, "Settings")
                override suspend fun shareLocalFile(keywordOrPath: String, targetPackage: String?, caption: String?) = Tier0ActionOutcome(true, "Shared")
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
            intelligenceRetriever = retriever,
            verificationEngine = ActionVerificationEngine(),
            learningEngine = learning,
            memoryStore = memoryStore,
        )

        orchestrator.runTaskLoop(
            goal = "Find wireless mouse price on Amazon",
            vipAutoApproved = false,
            maxSteps = 8,
            inputMode = "text",
            stepSettleMs = 0L,
            postActionVerifyMs = 0L,
        )
        orchestrator.awaitBackgroundLearning()

        val finalState = orchestrator.state.value
        assertTrue("Expected Completed, got $finalState", finalState is AgentRuntimeState.Completed)
        // Step 2 saw blockedActions containing tap#1 even though ActionExecutor returned ActionResult.Success!
        assertTrue(capturedRequests[1].blockedActions.contains("tap#1"))
        // Step 2 had modular App Knowledge for Amazon E-Commerce
        assertTrue(capturedRequests[1].intelligenceContext!!.appKnowledge.contains("E-Commerce"))
        // A reusable WORKFLOW memory was extracted from verified steps (#2 and #3, excluding failed #1)
        val workflows = memoryStore.entries.filter { it.category == MemoryCategory.WORKFLOW.wireValue }
        assertEquals(1, workflows.size)
        assertTrue(workflows.first().content.contains("search_trigger"))
        assertFalse(workflows.first().content.contains("Fake Banner"))
    }

    @Test
    fun `records Correction memory when user declines consequential confirmation`() = runTest {
        val checkoutScreen = makeScreen(
            pkg = "in.amazon.mShop.android.shopping",
            hash = "checkout-1",
            nav = ScreenNavigationState.CHECKOUT_OR_PAYMENT,
            nodes = listOf(
                PrunedUiNode(4, "Button", text = "Place Order", bounds = "[40,1800,1040,1920]", clickable = true, semanticRole = UiSemanticRole.CHECKOUT_CTA.wireValue),
            ),
        )

        val memoryStore = FakeMemoryStore()
        val pii = PiiRedactor()
        val orchestrator = AgentOrchestrator(
            perceptionGateway = object : ScreenPerceptionGateway {
                override fun captureScreen() = PerceptionState.Ready(checkoutScreen)
                override suspend fun captureCompressedScreenshot(): ByteArray? = null
            },
            actionGateway = object : UiActionGateway {
                override suspend fun tap(nodeId: Int, expectedScreenHash: String?) = ActionResult.Success("Tapped")
                override suspend fun tapNormalizedCoordinates(xPct: Float, yPct: Float, expectedScreenHash: String?) = ActionResult.Failed("N/A")
                override suspend fun typeText(nodeId: Int, text: String, submit: Boolean, expectedScreenHash: String?) = ActionResult.Failed("N/A")
                override suspend fun scroll(direction: ScrollDirection, nodeId: Int?, expectedScreenHash: String?) = ActionResult.Failed("N/A")
                override fun back() = ActionResult.Success("Back")
                override fun home() = ActionResult.Success("Home")
            },
            deviceContextGateway = object : DeviceContextGateway {
                override fun collect(foregroundPackage: String) = DeviceContextSnapshot(foregroundPackage = foregroundPackage)
            },
            inferenceGateway = object : InferenceGateway {
                override suspend fun routeAndInfer(request: ModelRequest) = Result.success(
                    RoutedModelResult(
                        AgentDecision(thought = "Complete purchase", action = "tap", nodeId = 4),
                        "FakeModel",
                        false,
                    ),
                )
            },
            piiRedactor = pii,
            configSource = FakeConfig(AppPreferencesState(strictLevel3Confirm = true)),
            tier0Gateway = object : Tier0Gateway {
                override fun resolvePackageHint(goalOrAppName: String): String? = null
                override suspend fun launchApp(appNameOrPackage: String) = Tier0ActionOutcome(true, "Ok")
                override suspend fun openSettings(target: String) = Tier0ActionOutcome(true, "Ok")
                override suspend fun shareLocalFile(keywordOrPath: String, targetPackage: String?, caption: String?) = Tier0ActionOutcome(true, "Ok")
            },
            hudGateway = object : HudGateway {
                override fun showHud() {}
                override fun hideHud() {}
                override fun publishState(state: AgentRuntimeState) {}
                override suspend fun requestUserConfirmation(prompt: String, detail: String, decision: AgentDecision) = false
            },
            taskLogSink = object : TaskLogSink {
                override suspend fun startTask(goal: String) = 2L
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
            goal = "Buy headphones",
            vipAutoApproved = false,
            maxSteps = 5,
            inputMode = "text",
            stepSettleMs = 0L,
            postActionVerifyMs = 0L,
        )
        orchestrator.awaitBackgroundLearning()

        assertTrue(orchestrator.state.value is AgentRuntimeState.Cancelled)
        val corrections = memoryStore.entries.filter { it.category == MemoryCategory.CORRECTION.wireValue }
        assertEquals(1, corrections.size)
        assertTrue(corrections.first().title.contains("User stopped"))
    }
}
