package com.mimore.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.mimore.app.data.auth.SessionManager
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "local_usage_events",
    indices = [Index(value = ["owner_uid", "clientRequestId"], unique = true)],
)
data class LocalUsageEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "owner_uid", defaultValue = "'local_guest'")
    val ownerUid: String = SessionManager.LOCAL_GUEST_UID,
    val clientRequestId: String,
    val goalPreview: String,
    val localDate: String,
    val timezoneId: String,
    val status: String, // running | completed | failed | cancelled
    val stepsUsed: Int = 0,
    val maxSteps: Int = 20,
    val startedAtMs: Long,
    val finishedAtMs: Long? = null,
)

@Dao
interface LocalUsageEventDao {
    @Query("SELECT * FROM local_usage_events WHERE owner_uid = :ownerUid ORDER BY startedAtMs DESC LIMIT :limit")
    fun observeRecent(ownerUid: String, limit: Int = 200): Flow<List<LocalUsageEventEntity>>

    @Query("SELECT * FROM local_usage_events WHERE owner_uid = :ownerUid AND startedAtMs >= :sinceMs ORDER BY startedAtMs DESC")
    suspend fun listSince(ownerUid: String, sinceMs: Long): List<LocalUsageEventEntity>

    @Query("SELECT * FROM local_usage_events WHERE owner_uid = :ownerUid AND clientRequestId = :clientRequestId LIMIT 1")
    suspend fun findByClientRequestId(ownerUid: String, clientRequestId: String): LocalUsageEventEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(event: LocalUsageEventEntity): Long

    @Query("UPDATE local_usage_events SET status = :status, stepsUsed = :stepsUsed, finishedAtMs = :finishedAtMs WHERE owner_uid = :ownerUid AND clientRequestId = :clientRequestId")
    suspend fun updateOutcome(ownerUid: String, clientRequestId: String, status: String, stepsUsed: Int, finishedAtMs: Long?)

    @Query("DELETE FROM local_usage_events WHERE owner_uid = :ownerUid")
    suspend fun clearAll(ownerUid: String)
}
