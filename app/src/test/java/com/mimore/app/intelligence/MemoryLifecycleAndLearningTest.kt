package com.mimore.app.intelligence

import com.mimore.app.brain.AgentActionType
import com.mimore.app.brain.AgentDecision
import com.mimore.app.data.db.MemoryApprovalStatus
import com.mimore.app.data.db.MemoryCategory
import com.mimore.app.data.db.MemoryRecordEntity
import com.mimore.app.data.db.MemorySource
import com.mimore.app.intelligence.learning.LearningEngine
import com.mimore.app.intelligence.learning.RecordedExecutionTrace
import com.mimore.app.intelligence.memory.MemoryProposal
import com.mimore.app.intelligence.memory.MemoryStore
import com.mimore.app.intelligence.memory.RoomMemoryStore
import com.mimore.app.intelligence.verification.ActionVerificationResult
import com.mimore.app.intelligence.verification.VerificationStatus
import com.mimore.app.perception.PiiRedactor
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.PrunedUiNode
import com.mimore.app.perception.ScreenNavigationState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryLifecycleAndLearningTest {

    private class FakeMemoryStore(private val piiRedactor: PiiRedactor = PiiRedactor()) : MemoryStore {
        val backing = mutableListOf<MemoryRecordEntity>()
        private val flow = MutableStateFlow<List<MemoryRecordEntity>>(emptyList())
        private var nextId = 1L

        private fun publish() {
            flow.value = backing.toList()
        }

        override fun observeManageable(): Flow<List<MemoryRecordEntity>> = flow
        override fun observePendingApprovals(): Flow<List<MemoryRecordEntity>> = flow

        override suspend fun getActiveApproved(nowMs: Long): List<MemoryRecordEntity> =
            backing.filter { it.userApproved && it.approvalStatus == MemoryApprovalStatus.APPROVED.wireValue && (it.expiresAtMs == null || it.expiresAtMs > nowMs) }

        override suspend fun findByCategoryAndScope(category: MemoryCategory, scopePackage: String): List<MemoryRecordEntity> =
            backing.filter { it.category == category.wireValue && it.scopePackage == scopePackage && it.approvalStatus != MemoryApprovalStatus.REJECTED.wireValue }

        override suspend fun proposeOrReinforce(proposal: MemoryProposal, nowMs: Long): Long? {
            val cleanTitle = piiRedactor.redactText(proposal.title.trim())
            val cleanContent = piiRedactor.redactText(proposal.content.trim())
            val cleanJson = piiRedactor.redactText(proposal.structuredPayloadJson.trim())
            if (cleanTitle.isBlank() || cleanContent.length < 10) return null
            if (RoomMemoryStore.containsBlockedSecretMarker(cleanContent) || RoomMemoryStore.containsBlockedSecretMarker(cleanTitle)) return null

            val sensitive = proposal.isSensitive || RoomMemoryStore.looksSensitivePersonalInfo("$cleanTitle $cleanContent")
            val needsApproval = proposal.requiresUserApproval || sensitive
            val approval = if (needsApproval) MemoryApprovalStatus.PENDING_APPROVAL else MemoryApprovalStatus.APPROVED
            val id = nextId++
            backing += MemoryRecordEntity(
                id = id,
                category = proposal.category.wireValue,
                scopePackage = proposal.scopePackage,
                title = cleanTitle,
                content = cleanContent,
                structuredPayloadJson = cleanJson,
                source = proposal.source.wireValue,
                confidence = proposal.confidence,
                relevanceScore = proposal.relevanceScore,
                createdAtMs = nowMs,
                lastUsedAtMs = nowMs,
                lastVerifiedAtMs = nowMs,
                expiresAtMs = proposal.expiresAtMs,
                userApproved = approval == MemoryApprovalStatus.APPROVED,
                approvalStatus = approval.wireValue,
                isSensitive = sensitive,
            )
            publish()
            return id
        }

        override suspend fun approveMemory(id: Long, nowMs: Long) {
            val idx = backing.indexOfFirst { it.id == id }
            if (idx >= 0) {
                backing[idx] = backing[idx].copy(
                    userApproved = true,
                    approvalStatus = MemoryApprovalStatus.APPROVED.wireValue,
                    lastVerifiedAtMs = nowMs,
                )
                publish()
            }
        }

        override suspend fun rejectMemory(id: Long) {
            val idx = backing.indexOfFirst { it.id == id }
            if (idx >= 0) {
                backing[idx] = backing[idx].copy(userApproved = false, approvalStatus = MemoryApprovalStatus.REJECTED.wireValue)
                publish()
            }
        }

        override suspend fun updateMemoryContent(id: Long, newTitle: String, newContent: String, nowMs: Long) {
            val idx = backing.indexOfFirst { it.id == id }
            if (idx >= 0) {
                backing[idx] = backing[idx].copy(
                    title = newTitle,
                    content = newContent,
                    userApproved = true,
                    approvalStatus = MemoryApprovalStatus.APPROVED.wireValue,
                    lastVerifiedAtMs = nowMs,
                )
                publish()
            }
        }

        override suspend fun deleteMemory(id: Long) {
            backing.removeAll { it.id == id }
            publish()
        }

        override suspend fun markUsedAndVerified(ids: List<Long>, verified: Boolean, nowMs: Long) {
            for (id in ids) {
                val idx = backing.indexOfFirst { it.id == id }
                if (idx >= 0) {
                    val cur = backing[idx]
                    backing[idx] = if (verified) {
                        cur.copy(usageCount = cur.usageCount + 1, confidence = (cur.confidence + 0.05f).coerceAtMost(0.99f), lastVerifiedAtMs = nowMs)
                    } else {
                        cur.copy(failureCount = cur.failureCount + 1, confidence = (cur.confidence - 0.16f).coerceAtLeast(0.10f))
                    }
                }
            }
            publish()
        }

        override suspend fun purgeExpired(nowMs: Long): Int = 0
    }

    @Test
    fun `refuses PII secrets and gates sensitive memories behind explicit approval`() = runTest {
        val store = FakeMemoryStore()

        // Secrets must be dropped outright
        val rejectedOtp = store.proposeOrReinforce(
            MemoryProposal(
                category = MemoryCategory.USER,
                title = "Login OTP",
                content = "Your verification code is 492817",
                source = MemorySource.TASK_VERIFIED,
            ),
        )
        assertNull(rejectedOtp)

        // Personal address must require approval before becoming active
        val addrId = store.proposeOrReinforce(
            MemoryProposal(
                category = MemoryCategory.USER,
                title = "Home delivery pincode",
                content = "Preferred delivery address is Indiranagar 560038",
                source = MemorySource.USER_EXPLICIT,
            ),
        )
        assertNotNull(addrId)
        assertTrue(store.getActiveApproved().isEmpty())

        store.approveMemory(addrId!!)
        assertEquals(1, store.getActiveApproved().size)

        // User can edit/correct & delete
        store.updateMemoryContent(addrId, "Work delivery area", "Deliver to Koramangala instead")
        assertEquals("Work delivery area", store.getActiveApproved().first().title)

        store.deleteMemory(addrId)
        assertTrue(store.getActiveApproved().isEmpty())
    }

    @Test
    fun `learns explicit procedural directives, verified semantic workflows without coordinates, and user corrections`() = runTest {
        val store = FakeMemoryStore()
        val learning = LearningEngine(store, PiiRedactor())

        // 1. Explicit procedural rule requires approval and binds cleanly to WhatsApp
        val ruleOutcome = learning.ingestExplicitUserDirective(
            "Whenever I ask you to share a document on WhatsApp, use the document attachment workflow, not the image gallery.",
        )
        assertEquals(1, ruleOutcome.storedMemoryIds.size)
        val ruleMem = store.backing.first { it.id == ruleOutcome.storedMemoryIds.first() }
        assertEquals(MemoryCategory.WORKFLOW.wireValue, ruleMem.category)
        assertEquals("com.whatsapp", ruleMem.scopePackage)
        assertEquals(MemoryApprovalStatus.PENDING_APPROVAL.wireValue, ruleMem.approvalStatus)

        // 2. Completed multi-step verified execution extracts semantic steps (no coordinates)
        val wfOutcome = learning.learnFromCompletedTask(
            goal = "Search wireless mouse in Amazon and filter rating",
            traces = listOf(
                RecordedExecutionTrace(
                    stepIndex = 1,
                    packageName = "in.amazon.mShop.android.shopping",
                    actionType = AgentActionType.TAP,
                    semanticRole = "search_trigger",
                    targetLabel = "Search Amazon.in",
                    resId = "search_bar",
                    expectedTransition = "Open search input",
                    verification = ActionVerificationResult(VerificationStatus.VERIFIED, "Verified search input opened", observedScreenChanged = true),
                ),
                RecordedExecutionTrace(
                    stepIndex = 2,
                    packageName = "in.amazon.mShop.android.shopping",
                    actionType = AgentActionType.TYPE,
                    semanticRole = "search_input",
                    targetLabel = "wireless mouse",
                    resId = "search_src_text",
                    expectedTransition = "Submit product search",
                    verification = ActionVerificationResult(VerificationStatus.VERIFIED, "Verified results page", observedScreenChanged = true),
                ),
            ),
            usedMemoryIds = emptyList(),
        )
        assertEquals(1, wfOutcome.storedMemoryIds.size)
        val wfMem = store.backing.first { it.id == wfOutcome.storedMemoryIds.first() }
        assertEquals(MemoryCategory.WORKFLOW.wireValue, wfMem.category)
        assertTrue(wfMem.structuredPayloadJson.contains("search_trigger"))
        assertFalse(wfMem.structuredPayloadJson.contains("x_pct"))

        // 3. Transient one-off weather lookup does NOT pollute workflow memory
        val ephemeral = learning.learnFromCompletedTask(
            goal = "What is the weather",
            traces = listOf(
                RecordedExecutionTrace(
                    stepIndex = 1,
                    packageName = "com.google.android.googlequicksearchbox",
                    actionType = AgentActionType.WAIT,
                    semanticRole = "screen",
                    targetLabel = "",
                    resId = null,
                    expectedTransition = "",
                    verification = ActionVerificationResult(VerificationStatus.VERIFIED, "Wait"),
                ),
            ),
            usedMemoryIds = emptyList(),
        )
        assertTrue(ephemeral.storedMemoryIds.isEmpty())

        // 4. User declining confirmation creates CORRECTION memory and penalizes injected memory confidence
        val screen = PrunedScreen(
            packageName = "com.whatsapp",
            nodes = emptyList(),
            nodeTargets = emptyMap(),
            compactText = "",
            screenHash = "h1",
            structuralFingerprint = "fp1",
            clickableCount = 1,
            estimatedTokens = 10,
            navigationState = ScreenNavigationState.CONVERSATION_THREAD,
        )
        val corrOutcome = learning.learnFromUserOverrideOrFailure(
            goal = "Send document",
            screen = screen,
            lastDecision = AgentDecision(thought = "Tap Send button", action = "tap", nodeId = 3),
            targetNode = PrunedUiNode(nodeId = 3, cls = "ImageButton", desc = "Send", bounds = "[0,0,10,10]", semanticRole = "send_action"),
            usedMemoryIds = listOf(wfMem.id),
            reason = "User declined confirmation",
            userExplicitlyRejected = true,
        )
        assertEquals(1, corrOutcome.storedMemoryIds.size)
        val corrMem = store.backing.first { it.id == corrOutcome.storedMemoryIds.first() }
        assertEquals(MemoryCategory.CORRECTION.wireValue, corrMem.category)
        val penalized = store.backing.first { it.id == wfMem.id }
        assertTrue(penalized.failureCount == 1 && penalized.confidence < 0.78f)
    }
}
