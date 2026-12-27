package com.mimore.app.intelligence.memory

import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.db.MemoryApprovalStatus
import com.mimore.app.data.db.MemoryCategory
import com.mimore.app.data.db.MemoryDao
import com.mimore.app.data.db.MemoryRecordEntity
import com.mimore.app.data.db.MemorySource
import com.mimore.app.data.db.estimatedSizeBytes
import com.mimore.app.data.usage.UsageManager
import com.mimore.app.perception.PiiRedactor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

/**
 * Selective Room-backed memory repository enforcing owner_uid isolation, PII redaction,
 * sensitive-data approval gates, deduplication/reinforcement, and confidence decay.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class RoomMemoryStore @Inject constructor(
    private val memoryDao: MemoryDao,
    private val piiRedactor: PiiRedactor,
    private val usageManager: UsageManager,
    private val sessionManager: SessionManager,
) : MemoryStore {

    override fun observeManageable(): Flow<List<MemoryRecordEntity>> =
        sessionManager.activeUidFlow.flatMapLatest { uid ->
            if (uid.isBlank()) flowOf(emptyList()) else memoryDao.observeAllManageable(uid)
        }

    override fun observePendingApprovals(): Flow<List<MemoryRecordEntity>> =
        sessionManager.activeUidFlow.flatMapLatest { uid ->
            if (uid.isBlank()) flowOf(emptyList()) else memoryDao.observePendingApprovals(uid)
        }

    override suspend fun getActiveApproved(nowMs: Long): List<MemoryRecordEntity> {
        val ownerUid = sessionManager.currentUid ?: return emptyList()
        return memoryDao.getActiveApproved(ownerUid, nowMs)
    }

    override suspend fun findByCategoryAndScope(category: MemoryCategory, scopePackage: String): List<MemoryRecordEntity> {
        val ownerUid = sessionManager.currentUid ?: return emptyList()
        return memoryDao.findByCategoryAndScope(ownerUid, category.wireValue, scopePackage)
    }

    override suspend fun proposeOrReinforce(proposal: MemoryProposal, nowMs: Long): Long? {
        val ownerUid = sessionManager.currentUid ?: return null
        val cleanTitle = piiRedactor.redactText(proposal.title.trim())
        val cleanContent = piiRedactor.redactText(proposal.content.trim())
        val cleanJson = piiRedactor.redactText(proposal.structuredPayloadJson.trim())

        if (cleanTitle.isBlank() || cleanContent.length < 10) return null
        if (containsBlockedSecretMarker(cleanTitle) || containsBlockedSecretMarker(cleanContent) || containsBlockedSecretMarker(cleanJson)) {
            return null
        }

        val sensitive = proposal.isSensitive || looksSensitivePersonalInfo("$cleanTitle $cleanContent")
        val needsApproval = proposal.requiresUserApproval || sensitive
        val scope = proposal.scopePackage.trim().ifEmpty { "*" }

        val existing = memoryDao.findByCategoryAndScope(ownerUid, proposal.category.wireValue, scope)
            .firstOrNull {
                it.title.equals(cleanTitle, ignoreCase = true) ||
                    (proposal.category == MemoryCategory.WORKFLOW && tokenOverlap(it.title, cleanTitle) >= 0.72f)
            }

        if (existing != null) {
            val boostedConfidence = min(0.98f, existing.confidence + 0.08f)
            val updated = existing.copy(
                content = if (cleanContent.length >= existing.content.length) cleanContent else existing.content,
                structuredPayloadJson = cleanJson.ifBlank { existing.structuredPayloadJson },
                confidence = boostedConfidence,
                relevanceScore = max(existing.relevanceScore, proposal.relevanceScore.coerceIn(0.1f, 1.0f)),
                lastUsedAtMs = nowMs,
                lastVerifiedAtMs = nowMs,
                expiresAtMs = proposal.expiresAtMs ?: existing.expiresAtMs,
                usageCount = existing.usageCount + 1,
                isSensitive = existing.isSensitive || sensitive,
            )
            memoryDao.update(updated)
            return existing.id
        }

        val approval = if (needsApproval) MemoryApprovalStatus.PENDING_APPROVAL else MemoryApprovalStatus.APPROVED
        val entity = MemoryRecordEntity(
            ownerUid = ownerUid,
            category = proposal.category.wireValue,
            scopePackage = scope,
            title = cleanTitle.take(80),
            content = cleanContent.take(420),
            structuredPayloadJson = cleanJson.take(2400),
            source = proposal.source.wireValue,
            confidence = proposal.confidence.coerceIn(0.1f, 1.0f),
            relevanceScore = proposal.relevanceScore.coerceIn(0.1f, 1.0f),
            createdAtMs = nowMs,
            lastUsedAtMs = nowMs,
            lastVerifiedAtMs = nowMs,
            expiresAtMs = proposal.expiresAtMs,
            usageCount = 1,
            failureCount = 0,
            userApproved = approval == MemoryApprovalStatus.APPROVED,
            approvalStatus = approval.wireValue,
            isSensitive = sensitive,
        )
        val currentUsedBytes = memoryDao.observeAllManageable(ownerUid).first().sumOf { it.estimatedSizeBytes() }
        val limitBytes = usageManager.currentMemoryLimitBytes()
        if (currentUsedBytes + entity.estimatedSizeBytes() > limitBytes) {
            return null
        }
        return memoryDao.insert(entity)
    }

    override suspend fun approveMemory(id: Long, nowMs: Long) {
        val ownerUid = sessionManager.currentUid ?: return
        val current = memoryDao.getById(ownerUid, id) ?: return
        memoryDao.update(
            current.copy(
                userApproved = true,
                approvalStatus = MemoryApprovalStatus.APPROVED.wireValue,
                confidence = max(current.confidence, 0.85f),
                lastVerifiedAtMs = nowMs,
            ),
        )
    }

    override suspend fun rejectMemory(id: Long) {
        val ownerUid = sessionManager.currentUid ?: return
        val current = memoryDao.getById(ownerUid, id) ?: return
        memoryDao.update(
            current.copy(
                userApproved = false,
                approvalStatus = MemoryApprovalStatus.REJECTED.wireValue,
            ),
        )
    }

    override suspend fun updateMemoryContent(id: Long, newTitle: String, newContent: String, nowMs: Long) {
        val ownerUid = sessionManager.currentUid ?: return
        val current = memoryDao.getById(ownerUid, id) ?: return
        val cleanTitle = piiRedactor.redactText(newTitle.trim())
        val cleanContent = piiRedactor.redactText(newContent.trim())
        if (cleanTitle.isBlank() || cleanContent.isBlank()) return
        memoryDao.update(
            current.copy(
                title = cleanTitle.take(80),
                content = cleanContent.take(420),
                userApproved = true,
                approvalStatus = MemoryApprovalStatus.APPROVED.wireValue,
                source = MemorySource.USER_EXPLICIT.wireValue,
                lastVerifiedAtMs = nowMs,
                confidence = max(current.confidence, 0.90f),
                failureCount = 0,
            ),
        )
    }

    override suspend fun deleteMemory(id: Long) {
        val ownerUid = sessionManager.currentUid ?: return
        memoryDao.deleteById(ownerUid, id)
    }

    override suspend fun markUsedAndVerified(ids: List<Long>, verified: Boolean, nowMs: Long) {
        val ownerUid = sessionManager.currentUid ?: return
        for (id in ids) {
            val current = memoryDao.getById(ownerUid, id) ?: continue
            val updated = if (verified) {
                current.copy(
                    usageCount = current.usageCount + 1,
                    lastUsedAtMs = nowMs,
                    lastVerifiedAtMs = nowMs,
                    confidence = min(0.99f, current.confidence + 0.04f),
                )
            } else {
                val nextFailures = current.failureCount + 1
                val decayed = max(0.10f, current.confidence - 0.16f)
                val expireIfBroken = if (nextFailures >= 3 && current.category != MemoryCategory.CORRECTION.wireValue) {
                    nowMs + THREE_DAYS_MS
                } else {
                    current.expiresAtMs
                }
                current.copy(
                    lastUsedAtMs = nowMs,
                    failureCount = nextFailures,
                    confidence = decayed,
                    expiresAtMs = expireIfBroken,
                )
            }
            memoryDao.update(updated)
        }
    }

    override suspend fun purgeExpired(nowMs: Long): Int {
        val ownerUid = sessionManager.currentUid ?: return 0
        return memoryDao.purgeExpiredAndRejected(ownerUid, nowMs)
    }

    companion object {
        private const val THREE_DAYS_MS = 3L * 24 * 60 * 60 * 1000L

        private val sensitiveKeywords = listOf(
            "address",
            "pincode",
            "home location",
            "office location",
            "phone",
            "mobile",
            "email",
            "bank",
            "upi",
            "card",
            "salary",
            "income",
            "medical",
            "aadhaar",
            "pan ",
        )

        fun looksSensitivePersonalInfo(text: String): Boolean {
            val lower = text.lowercase()
            return sensitiveKeywords.any { lower.contains(it) }
        }

        fun containsBlockedSecretMarker(text: String): Boolean {
            return text.contains("[REDACTED_PASSWORD]") ||
                text.contains("[REDACTED_OTP]") ||
                text.contains("[REDACTED_CARD]") ||
                text.contains("[REDACTED_CVV]") ||
                text.contains("[REDACTED_UPI]") ||
                text.contains("[REDACTED_SENSITIVE]")
        }

        private fun tokenOverlap(a: String, b: String): Float {
            val tokensA = a.lowercase().split(Regex("""\W+""")).filter { it.length >= 3 }.toSet()
            val tokensB = b.lowercase().split(Regex("""\W+""")).filter { it.length >= 3 }.toSet()
            if (tokensA.isEmpty() || tokensB.isEmpty()) return 0f
            val shared = tokensA.intersect(tokensB).size.toFloat()
            val union = tokensA.union(tokensB).size.toFloat()
            return shared / union
        }
    }
}
