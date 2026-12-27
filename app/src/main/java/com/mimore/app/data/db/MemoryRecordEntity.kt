package com.mimore.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import com.mimore.app.data.auth.SessionManager
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

enum class MemoryCategory(val wireValue: String, val label: String) {
    DEVICE("DEVICE", "Device"),
    USER("USER", "Preference"),
    APP("APP", "App pattern"),
    WORKFLOW("WORKFLOW", "Workflow"),
    CORRECTION("CORRECTION", "Correction"),
    ;

    companion object {
        fun fromWire(value: String?): MemoryCategory {
            return entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: USER
        }
    }
}

enum class MemorySource(val wireValue: String, val label: String) {
    USER_EXPLICIT("USER_EXPLICIT", "User stated"),
    TASK_VERIFIED("TASK_VERIFIED", "Verified execution"),
    USER_CORRECTION("USER_CORRECTION", "User correction"),
    SYSTEM_OBSERVED("SYSTEM_OBSERVED", "Device observed"),
    ;

    companion object {
        fun fromWire(value: String?): MemorySource {
            return entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: SYSTEM_OBSERVED
        }
    }
}

enum class MemoryApprovalStatus(val wireValue: String) {
    APPROVED("APPROVED"),
    PENDING_APPROVAL("PENDING_APPROVAL"),
    REJECTED("REJECTED"),
    ;

    companion object {
        fun fromWire(value: String?): MemoryApprovalStatus {
            return entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: PENDING_APPROVAL
        }
    }
}

@Serializable
data class SemanticWorkflowStep(
    val stepIndex: Int,
    val action: String,
    val semanticRole: String,
    val targetHint: String = "",
    val resIdHint: String? = null,
    val expectedTransition: String = "",
)

@Serializable
data class MemoryWorkflowPayload(
    val goalPattern: String,
    val triggerKeywords: List<String> = emptyList(),
    val targetPackage: String = "",
    val steps: List<SemanticWorkflowStep> = emptyList(),
    val recoveryHint: String = "",
    val adaptabilityRule: String = "Inspect live screen hierarchy and adapt if control IDs or labels changed.",
)

/**
 * Selective structured long-term memory entry across Device, User, App,
 * Workflow, and Correction categories.
 * Separate from transient TaskLogEntity histories and general Library notes.
 */
@Entity(
    tableName = "memory_records",
    indices = [Index(value = ["owner_uid", "category", "scopePackage"])],
)
data class MemoryRecordEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "owner_uid", defaultValue = "'local_guest'")
    val ownerUid: String = SessionManager.LOCAL_GUEST_UID,
    val category: String,
    val scopePackage: String = "*",
    val title: String,
    val content: String,
    val structuredPayloadJson: String = "",
    val source: String = MemorySource.SYSTEM_OBSERVED.wireValue,
    val confidence: Float = 0.7f,
    val relevanceScore: Float = 0.7f,
    val createdAtMs: Long = System.currentTimeMillis(),
    val lastUsedAtMs: Long = System.currentTimeMillis(),
    val lastVerifiedAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long? = null,
    val usageCount: Int = 1,
    val failureCount: Int = 0,
    val userApproved: Boolean = true,
    val approvalStatus: String = MemoryApprovalStatus.APPROVED.wireValue,
    val isSensitive: Boolean = false,
)

fun MemoryRecordEntity.estimatedSizeBytes(): Long {
    return (
        title.toByteArray(Charsets.UTF_8).size +
            content.toByteArray(Charsets.UTF_8).size +
            structuredPayloadJson.toByteArray(Charsets.UTF_8).size +
            scopePackage.toByteArray(Charsets.UTF_8).size +
            category.toByteArray(Charsets.UTF_8).size +
            64
        ).toLong()
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memory_records WHERE owner_uid = :ownerUid AND approvalStatus != 'REJECTED' ORDER BY CASE WHEN approvalStatus = 'PENDING_APPROVAL' THEN 0 ELSE 1 END, confidence DESC, lastVerifiedAtMs DESC")
    fun observeAllManageable(ownerUid: String): Flow<List<MemoryRecordEntity>>

    @Query("SELECT * FROM memory_records WHERE owner_uid = :ownerUid AND approvalStatus = 'APPROVED' AND userApproved = 1 AND (expiresAtMs IS NULL OR expiresAtMs > :nowMs) ORDER BY confidence DESC, lastVerifiedAtMs DESC")
    suspend fun getActiveApproved(ownerUid: String, nowMs: Long = System.currentTimeMillis()): List<MemoryRecordEntity>

    @Query("SELECT * FROM memory_records WHERE owner_uid = :ownerUid AND approvalStatus = 'PENDING_APPROVAL' ORDER BY createdAtMs DESC")
    fun observePendingApprovals(ownerUid: String): Flow<List<MemoryRecordEntity>>

    @Query("SELECT * FROM memory_records WHERE owner_uid = :ownerUid AND category = :category AND scopePackage = :scopePackage AND approvalStatus != 'REJECTED'")
    suspend fun findByCategoryAndScope(ownerUid: String, category: String, scopePackage: String): List<MemoryRecordEntity>

    @Query("SELECT * FROM memory_records WHERE owner_uid = :ownerUid AND id = :id LIMIT 1")
    suspend fun getById(ownerUid: String, id: Long): MemoryRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: MemoryRecordEntity): Long

    @Update
    suspend fun update(record: MemoryRecordEntity)

    @Query("DELETE FROM memory_records WHERE owner_uid = :ownerUid AND id = :id")
    suspend fun deleteById(ownerUid: String, id: Long)

    @Query("DELETE FROM memory_records WHERE owner_uid = :ownerUid AND (approvalStatus = 'REJECTED' OR (expiresAtMs IS NOT NULL AND expiresAtMs <= :nowMs))")
    suspend fun purgeExpiredAndRejected(ownerUid: String, nowMs: Long = System.currentTimeMillis()): Int

    @Query("DELETE FROM memory_records WHERE owner_uid = :ownerUid")
    suspend fun clearAll(ownerUid: String)
}
