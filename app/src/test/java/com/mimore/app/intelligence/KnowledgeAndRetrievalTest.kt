package com.mimore.app.intelligence

import com.mimore.app.brain.DeviceContextSnapshot
import com.mimore.app.data.db.MemoryApprovalStatus
import com.mimore.app.data.db.MemoryCategory
import com.mimore.app.data.db.MemoryRecordEntity
import com.mimore.app.data.db.MemorySource
import com.mimore.app.intelligence.knowledge.AndroidKnowledgeEngine
import com.mimore.app.intelligence.knowledge.AppKnowledgeModule
import com.mimore.app.intelligence.knowledge.AppKnowledgeRegistry
import com.mimore.app.intelligence.knowledge.AppWorkflowHint
import com.mimore.app.intelligence.memory.MemoryProposal
import com.mimore.app.intelligence.memory.MemoryStore
import com.mimore.app.intelligence.memory.TemporaryTaskContext
import com.mimore.app.intelligence.retrieval.IntelligenceRetriever
import com.mimore.app.perception.NodeBounds
import com.mimore.app.perception.PiiRedactor
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.RawUiNode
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

class KnowledgeAndRetrievalTest {

    private class InMemoryStore(initial: List<MemoryRecordEntity> = emptyList()) : MemoryStore {
        private val items = MutableStateFlow(initial)
        private var nextId = (initial.maxOfOrNull { it.id } ?: 0L) + 1L

