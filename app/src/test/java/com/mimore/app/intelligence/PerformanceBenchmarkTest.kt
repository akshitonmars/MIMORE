package com.mimore.app.intelligence

import com.mimore.app.brain.AgentActionType
import com.mimore.app.brain.AgentDecision
import com.mimore.app.brain.AgentOrchestrator
import com.mimore.app.brain.AgentRuntimeState
import com.mimore.app.brain.DeviceContextGateway
import com.mimore.app.brain.DeviceContextSnapshot
import com.mimore.app.brain.HudGateway
import com.mimore.app.brain.InferenceGateway
import com.mimore.app.brain.InstalledAppHint
import com.mimore.app.brain.ModelRequest
import com.mimore.app.brain.RoutedModelResult
import com.mimore.app.brain.ScreenPerceptionGateway
import com.mimore.app.brain.StubLibrarySink
import com.mimore.app.brain.TaskLogSink
import com.mimore.app.brain.Tier0ActionOutcome
import com.mimore.app.brain.Tier0Gateway
import com.mimore.app.brain.UiActionGateway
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
import com.mimore.app.intelligence.profiling.PipelineProfiler
import com.mimore.app.intelligence.retrieval.IntelligencePromptContext
import com.mimore.app.intelligence.retrieval.IntelligenceRetriever
import com.mimore.app.intelligence.verification.ActionVerificationEngine
import com.mimore.app.perception.ActionResult
import com.mimore.app.perception.NodeBounds
import com.mimore.app.perception.PerceptionState
import com.mimore.app.perception.PiiRedactor
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.RawUiNode
import com.mimore.app.perception.ScrollDirection
import com.mimore.app.perception.SemanticUiAnalyzer
import com.mimore.app.perception.UiTreePruner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reproducible benchmark across all 6 representative tasks:
 * 1) Opening an application
 * 2) Searching for a product
 * 3) Navigating a multi-screen workflow
 * 4) Handling an unexpected dialog
 * 5) Recovering from an unsuccessful action
 * 6) Retrieving an approved memory
 */
class PerformanceBenchmarkTest {

    private val json = Json { encodeDefaults = true }

    private class FakeConfig : BackendConfigSource {
        private val flow = MutableStateFlow(AppPreferencesState())
        override val configFlow: StateFlow<AppPreferencesState> = flow
        override fun currentConfig(): AppPreferencesState = flow.value
        override fun updateConfig(transform: (AppPreferencesState) -> AppPreferencesState) {
            flow.value = transform(flow.value)
        }
    }

