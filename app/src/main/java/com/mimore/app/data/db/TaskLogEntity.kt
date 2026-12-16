package com.mimore.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "task_logs")
data class TaskLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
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
    @Query("SELECT * FROM task_logs ORDER BY timestampMs DESC LIMIT :limit")
    fun observeRecentLogs(limit: Int = 250): Flow<List<TaskLogEntity>>

    @Insert
    suspend fun insert(log: TaskLogEntity): Long

    @Query("DELETE FROM task_logs")
    suspend fun clearAll()
}