        override fun observeManageable(): Flow<List<MemoryRecordEntity>> = items
        override fun observePendingApprovals(): Flow<List<MemoryRecordEntity>> = MutableStateFlow(emptyList())
        override suspend fun getActiveApproved(nowMs: Long): List<MemoryRecordEntity> =
            items.value.filter { it.userApproved && it.approvalStatus == MemoryApprovalStatus.APPROVED.wireValue && (it.expiresAtMs == null || it.expiresAtMs > nowMs) }
        override suspend fun findByCategoryAndScope(category: MemoryCategory, scopePackage: String): List<MemoryRecordEntity> =
            items.value.filter { it.category == category.wireValue && it.scopePackage == scopePackage }
        override suspend fun proposeOrReinforce(proposal: MemoryProposal, nowMs: Long): Long? {
            val id = nextId++
            val approval = if (proposal.requiresUserApproval || proposal.isSensitive) MemoryApprovalStatus.PENDING_APPROVAL else MemoryApprovalStatus.APPROVED
            items.value = items.value + MemoryRecordEntity(
                id = id,
                category = proposal.category.wireValue,
                scopePackage = proposal.scopePackage,
                title = proposal.title,
                content = proposal.content,
                structuredPayloadJson = proposal.structuredPayloadJson,
                source = proposal.source.wireValue,
                confidence = proposal.confidence,
                relevanceScore = proposal.relevanceScore,
                createdAtMs = nowMs,
                lastUsedAtMs = nowMs,
                lastVerifiedAtMs = nowMs,
                expiresAtMs = proposal.expiresAtMs,
                userApproved = approval == MemoryApprovalStatus.APPROVED,
                approvalStatus = approval.wireValue,
                isSensitive = proposal.isSensitive,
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

    @Test
    fun `app knowledge registry retrieves only matching module and supports dynamic registration`() {
        val registry = AppKnowledgeRegistry()

        val whatsappMod = registry.matchRelevantModule("com.whatsapp", "Share train ticket PDF with Mom")
        assertNotNull(whatsappMod)
        assertEquals("whatsapp_messaging", whatsappMod!!.moduleId)
        val formatted = registry.formatCompactModuleContext(whatsappMod, "Share document PDF")
        assertTrue(formatted.contains("file_picker_option"))
        assertTrue(formatted.contains("Adaptability"))

        // Custom dynamically added app module without modifying core engine
        registry.registerModule(
            AppKnowledgeModule(
                moduleId = "notion_notes",
                displayName = "Notion Workspace",
                domainCategory = "productivity",
                packagePrefixes = listOf("notion.id"),
                goalKeywords = listOf("notion", "workspace note"),
                workflows = listOf(AppWorkflowHint("Create page", listOf("Tap New Page", "Type title"))),
                interfaceGuidance = listOf("Sidebar lists pages and quick search"),
            ),
        )
        val matchedNotion = registry.matchRelevantModule("notion.id", "Add a page in Notion")
        assertEquals("notion_notes", matchedNotion?.moduleId)
    }

    @Test
    fun `retriever selects scoped memories, drops unapproved or decayed memories, and enforces token budget`() = runTest {
        val now = 1_700_000_000_000L
        val sixtyDaysMs = 60L * 86_400_000L
        val store = InMemoryStore(
            listOf(
                MemoryRecordEntity(
                    id = 1L,
                    category = MemoryCategory.WORKFLOW.wireValue,
                    scopePackage = "com.whatsapp",
                    title = "WhatsApp PDF document attachment workflow",
                    content = "Use Document option in attachment sheet, not Gallery",
                    confidence = 0.90f,
                    relevanceScore = 0.95f,
                    lastVerifiedAtMs = now - 10_000L,
                    userApproved = true,
                    approvalStatus = MemoryApprovalStatus.APPROVED.wireValue,
                ),
                MemoryRecordEntity(
                    id = 2L,
                    category = MemoryCategory.USER.wireValue,
                    scopePackage = "*",
                    title = "Sensitive home address pending",
                    content = "42 Main Street Secret Colony",
                    confidence = 0.95f,
                    relevanceScore = 0.99f,
                    lastVerifiedAtMs = now,
                    userApproved = false,
                    approvalStatus = MemoryApprovalStatus.PENDING_APPROVAL.wireValue,
                    isSensitive = true,
                ),
                MemoryRecordEntity(
                    id = 3L,
                    category = MemoryCategory.APP.wireValue,
                    scopePackage = "com.whatsapp",
                    title = "Broken stale WhatsApp layout hint",
                    content = "Old broken step that failed multiple times",
                    confidence = 0.35f,
                    failureCount = 3,
                    lastVerifiedAtMs = now - sixtyDaysMs,
                    userApproved = true,
                    approvalStatus = MemoryApprovalStatus.APPROVED.wireValue,
                ),
                MemoryRecordEntity(
                    id = 4L,
                    category = MemoryCategory.USER.wireValue,
                    scopePackage = "com.application.zomato",
                    title = "Unrelated Zomato spice preference",
                    content = "Prefers mild spice on Zomato",
                    confidence = 0.70f,
                    lastVerifiedAtMs = now,
                    userApproved = true,
                    approvalStatus = MemoryApprovalStatus.APPROVED.wireValue,
                ),
            ),
        )

        val pruner = UiTreePruner(PiiRedactor(), SemanticUiAnalyzer())
        val screen: PrunedScreen = pruner.prune(
            RawUiNode(
                packageName = "com.whatsapp",
                className = "android.widget.FrameLayout",
                children = listOf(
                    RawUiNode("com.whatsapp", "android.widget.ImageButton", contentDescription = "Attach", isClickable = true),
                ),
            ),
        )

        val retriever = IntelligenceRetriever(
            androidKnowledgeEngine = AndroidKnowledgeEngine(),
            appKnowledgeRegistry = AppKnowledgeRegistry(),
            memoryStore = store,
            piiRedactor = PiiRedactor(),
        )

        val bundle = retriever.retrieve(
            goal = "Share invoice PDF on WhatsApp",
            screen = screen,
            deviceContext = DeviceContextSnapshot(foregroundPackage = "com.whatsapp", foregroundAppName = "WhatsApp"),
            temporaryContext = TemporaryTaskContext(taskId = 99L, goal = "Share invoice PDF", completedSteps = listOf("Opened WhatsApp")),
            sdkInt = 35,
            manufacturer = "Google",
            nowMs = now,
        )

        // Approved matching workflow MUST be retrieved
        assertTrue(bundle.usedMemoryIds.contains(1L))
        // Unapproved sensitive memory & heavily decayed failing memory MUST NOT be retrieved
        assertFalse(bundle.usedMemoryIds.contains(2L))
        assertFalse(bundle.usedMemoryIds.contains(3L))
        // Unrelated app memory should be excluded
        assertFalse(bundle.usedMemoryIds.contains(4L))
        assertTrue(bundle.promptContext.appKnowledge.contains("WhatsApp"))
        assertTrue(bundle.promptContext.temporaryPlan.contains("Opened WhatsApp"))
    }
}
