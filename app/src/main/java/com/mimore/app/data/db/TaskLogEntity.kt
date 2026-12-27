package com.mimore.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import com.mimore.app.data.auth.SessionManager
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "task_logs",
    indices = [Index(value = ["owner_uid", "timestampMs"])],
)
data class TaskLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "owner_uid", defaultValue = "'local_guest'")
    val ownerUid: String = SessionManager.LOCAL_GUEST_UID,
    val taskId: Long,
    val goal: String,
    val step: Int,
    val packageName: String,
    val shortLabel: String = "",
    val thought: String,
    val action: String,
    val result: String,
    val provider: String,
    val status: String,
    val timestampMs: Long = System.currentTimeMillis(),
)

@Dao
interface TaskLogDao {
    @Query("SELECT * FROM task_logs WHERE owner_uid = :ownerUid ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecentLogs(ownerUid: String, limit: Int = 250): Flow<List<TaskLogEntity>>

    @Insert
    suspend fun insert(log: TaskLogEntity): Long

    @Query("DELETE FROM task_logs WHERE owner_uid = :ownerUid")
    suspend fun clearAll(ownerUid: String)
}
