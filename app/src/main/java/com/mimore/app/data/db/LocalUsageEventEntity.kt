package com.mimore.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "local_usage_events",
    indices = [Index(value = ["clientRequestId"], unique = true)],
)
data class LocalUsageEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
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
    @Query("SELECT * FROM local_usage_events ORDER BY startedAtMs DESC LIMIT :limit")
    fun observeRecent(limit: Int = 200): Flow<List<LocalUsageEventEntity>>

    @Query("SELECT * FROM local_usage_events WHERE startedAtMs >= :sinceMs ORDER BY startedAtMs DESC")
    suspend fun listSince(sinceMs: Long): List<LocalUsageEventEntity>

    @Query("SELECT * FROM local_usage_events WHERE clientRequestId = :clientRequestId LIMIT 1")
    suspend fun findByClientRequestId(clientRequestId: String): LocalUsageEventEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(event: LocalUsageEventEntity): Long

    @Query("UPDATE local_usage_events SET status = :status, stepsUsed = :stepsUsed, finishedAtMs = :finishedAtMs WHERE clientRequestId = :clientRequestId")
    suspend fun updateOutcome(clientRequestId: String, status: String, stepsUsed: Int, finishedAtMs: Long?)

    @Query("DELETE FROM local_usage_events")
    suspend fun clearAll()
}
