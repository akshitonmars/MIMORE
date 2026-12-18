package com.mimore.app.intelligence.memory

import com.mimore.app.data.db.MemoryApprovalStatus
import com.mimore.app.data.db.MemoryCategory
import com.mimore.app.data.db.MemoryRecordEntity
import com.mimore.app.data.db.MemorySource
import kotlinx.coroutines.flow.Flow

data class TemporaryTaskContext(
    val taskId: Long,
    val goal: String,
    val targetPackage: String? = null,
    val currentPackage: String = "",
    val currentNavigationState: String = "unknown",
    val completedSteps: List<String> = emptyList(),
    val remainingObjectives: List<String> = emptyList(),
    val lastVerificationStatus: String = "",
    val recoveryHint: String = "",
    val interrupted: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

data class MemoryProposal(
    val category: MemoryCategory,
    val scopePackage: String = "*",
    val title: String,
    val content: String,
    val structuredPayloadJson: String = "",
    val source: MemorySource,
    val confidence: Float = 0.7f,
    val relevanceScore: Float = 0.75f,
    val expiresAtMs: Long? = null,
    val isSensitive: Boolean = false,
    val requiresUserApproval: Boolean = false,
)

interface MemoryStore {
    fun observeManageable(): Flow<List<MemoryRecordEntity>>
    fun observePendingApprovals(): Flow<List<MemoryRecordEntity>>
    suspend fun getActiveApproved(nowMs: Long = System.currentTimeMillis()): List<MemoryRecordEntity>
    suspend fun findByCategoryAndScope(category: MemoryCategory, scopePackage: String): List<MemoryRecordEntity>
    suspend fun proposeOrReinforce(proposal: MemoryProposal, nowMs: Long = System.currentTimeMillis()): Long?
    suspend fun approveMemory(id: Long, nowMs: Long = System.currentTimeMillis())
    suspend fun rejectMemory(id: Long)
    suspend fun updateMemoryContent(id: Long, newTitle: String, newContent: String, nowMs: Long = System.currentTimeMillis())
    suspend fun deleteMemory(id: Long)
    suspend fun markUsedAndVerified(ids: List<Long>, verified: Boolean, nowMs: Long = System.currentTimeMillis())
    suspend fun purgeExpired(nowMs: Long = System.currentTimeMillis()): Int
}