    private class InstrumentedFakeMemoryStore(
        private val profiler: PipelineProfiler,
        initial: List<MemoryRecordEntity> = emptyList(),
    ) : MemoryStore {
        val entries = initial.toMutableList()
        private var nextId = (initial.maxOfOrNull { it.id } ?: 0L) + 1L

        override fun observeManageable(): Flow<List<MemoryRecordEntity>> = MutableStateFlow(entries.toList())
        override fun observePendingApprovals(): Flow<List<MemoryRecordEntity>> = MutableStateFlow(emptyList())

        override suspend fun getActiveApproved(nowMs: Long): List<MemoryRecordEntity> {
            profiler.recordDbQuery()
            delay(3) // Simulated Room SQLite query latency
            return entries.filter { it.userApproved && it.approvalStatus == MemoryApprovalStatus.APPROVED.wireValue }
        }

        override suspend fun findByCategoryAndScope(category: MemoryCategory, scopePackage: String): List<MemoryRecordEntity> {
            profiler.recordDbQuery()
            delay(2)
            return entries.filter { it.category == category.wireValue && it.scopePackage == scopePackage }
        }

        override suspend fun proposeOrReinforce(proposal: MemoryProposal, nowMs: Long): Long? {
            profiler.recordDbQuery()
            delay(4)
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
        override suspend fun markUsedAndVerified(ids: List<Long>, verified: Boolean, nowMs: Long) {
            profiler.recordDbQuery()
            delay(2)
        }
        override suspend fun purgeExpired(nowMs: Long): Int {
            profiler.recordDbQuery()
            delay(2)
            return 0
        }
    }

    private fun buildRawScreen(pkg: String, vararg items: RawUiNode): RawUiNode {
        return RawUiNode(
            packageName = pkg,
            className = "android.widget.FrameLayout",
            children = items.toList(),
        )
    }

    private fun estimateRequestChars(req: ModelRequest): Int {
        val intelChars = req.intelligenceContext?.let { json.encodeToString(it).length } ?: 0
        val appsChars = req.deviceContext?.installedApps?.take(25)?.sumOf { it.name.length + it.packageName.length + 2 } ?: 0
        return req.goal.length + req.prunedScreenText.length + intelChars + appsChars +
            req.stepHistory.sumOf { it.length } + req.blockedActions.sumOf { it.length } + 180
    }

    @Test
    fun `run representative 6-task benchmark and emit metrics`() = runBlocking {
        val scenarios = listOf(
            "1_open_app",
            "2_search_product",
            "3_multi_screen_workflow",
            "4_unexpected_dialog",
            "5_recover_unsuccessful_action",
            "6_retrieve_approved_memory",
        )

        val reports = mutableListOf<String>()

        for (scenario in scenarios) {
            val profiler = PipelineProfiler()
            val pii = PiiRedactor()
            val analyzer = SemanticUiAnalyzer()
            val pruner = UiTreePruner(pii, analyzer)
            val androidKnowledge = AndroidKnowledgeEngine()
            val appRegistry = AppKnowledgeRegistry()
            val verification = ActionVerificationEngine()

            val initialMemories = if (scenario == "6_retrieve_approved_memory") {
                listOf(
                    MemoryRecordEntity(
                        id = 10L,
                        category = MemoryCategory.WORKFLOW.wireValue,
                        scopePackage = "com.whatsapp",
                        title = "WhatsApp Document Sharing Workflow",
                        content = "Tap Attach -> Tap Document (file_picker_option), never Gallery",
                        confidence = 0.94f,
                        relevanceScore = 0.96f,
                        userApproved = true,
                        approvalStatus = MemoryApprovalStatus.APPROVED.wireValue,
                    ),
                    MemoryRecordEntity(
                        id = 11L,
                        category = MemoryCategory.USER.wireValue,
                        scopePackage = "*",
                        title = "Preferred file format",
                        content = "Always prefer PDF attachments when sharing tickets",
                        confidence = 0.90f,
                        relevanceScore = 0.90f,
                        userApproved = true,
                        approvalStatus = MemoryApprovalStatus.APPROVED.wireValue,
                    ),
                )
            } else {
                emptyList()
            }

            val memoryStore = InstrumentedFakeMemoryStore(profiler, initialMemories)
            val retriever = IntelligenceRetriever(androidKnowledge, appRegistry, memoryStore, pii, profiler)
            val learning = LearningEngine(memoryStore, pii)

            val amazonPkg = "in.amazon.mShop.android.shopping"
            val waPkg = "com.whatsapp"
            val zomatoPkg = "com.application.zomato"

            // Build realistic dense screens (~25 nodes each)
            fun makeDenseNoise(pkg: String, prefix: String): List<RawUiNode> = (1..20).map { i ->
                RawUiNode(pkg, "android.widget.TextView", text = "$prefix item $i ₹${100 + i}", bounds = NodeBounds(20, 400 + i * 70, 900, 460 + i * 70))
            }

            val amazonHome = buildRawScreen(
                amazonPkg,
                RawUiNode(amazonPkg, "android.widget.TextView", text = "Deliver to Bengaluru 560001", isClickable = true, bounds = NodeBounds(20, 80, 600, 140)),
                RawUiNode(amazonPkg, "android.widget.TextView", viewIdResourceName = "in.amazon:id/search_bar", text = "Search Amazon.in", isClickable = true, bounds = NodeBounds(20, 150, 1060, 240)),
                RawUiNode(amazonPkg, "android.widget.TextView", text = "Fake Banner", isClickable = true, bounds = NodeBounds(20, 250, 500, 320)),
                *makeDenseNoise(amazonPkg, "Deal").toTypedArray(),
            )
            val amazonSearchInput = buildRawScreen(
                amazonPkg,
                RawUiNode(amazonPkg, "android.widget.EditText", viewIdResourceName = "in.amazon:id/search_src_text", hintText = "Search products", isClickable = true, isEditable = true, bounds = NodeBounds(20, 140, 980, 230)),
            )
            val amazonResults = buildRawScreen(
                amazonPkg,
                RawUiNode(amazonPkg, "android.widget.Button", text = "Filter", isClickable = true, bounds = NodeBounds(20, 250, 220, 320)),
                RawUiNode(amazonPkg, "android.widget.TextView", text = "Logitech Wireless Mouse ₹799", isClickable = true, bounds = NodeBounds(20, 350, 1000, 480)),
                *makeDenseNoise(amazonPkg, "Mouse").toTypedArray(),
            )
            val zomatoPromo = buildRawScreen(
                zomatoPkg,
                RawUiNode(zomatoPkg, "android.widget.TextView", text = "Upgrade Gold offer 50% off", bounds = NodeBounds(80, 700, 980, 800)),
                RawUiNode(zomatoPkg, "android.widget.Button", text = "Not now", isClickable = true, bounds = NodeBounds(80, 880, 460, 980)),
            )
            val zomatoHome = buildRawScreen(
                zomatoPkg,
                RawUiNode(zomatoPkg, "android.widget.TextView", text = "Search dishes and offers", isClickable = true, bounds = NodeBounds(20, 150, 1040, 230)),
                *makeDenseNoise(zomatoPkg, "Offer").toTypedArray(),
            )
            val waThread = buildRawScreen(
                waPkg,
                RawUiNode(waPkg, "android.widget.EditText", viewIdResourceName = "com.whatsapp:id/entry", hintText = "Message", isClickable = true, isEditable = true, bounds = NodeBounds(100, 2100, 740, 2220)),
                RawUiNode(waPkg, "android.widget.ImageButton", viewIdResourceName = "com.whatsapp:id/attach_btn", contentDescription = "Attach", isClickable = true, bounds = NodeBounds(760, 2100, 880, 2220)),
                *makeDenseNoise(waPkg, "Msg").toTypedArray(),
            )
            val waSheet = buildRawScreen(
                waPkg,
                RawUiNode(waPkg, "android.widget.LinearLayout", text = "Document", isClickable = true, bounds = NodeBounds(80, 1500, 320, 1680)),
                RawUiNode(waPkg, "android.widget.LinearLayout", text = "Gallery", isClickable = true, bounds = NodeBounds(380, 1500, 620, 1680)),
            )
            val waDocPicked = buildRawScreen(
                waPkg,
                RawUiNode(waPkg, "android.widget.TextView", text = "report_q4.pdf (1.2 MB)", isClickable = true, bounds = NodeBounds(40, 400, 1000, 520)),
            )

            var activeRaw: RawUiNode = when (scenario) {
                "1_open_app", "2_search_product", "5_recover_unsuccessful_action" -> amazonHome
                "4_unexpected_dialog" -> zomatoPromo
                else -> waThread
            }

            val perception = object : ScreenPerceptionGateway {
                override fun captureScreen(): PerceptionState {
                    return profiler.trace("captureScreen+prune") {
                        // Simulated Accessibility binder walk latency (~6ms)
                        Thread.sleep(6)
                        val pruned = profiler.trace("UiTreePruner") { pruner.prune(activeRaw, screenHeightPx = 2400) }
                        PerceptionState.Ready(pruned)
                    }
                }
                override suspend fun captureCompressedScreenshot(): ByteArray? = null
            }

            val actionGateway = object : UiActionGateway {
                override suspend fun tap(nodeId: Int, expectedScreenHash: String?): ActionResult {
                    profiler.markFirstAction()
                    return profiler.trace("ActionExecutor") {
                        when (scenario) {
                            "2_search_product" -> activeRaw = amazonSearchInput
                            "4_unexpected_dialog" -> activeRaw = zomatoHome
                            "5_recover_unsuccessful_action" -> if (nodeId == 2) activeRaw = amazonSearchInput
                            "3_multi_screen_workflow", "6_retrieve_approved_memory" -> {
                                activeRaw = if (activeRaw === waThread) waSheet else waDocPicked
                            }
                        }
                        ActionResult.Success("Tapped #$nodeId")
                    }
                }
                override suspend fun tapNormalizedCoordinates(xPct: Float, yPct: Float, expectedScreenHash: String?) = ActionResult.Failed("N/A")
                override suspend fun typeText(nodeId: Int, text: String, submit: Boolean, expectedScreenHash: String?): ActionResult {
                    profiler.markFirstAction()
                    return profiler.trace("ActionExecutor") {
                        activeRaw = amazonResults
                        ActionResult.Success("Typed $text")
                    }
                }
                override suspend fun scroll(direction: ScrollDirection, nodeId: Int?, expectedScreenHash: String?) = ActionResult.Success("Scroll")
                override fun back() = ActionResult.Success("Back")
                override fun home() = ActionResult.Success("Home")
            }

            val apps = (1..25).map { i -> InstalledAppHint("App$i", "com.example.app$i") }
            val deviceGateway = object : DeviceContextGateway {
                override fun collect(foregroundPackage: String) = DeviceContextSnapshot(
                    foregroundPackage = foregroundPackage,
                    foregroundAppName = foregroundPackage.substringAfterLast('.'),
                    installedApps = apps,
                )
            }

            var stepCounter = 0
            val inferenceGateway = object : InferenceGateway {
                override suspend fun routeAndInfer(request: ModelRequest): Result<RoutedModelResult> {
                    profiler.recordAiRequest(estimateRequestChars(request))
                    stepCounter++
                    // Simulated LLM round-trip latency (scaled 45ms so suite runs fast yet reflects multi-call impact)
                    delay(45)
                    val decision = when (scenario) {
                        "1_open_app" -> AgentDecision(thought = "Amazon is open", action = "done", spokenResult = "Opened Amazon.")
                        "2_search_product" -> when (stepCounter) {
                            1 -> AgentDecision(thought = "Tap search bar", action = "tap", nodeId = 2)
                            2 -> AgentDecision(thought = "Type wireless mouse", action = "type", nodeId = 1, text = "wireless mouse", submit = true)
                            else -> AgentDecision(thought = "Found Logitech Mouse ₹799", action = "done")
                        }
                        "3_multi_screen_workflow", "6_retrieve_approved_memory" -> when (stepCounter) {
                            1 -> AgentDecision(thought = "Tap Attach", action = "tap", nodeId = 2)
                            2 -> AgentDecision(thought = "Select Document", action = "tap", nodeId = 1)
                            else -> AgentDecision(thought = "Ready to attach PDF", action = "done")
                        }
                        "4_unexpected_dialog" -> AgentDecision(thought = "Offers screen visible", action = "done")
                        "5_recover_unsuccessful_action" -> when (stepCounter) {
                            1 -> AgentDecision(thought = "Tap banner #3", action = "tap", nodeId = 3)
                            2 -> AgentDecision(thought = "Recover: tap search bar #2", action = "tap", nodeId = 2)
                            3 -> AgentDecision(thought = "Type query", action = "type", nodeId = 1, text = "headphones", submit = true)
                            else -> AgentDecision(thought = "Done", action = "done")
                        }
                        else -> AgentDecision(thought = "Done", action = "done")
                    }
                    return Result.success(RoutedModelResult(decision, "BenchProvider", escalatedToVision = false))
                }
            }

            val orchestrator = AgentOrchestrator(
                perceptionGateway = perception,
                actionGateway = actionGateway,
                deviceContextGateway = deviceGateway,
                inferenceGateway = inferenceGateway,
                piiRedactor = pii,
                configSource = FakeConfig(),
                tier0Gateway = object : Tier0Gateway {
                    override fun resolvePackageHint(goalOrAppName: String): String? = when (scenario) {
                        "1_open_app", "2_search_product", "5_recover_unsuccessful_action" -> amazonPkg
                        "4_unexpected_dialog" -> zomatoPkg
                        else -> waPkg
                    }
                    override suspend fun launchApp(appNameOrPackage: String): Tier0ActionOutcome {
                        profiler.markFirstAction()
                        return Tier0ActionOutcome(true, "Launched $appNameOrPackage")
                    }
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
                intelligenceRetriever = retriever,
                verificationEngine = verification,
                learningEngine = learning,
                memoryStore = memoryStore,
                profiler = profiler,
            )

            val goal = when (scenario) {
                "1_open_app" -> "Open Amazon"
                "2_search_product" -> "Search wireless mouse on Amazon"
                "3_multi_screen_workflow" -> "Attach report PDF on WhatsApp"
                "4_unexpected_dialog" -> "Check offers on Zomato"
                "5_recover_unsuccessful_action" -> "Search headphones on Amazon"
                else -> "Share document PDF on WhatsApp"
            }

            profiler.reset()
            orchestrator.runTaskLoop(
                goal = goal,
                vipAutoApproved = false,
                maxSteps = 10,
                inputMode = "text",
                stepSettleMs = 5L,
                postActionVerifyMs = 5L,
            )
            profiler.markTaskFinished()
            orchestrator.awaitBackgroundLearning()

            val snap = profiler.snapshot()
            val finalState = orchestrator.state.value
            assertTrue("$scenario failed: $finalState", finalState is AgentRuntimeState.Completed)

            val line = "BENCH[$scenario]: totalMs=%.1f | ttfaMs=%.1f | aiReqs=%d | promptTokens=%d | dbQueries=%d | captures=%d | cacheHits=%d | fastHits=%d".format(
                snap.totalTaskTimeMs,
                snap.timeToFirstActionMs,
                snap.aiRequestCount,
                snap.estimatedPromptTokensTotal,
                snap.dbQueries,
                snap.stages["captureScreen+prune"]?.calls ?: 0,
                snap.cacheHits,
                snap.fastPathHits,
            )
            println(line)
            reports += line
        }

        assertTrue(reports.size == 6)
    }
}
