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
import com.mimore.app.perception.PerceptionUnavailableReason
import com.mimore.app.perception.PiiRedactor
import com.mimore.app.perception.RawUiNode
import com.mimore.app.perception.ScrollDirection
import com.mimore.app.perception.SemanticUiAnalyzer
import com.mimore.app.perception.UiTreePruner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeAndAccessibilityRegressionTest {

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

    private fun buildOrchestrator(
        perception: ScreenPerceptionGateway,
        actions: UiActionGateway,
        inference: InferenceGateway,
        tier0: Tier0Gateway,
    ): AgentOrchestrator {
        val pii = PiiRedactor()
        val mem = EmptyMemoryStore()
        return AgentOrchestrator(
            perceptionGateway = perception,
            actionGateway = actions,
            deviceContextGateway = object : DeviceContextGateway {
                override fun collect(foregroundPackage: String) = DeviceContextSnapshot(foregroundPackage = foregroundPackage)
            },
            inferenceGateway = inference,
            piiRedactor = pii,
            configSource = FakeConfig(),
            tier0Gateway = tier0,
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
            intelligenceRetriever = IntelligenceRetriever(AndroidKnowledgeEngine(), AppKnowledgeRegistry(), mem, pii),
            verificationEngine = ActionVerificationEngine(),
            learningEngine = LearningEngine(mem, pii),
            memoryStore = mem,
            fastPathEngine = DeterministicFastPathEngine(),
        )
    }

    @Test
    fun `YouTube stale target ticks reobserve without hitting 3-failure abort and recovers from transient null windows`() = runTest {
        val ytPkg = "com.google.android.youtube"
        val results = pruner.prune(
            RawUiNode(
                ytPkg,
                "android.widget.FrameLayout",
                children = listOf(
                    RawUiNode(ytPkg, "android.widget.LinearLayout", text = "Ashke Video", isClickable = true, bounds = NodeBounds(20, 200, 1060, 500)),
                ),
            ),
        )
        val playing = pruner.prune(
            RawUiNode(
                ytPkg,
                "android.widget.FrameLayout",
                children = listOf(
                    RawUiNode(ytPkg, "android.widget.Button", contentDescription = "Like this video", isClickable = true, bounds = NodeBounds(40, 1200, 220, 1300)),
                ),
            ),
        )
        var current = results
        var calls = 0
        var tapAttempts = 0
        var liked = false

        val orchestrator = buildOrchestrator(
            perception = object : ScreenPerceptionGateway {
                override fun unavailableReason() = PerceptionUnavailableReason.NO_ACTIVE_WINDOW
                override fun captureScreen(): PerceptionState {
                    calls++
                    if (calls <= 2) return PerceptionState.Unavailable
                    return PerceptionState.Ready(current)
                }
                override suspend fun captureCompressedScreenshot(): ByteArray? = null
            },
            actions = object : UiActionGateway {
                override suspend fun tap(nodeId: Int, expectedScreenHash: String?): ActionResult {
                    tapAttempts++
                    if (tapAttempts <= 3) {
                        return ActionResult.Failed("Screen changed after planning; re-observing.", isStaleTarget = true)
                    }
                    if (current === results) {
                        current = playing
                    } else {
                        liked = true
                    }
                    return ActionResult.Success("Tapped #$nodeId")
                }
                override suspend fun tapNormalizedCoordinates(xPct: Float, yPct: Float, expectedScreenHash: String?) = ActionResult.Failed("N/A")
                override suspend fun typeText(nodeId: Int, text: String, submit: Boolean, expectedScreenHash: String?) = ActionResult.Success("Typed")
                override suspend fun scroll(direction: ScrollDirection, nodeId: Int?, expectedScreenHash: String?) = ActionResult.Success("Scroll")
                override fun back() = ActionResult.Success("Back")
                override fun home() = ActionResult.Success("Home")
            },
            inference = object : InferenceGateway {
                override suspend fun routeAndInfer(request: ModelRequest): Result<RoutedModelResult> {
                    val dec = if (liked) AgentDecision(action = "done", thought = "Liked video") else AgentDecision(action = "tap", nodeId = 1)
                    return Result.success(RoutedModelResult(dec, "Fake", false))
                }
            },
            tier0 = object : Tier0Gateway {
                override fun resolvePackageHint(goalOrAppName: String) = ytPkg
                override suspend fun launchApp(appNameOrPackage: String) = Tier0ActionOutcome(true, "Ok")
                override suspend fun openSettings(target: String) = Tier0ActionOutcome(true, "Ok")
                override suspend fun shareLocalFile(keywordOrPath: String, targetPackage: String?, caption: String?) = Tier0ActionOutcome(true, "Ok")
            },
        )

        orchestrator.runTaskLoop(
            goal = "Open YouTube, search for ashke video, and like it",
            vipAutoApproved = false,
            maxSteps = 12,
            inputMode = "text",
            stepSettleMs = 0L,
            postActionVerifyMs = 0L,
        )

        assertTrue("Expected Completed, got ${orchestrator.state.value}", orchestrator.state.value is AgentRuntimeState.Completed)
    }

    @Test
    fun `reports toggle-off-and-on recovery hint when Settings has Accessibility enabled but Android unbound the service`() = runTest {
        val orchestrator = buildOrchestrator(
            perception = object : ScreenPerceptionGateway {
                override fun captureScreen() = PerceptionState.Unavailable
                override suspend fun captureCompressedScreenshot(): ByteArray? = null
                override fun unavailableReason() = PerceptionUnavailableReason.SERVICE_DISCONNECTED
            },
            actions = object : UiActionGateway {
                override suspend fun tap(nodeId: Int, expectedScreenHash: String?) = ActionResult.Failed("Unused")
                override suspend fun tapNormalizedCoordinates(xPct: Float, yPct: Float, expectedScreenHash: String?) = ActionResult.Failed("Unused")
                override suspend fun typeText(nodeId: Int, text: String, submit: Boolean, expectedScreenHash: String?) = ActionResult.Failed("Unused")
                override suspend fun scroll(direction: ScrollDirection, nodeId: Int?, expectedScreenHash: String?) = ActionResult.Failed("Unused")
                override fun back() = ActionResult.Success("Back")
                override fun home() = ActionResult.Success("Home")
            },
            inference = object : InferenceGateway {
                override suspend fun routeAndInfer(request: ModelRequest) = Result.success(RoutedModelResult(AgentDecision(action = "done"), "Fake", false))
            },
            tier0 = object : Tier0Gateway {
                override fun resolvePackageHint(goalOrAppName: String): String? = null
                override fun isAccessibilitySettingEnabled() = true
                override suspend fun launchApp(appNameOrPackage: String) = Tier0ActionOutcome(true, "Ok")
                override suspend fun openSettings(target: String) = Tier0ActionOutcome(true, "Ok")
                override suspend fun shareLocalFile(keywordOrPath: String, targetPackage: String?, caption: String?) = Tier0ActionOutcome(true, "Ok")
            },
        )

        orchestrator.runTaskLoop("Scroll down", false, 5, "text", stepSettleMs = 0L, postActionVerifyMs = 0L)
        val failed = orchestrator.state.value as AgentRuntimeState.Failed
        assertTrue(failed.message.contains("toggle Mimore OS Agent off and back on", ignoreCase = true))
    }

    @Test
    fun `stops early when navigation target fails repeatedly`() = runTest {
        val screen = pruner.prune(
            RawUiNode("com.android.launcher", "android.widget.FrameLayout", children = listOf(RawUiNode("com.android.launcher", "android.widget.TextView", text = "Home", isClickable = true, bounds = NodeBounds(10, 10, 200, 80)))),
        )
        var attempts = 0
        val orchestrator = buildOrchestrator(
            perception = object : ScreenPerceptionGateway {
                override fun captureScreen() = PerceptionState.Ready(screen)
                override suspend fun captureCompressedScreenshot(): ByteArray? = null
            },
            actions = object : UiActionGateway {
                override suspend fun tap(nodeId: Int, expectedScreenHash: String?) = ActionResult.Failed("Unused")
                override suspend fun tapNormalizedCoordinates(xPct: Float, yPct: Float, expectedScreenHash: String?) = ActionResult.Failed("Unused")
                override suspend fun typeText(nodeId: Int, text: String, submit: Boolean, expectedScreenHash: String?) = ActionResult.Failed("Unused")
                override suspend fun scroll(direction: ScrollDirection, nodeId: Int?, expectedScreenHash: String?) = ActionResult.Failed("Unused")
                override fun back() = ActionResult.Success("Back")
                override fun home() = ActionResult.Success("Home")
            },
            inference = object : InferenceGateway {
                override suspend fun routeAndInfer(request: ModelRequest) = Result.success(
                    RoutedModelResult(AgentDecision(action = "open_app", text = "missingapp"), "Fake", false),
                )
            },
            tier0 = object : Tier0Gateway {
                override fun resolvePackageHint(goalOrAppName: String): String? = null
                override suspend fun launchApp(appNameOrPackage: String): Tier0ActionOutcome {
                    attempts++
                    return Tier0ActionOutcome(false, "App not installed")
                }
                override suspend fun openSettings(target: String) = Tier0ActionOutcome(false, "No")
                override suspend fun shareLocalFile(keywordOrPath: String, targetPackage: String?, caption: String?) = Tier0ActionOutcome(false, "No")
            },
        )

        orchestrator.runTaskLoop("Open missingapp", false, 15, "text", stepSettleMs = 0L, postActionVerifyMs = 0L)
        assertTrue(orchestrator.state.value is AgentRuntimeState.Failed)
        assertTrue("Expected early stop on failed navigation, got $attempts attempts", attempts <= 2)
    }
}
