package com.mimore.app.brain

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
import com.mimore.app.perception.UiTreePruner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeNavigationLoopRegressionTest {

    private class FakeConfig(initial: AppPreferencesState = AppPreferencesState(maxStepsCap = 15)) : BackendConfigSource {
        private val flow = MutableStateFlow(initial)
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

    private val pruner = UiTreePruner(PiiRedactor(), SemanticUiAnalyzer())

    private fun makeOrchestrator(
        perception: ScreenPerceptionGateway,
        actions: UiActionGateway,
        inference: InferenceGateway,
        tier0: Tier0Gateway,
        confirmResponse: Boolean = false,
    ): AgentOrchestrator {
        val pii = PiiRedactor()
        val mem = EmptyMemoryStore()
        val androidEngine = AndroidKnowledgeEngine()
        return AgentOrchestrator(
            perceptionGateway = perception,
            actionGateway = actions,
            deviceContextGateway = object : DeviceContextGateway {
                override fun collect(foregroundPackage: String) = DeviceContextSnapshot(foregroundPackage = foregroundPackage, foregroundAppName = "YouTube")
            },
            inferenceGateway = inference,
            piiRedactor = pii,
            configSource = FakeConfig(),
            tier0Gateway = tier0,
            hudGateway = object : HudGateway {
                override fun showHud() {}
                override fun hideHud() {}
                override fun publishState(state: AgentRuntimeState) {}
                override suspend fun requestUserConfirmation(prompt: String, detail: String, decision: AgentDecision) = confirmResponse
            },
            taskLogSink = object : TaskLogSink {
                override suspend fun startTask(goal: String) = 1L
                override suspend fun recordStep(taskId: Long, step: Int, packageName: String, shortLabel: String, thought: String, action: String, result: String, provider: String) {}
                override suspend fun finishTask(taskId: Long, status: String, summary: String) {}
            },
            librarySink = StubLibrarySink(),
            intelligenceRetriever = IntelligenceRetriever(androidEngine, AppKnowledgeRegistry(), mem, pii),
            verificationEngine = ActionVerificationEngine(),
            learningEngine = LearningEngine(mem, pii, androidEngine),
            memoryStore = mem,
            fastPathEngine = DeterministicFastPathEngine(),
        )
    }

    @Test
    fun `YouTube Ashke regression - prevents repeated search after results appear, selects video, verifies playback, and completes`() = runTest {
        val yt = "com.google.android.youtube"
        val homeScreen = RawUiNode(
            yt,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(yt, "android.widget.TextView", viewIdResourceName = "$yt:id/search_bar", text = "Search YouTube", isClickable = true, bounds = NodeBounds(40, 80, 960, 170)),
            ),
        )
        val searchPrompt = RawUiNode(
            yt,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(yt, "android.widget.EditText", viewIdResourceName = "$yt:id/search_edit_text", hintText = "Search YouTube", isClickable = true, isEditable = true, bounds = NodeBounds(40, 80, 960, 170)),
            ),
        )
        val resultsScreen = RawUiNode(
            yt,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(yt, "android.widget.TextView", viewIdResourceName = "$yt:id/search_bar", text = "Ashke", isClickable = true, bounds = NodeBounds(40, 80, 960, 170)),
                RawUiNode(yt, "android.widget.Button", text = "Filters", isClickable = true, bounds = NodeBounds(40, 190, 220, 250)),
                RawUiNode(yt, "android.widget.LinearLayout", viewIdResourceName = "$yt:id/video_card_1", contentDescription = "Ashke Official Full Video - Amrinder Gill", isClickable = true, bounds = NodeBounds(20, 280, 1060, 740)),
                RawUiNode(yt, "android.widget.LinearLayout", viewIdResourceName = "$yt:id/video_card_2", contentDescription = "Unrelated Comedy Clip", isClickable = true, bounds = NodeBounds(20, 780, 1060, 1200)),
            ),
        )
        val playbackScreen = RawUiNode(
            yt,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(yt, "android.widget.TextView", text = "Ashke Official Full Video - Amrinder Gill", isClickable = false, bounds = NodeBounds(40, 760, 1040, 840)),
                RawUiNode(yt, "android.widget.Button", contentDescription = "Pause video", isClickable = true, bounds = NodeBounds(460, 320, 620, 480)),
                RawUiNode(yt, "android.widget.Button", contentDescription = "Like this video", isClickable = true, bounds = NodeBounds(40, 920, 240, 1020)),
            ),
        )

        var current = homeScreen
        var searchSubmitCount = 0
        var tappedVideo = false

        val orchestrator = makeOrchestrator(
            perception = object : ScreenPerceptionGateway {
                override fun captureScreen() = PerceptionState.Ready(pruner.prune(current, screenHeightPx = 2400))
                override suspend fun captureCompressedScreenshot(): ByteArray? = null
            },
            actions = object : UiActionGateway {
                override suspend fun tap(nodeId: Int, expectedScreenHash: String?): ActionResult {
                    val cur = pruner.prune(current, screenHeightPx = 2400)
                    val node = cur.nodes.firstOrNull { it.nodeId == nodeId }
                    when {
                        current === homeScreen -> current = searchPrompt
                        current === resultsScreen && node?.desc?.contains("Ashke", ignoreCase = true) == true -> {
                            tappedVideo = true
                            current = playbackScreen
                        }
                    }
                    return ActionResult.Success("Tapped #$nodeId")
                }
                override suspend fun tapNormalizedCoordinates(xPct: Float, yPct: Float, expectedScreenHash: String?) = ActionResult.Failed("N/A")
                override suspend fun typeText(nodeId: Int, text: String, submit: Boolean, expectedScreenHash: String?): ActionResult {
                    searchSubmitCount++
                    current = resultsScreen
                    return ActionResult.Success("Typed $text")
                }
                override suspend fun scroll(direction: ScrollDirection, nodeId: Int?, expectedScreenHash: String?) = ActionResult.Success("Scroll")
                override fun back() = ActionResult.Success("Back")
                override fun home() = ActionResult.Success("Home")
            },
            inference = object : InferenceGateway {
                override suspend fun routeAndInfer(request: ModelRequest): Result<RoutedModelResult> {
                    val dec = when {
                        current === homeScreen -> AgentDecision(action = "tap", nodeId = 1)
                        current === searchPrompt -> AgentDecision(action = "type", nodeId = 1, text = "Ashke", submit = true)
                        // Simulate erratic planner trying to re-search "Ashke" on results screen!
                        current === resultsScreen -> AgentDecision(action = "tap", nodeId = 1)
                        current === playbackScreen -> AgentDecision(action = "done", thought = "Ashke video is playing")
                        else -> AgentDecision(action = "done")
                    }
                    return Result.success(RoutedModelResult(dec, "FakeModel", false))
                }
            },
            tier0 = object : Tier0Gateway {
                override fun resolvePackageHint(goalOrAppName: String) = yt
                override suspend fun launchApp(appNameOrPackage: String) = Tier0ActionOutcome(true, "Launched YouTube")
                override suspend fun openSettings(target: String) = Tier0ActionOutcome(true, "Ok")
                override suspend fun shareLocalFile(keywordOrPath: String, targetPackage: String?, caption: String?) = Tier0ActionOutcome(true, "Ok")
            },
        )

        orchestrator.runTaskLoop(
            goal = "Open YouTube, search for Ashke video, and play it",
            vipAutoApproved = false,
            maxSteps = 12,
            inputMode = "text",
            stepSettleMs = 0L,
            postActionVerifyMs = 0L,
        )

        assertEquals("Search must be submitted only once", 1, searchSubmitCount)
        assertTrue("Matching Ashke video must be selected instead of re-searching", tappedVideo)
        assertTrue("Expected Completed, got ${orchestrator.state.value}", orchestrator.state.value is AgentRuntimeState.Completed)
    }

    @Test
    fun `YouTube empty search results stops cleanly via ask_user without selecting unrelated video or looping`() = runTest {
        val yt = "com.google.android.youtube"
        val searchPrompt = RawUiNode(
            yt,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(yt, "android.widget.EditText", viewIdResourceName = "$yt:id/search_edit_text", hintText = "Search YouTube", isClickable = true, isEditable = true, bounds = NodeBounds(40, 80, 960, 170)),
            ),
        )
        val emptyResults = RawUiNode(
            yt,
            "android.widget.FrameLayout",
            children = listOf(
                RawUiNode(yt, "android.widget.TextView", viewIdResourceName = "$yt:id/search_bar", text = "xyzzy999", isClickable = true, bounds = NodeBounds(40, 80, 960, 170)),
                RawUiNode(yt, "android.widget.Button", text = "Filters", isClickable = true, bounds = NodeBounds(40, 190, 220, 250)),
                RawUiNode(yt, "android.widget.TextView", text = "No results found. Try different keywords.", isClickable = false, bounds = NodeBounds(40, 400, 1000, 480)),
            ),
        )

        var current = searchPrompt
        var searchSubmits = 0
        var tappedAnythingOnResults = false

        val orchestrator = makeOrchestrator(
            perception = object : ScreenPerceptionGateway {
                override fun captureScreen() = PerceptionState.Ready(pruner.prune(current, screenHeightPx = 2400))
                override suspend fun captureCompressedScreenshot(): ByteArray? = null
            },
            actions = object : UiActionGateway {
                override suspend fun tap(nodeId: Int, expectedScreenHash: String?): ActionResult {
                    if (current === emptyResults) tappedAnythingOnResults = true
                    return ActionResult.Success("Tapped")
                }
                override suspend fun tapNormalizedCoordinates(xPct: Float, yPct: Float, expectedScreenHash: String?) = ActionResult.Failed("N/A")
                override suspend fun typeText(nodeId: Int, text: String, submit: Boolean, expectedScreenHash: String?): ActionResult {
                    searchSubmits++
                    current = emptyResults
                    return ActionResult.Success("Typed $text")
                }
                override suspend fun scroll(direction: ScrollDirection, nodeId: Int?, expectedScreenHash: String?) = ActionResult.Success("Scroll")
                override fun back() = ActionResult.Success("Back")
                override fun home() = ActionResult.Success("Home")
            },
            inference = object : InferenceGateway {
                override suspend fun routeAndInfer(request: ModelRequest): Result<RoutedModelResult> {
                    val dec = if (current === searchPrompt) {
                        AgentDecision(action = "type", nodeId = 1, text = "xyzzy999", submit = true)
                    } else {
                        // Erratic LLM tries to re-search on empty results
                        AgentDecision(action = "tap", nodeId = 1)
                    }
                    return Result.success(RoutedModelResult(dec, "Fake", false))
                }
            },
            tier0 = object : Tier0Gateway {
                override fun resolvePackageHint(goalOrAppName: String) = yt
                override suspend fun launchApp(appNameOrPackage: String) = Tier0ActionOutcome(true, "Launched")
                override suspend fun openSettings(target: String) = Tier0ActionOutcome(true, "Ok")
                override suspend fun shareLocalFile(keywordOrPath: String, targetPackage: String?, caption: String?) = Tier0ActionOutcome(true, "Ok")
            },
            confirmResponse = false,
        )

        orchestrator.runTaskLoop(
            goal = "Search xyzzy999 on YouTube",
            vipAutoApproved = false,
            maxSteps = 10,
            inputMode = "text",
            stepSettleMs = 0L,
            postActionVerifyMs = 0L,
        )

        assertEquals(1, searchSubmits)
        assertFalse(tappedAnythingOnResults)
        assertTrue("Expected Cancelled from ask_user stop, got ${orchestrator.state.value}", orchestrator.state.value is AgentRuntimeState.Cancelled)
    }
}
