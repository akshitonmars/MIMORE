package com.mimore.app.intelligence

import com.mimore.app.brain.AgentActionType
import com.mimore.app.brain.AgentDecision
import com.mimore.app.brain.DeviceContextSnapshot
import com.mimore.app.brain.LoopDecision
import com.mimore.app.data.db.MemoryApprovalStatus
import com.mimore.app.data.db.MemoryCategory
import com.mimore.app.data.db.MemoryRecordEntity
import com.mimore.app.intelligence.knowledge.AndroidKnowledgeEngine
import com.mimore.app.intelligence.knowledge.AppKnowledgeRegistry
import com.mimore.app.intelligence.knowledge.android.AndroidKnowledgeDomain
import com.mimore.app.intelligence.knowledge.android.AndroidKnowledgeRepository
import com.mimore.app.intelligence.knowledge.android.KnowledgeVerificationStatus
import com.mimore.app.intelligence.learning.LearningEngine
import com.mimore.app.intelligence.learning.RecordedExecutionTrace
import com.mimore.app.intelligence.memory.MemoryProposal
import com.mimore.app.intelligence.memory.MemoryStore
import com.mimore.app.intelligence.memory.TemporaryTaskContext
import com.mimore.app.intelligence.planning.LoopDetectionEngine
import com.mimore.app.intelligence.retrieval.IntelligenceRetriever
import com.mimore.app.intelligence.verification.ActionVerificationResult
import com.mimore.app.intelligence.verification.VerificationStatus
import com.mimore.app.perception.NodeBounds
import com.mimore.app.perception.PiiRedactor
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.RawUiNode
import com.mimore.app.perception.ScreenNavigationState
import com.mimore.app.perception.SemanticUiAnalyzer
import com.mimore.app.perception.UiTreePruner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidIntelligenceSystemTest {

    private class FakeMemoryStore : MemoryStore {
        val entries = MutableStateFlow<List<MemoryRecordEntity>>(emptyList())
        private var nextId = 1L
        override fun observeManageable(): Flow<List<MemoryRecordEntity>> = entries
        override fun observePendingApprovals(): Flow<List<MemoryRecordEntity>> = MutableStateFlow(emptyList())
        override suspend fun getActiveApproved(nowMs: Long): List<MemoryRecordEntity> =
            entries.value.filter { it.userApproved && it.approvalStatus == MemoryApprovalStatus.APPROVED.wireValue }
        override suspend fun findByCategoryAndScope(category: MemoryCategory, scopePackage: String): List<MemoryRecordEntity> =
            entries.value.filter { it.category == category.wireValue && it.scopePackage == scopePackage }
        override suspend fun proposeOrReinforce(proposal: MemoryProposal, nowMs: Long): Long? {
            val id = nextId++
            entries.value = entries.value + MemoryRecordEntity(
                id = id,
                category = proposal.category.wireValue,
                scopePackage = proposal.scopePackage,
                title = proposal.title,
                content = proposal.content,
                structuredPayloadJson = proposal.structuredPayloadJson,
                source = proposal.source.wireValue,
                confidence = proposal.confidence,
                relevanceScore = proposal.relevanceScore,
                userApproved = !proposal.requiresUserApproval,
                approvalStatus = if (proposal.requiresUserApproval) MemoryApprovalStatus.PENDING_APPROVAL.wireValue else MemoryApprovalStatus.APPROVED.wireValue,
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

    private val pruner = UiTreePruner(PiiRedactor(), SemanticUiAnalyzer())

    @Test
    fun `repository covers all six Android domains with verifiable sources and enforces token budget`() {
        val repo = AndroidKnowledgeRepository()
        for (domain in AndroidKnowledgeDomain.entries) {
            val domainRecords = repo.listRecords(domain)
            assertTrue("Expected records for $domain", domainRecords.isNotEmpty())
            assertTrue(domainRecords.all { it.sourceUrl.isNotBlank() && it.instructions.isNotEmpty() })
        }

        val webViewScreen = pruner.prune(
            RawUiNode("com.android.chrome", "android.webkit.WebView", text = "Checkout page", isClickable = false, bounds = NodeBounds(0, 0, 1080, 2000)),
        )
        val retrieved = repo.retrieveRelevant(
            goal = "Open website, pick PDF file, scroll bottom sheet and verify permission on Xiaomi",
            screen = webViewScreen,
            sdkInt = 35,
            manufacturer = "Xiaomi",
            isImeVisible = true,
            milestone = "webview_custom",
            isLoopRecovery = true,
        )
        assertTrue(retrieved.size <= AndroidKnowledgeRepository.DEFAULT_MAX_RECORDS)
        val totalChars = retrieved.sumOf { it.formatCompact().length }
        assertTrue("Expected compact char budget <= 520, got $totalChars", totalChars <= AndroidKnowledgeRepository.DEFAULT_CHAR_BUDGET)
    }

    @Test
    fun `SDK version compatibility and OEM filtering select matching records only`() {
        val repo = AndroidKnowledgeRepository()
        val sdk29Results = repo.retrieveRelevant(
            goal = "Open restricted permission settings on Xiaomi",
            screen = null,
            sdkInt = 29,
            manufacturer = "Xiaomi",
        )
        assertFalse(sdk29Results.any { it.id == "compat.oem.restricted_settings_and_perms" })

        val sdk34Results = repo.retrieveRelevant(
            goal = "Open restricted permission settings on Xiaomi",
            screen = null,
            sdkInt = 34,
            manufacturer = "Xiaomi",
        )
        assertTrue(sdk34Results.any { it.id == "compat.oem.restricted_settings_and_perms" })
    }

    @Test
    fun `confidence updates mark verified runtime knowledge and suppress stale failing records`() {
        val repo = AndroidKnowledgeRepository()
        repo.updateConfidence("app.search.results_vs_prompt", succeeded = true)
        val boosted = repo.listRecords().first { it.id == "app.search.results_vs_prompt" }
        assertEquals(KnowledgeVerificationStatus.RUNTIME_VERIFIED, boosted.lastVerifiedStatus)

        repeat(7) { repo.updateConfidence("os.ime.keyboard_input", succeeded = false) }
        val stale = repo.listRecords().first { it.id == "os.ime.keyboard_input" }
        assertEquals(KnowledgeVerificationStatus.STALE, stale.lastVerifiedStatus)

        val retrieved = repo.retrieveRelevant(goal = "type search query", screen = null, sdkInt = 35, isImeVisible = true)
        assertFalse(retrieved.any { it.id == "os.ime.keyboard_input" })
    }

    @Test
    fun `combined Android and App context retrieves single app module alongside independent Android knowledge`() = runTest {
        val store = FakeMemoryStore()
        val engine = AndroidKnowledgeEngine()
        val retriever = IntelligenceRetriever(engine, AppKnowledgeRegistry(), store, PiiRedactor())
        val resolverScreen = pruner.prune(
            RawUiNode(
                "com.whatsapp",
                "android.widget.FrameLayout",
                children = listOf(
                    RawUiNode("com.whatsapp", "android.widget.ImageButton", contentDescription = "Attach", isClickable = true),
                    RawUiNode("com.whatsapp", "android.widget.TextView", text = "Document", isClickable = true),
                    RawUiNode("com.whatsapp", "android.widget.TextView", text = "Gallery", isClickable = true),
                ),
            ),
        )

        val bundle = retriever.retrieve(
            goal = "Share invoice PDF on WhatsApp",
            screen = resolverScreen,
            deviceContext = DeviceContextSnapshot(foregroundPackage = "com.whatsapp"),
            temporaryContext = TemporaryTaskContext(taskId = 1L, goal = "Share invoice PDF"),
            sdkInt = 35,
            step = 2,
            previousPackage = "com.whatsapp",
            milestone = ScreenNavigationState.ATTACHMENT_SHEET.wireValue,
            previousAction = "TAP: Verified attachment_sheet",
        )

        assertTrue(bundle.promptContext.androidHints.isNotEmpty())
        assertTrue(bundle.promptContext.appKnowledge.contains("WhatsApp"))
    }

    @Test
    fun `loop detection engine catches A-B-A screen oscillation and dynamic learning updates APP memory`() = runTest {
        val loop = LoopDetectionEngine()
        val screenA = pruner.prune(RawUiNode("com.example", "android.widget.FrameLayout", children = listOf(RawUiNode("com.example", "android.widget.Button", text = "Next", isClickable = true, bounds = NodeBounds(10, 10, 200, 80)))))
        val decision = AgentDecision(action = "tap", nodeId = 1)
        repeat(3) { loop.recordObservedScreen(screenA) }
        loop.recordExecutedSignature(screenA.screenHash, "tap#1")

        val eval = loop.evaluateLoop(screenA, decision, "tap#1", "Open next screen")
        assertNotNull(eval)
        assertTrue(eval is LoopDecision.ForceRecovery)

        val memStore = FakeMemoryStore()
        val engine = AndroidKnowledgeEngine()
        val learning = LearningEngine(memStore, PiiRedactor(), engine)
        val outcome = learning.learnFromCompletedTask(
            goal = "Search wireless mouse on Amazon",
            traces = listOf(
                RecordedExecutionTrace(1, "in.amazon.mShop", AgentActionType.TAP, "search_trigger", "Search", null, "Open search", ActionVerificationResult(VerificationStatus.VERIFIED, "Opened")),
                RecordedExecutionTrace(2, "in.amazon.mShop", AgentActionType.TYPE, "search_input", "mouse", null, "Results", ActionVerificationResult(VerificationStatus.VERIFIED, "Results")),
                RecordedExecutionTrace(3, "in.amazon.mShop", AgentActionType.TAP, "list_item", "Logitech Mouse", null, "Detail", ActionVerificationResult(VerificationStatus.VERIFIED, "Detail")),
            ),
            usedMemoryIds = emptyList(),
        )
        assertTrue(outcome.storedMemoryIds.isNotEmpty())
        assertTrue(memStore.entries.value.any { it.category == MemoryCategory.APP.wireValue })
        assertTrue(memStore.entries.value.any { it.category == MemoryCategory.WORKFLOW.wireValue })
    }
}
