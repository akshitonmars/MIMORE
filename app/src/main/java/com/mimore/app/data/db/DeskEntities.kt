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

@Entity(
    tableName = "desk_tabs",
    indices = [Index(value = ["owner_uid", "orderIndex"])],
)
data class DeskTabEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "owner_uid", defaultValue = "'local_guest'")
    val ownerUid: String = SessionManager.LOCAL_GUEST_UID,
    val url: String,
    val title: String = "",
    val lastVisitedAt: Long = System.currentTimeMillis(),
    val isPinned: Boolean = false,
    val orderIndex: Int = 0,
)

@Entity(
    tableName = "desk_bookmarks",
    indices = [Index(value = ["owner_uid", "url"], unique = true)],
)
data class DeskBookmarkEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "owner_uid", defaultValue = "'local_guest'")
    val ownerUid: String = SessionManager.LOCAL_GUEST_UID,
    val url: String,
    val title: String = "",
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "desk_tasks",
    indices = [Index(value = ["owner_uid", "status", "updatedAt"])],
)
data class DeskTaskEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "owner_uid", defaultValue = "'local_guest'")
    val ownerUid: String = SessionManager.LOCAL_GUEST_UID,
    val type: String, // ONE_SHOT | WATCH | SCHEDULED
    val goal: String,
    val targetUrl: String = "",
    val condition: String = "",
    val intervalMinutes: Int = 60,
    val status: String = "RUNNING", // RUNNING | WATCHING | PAUSED | NEEDS_USER | DONE | FAILED
    val statusLine: String = "",
    val pauseReason: String? = null,
    val lastSnapshotHash: String = "",
    val lastExcerpt: String = "",
    val lastCheckedAt: Long = 0L,
    val resultTitle: String = "",
    val resultSummary: String = "",
    val resultHighlightsJson: String = "[]",
    val resultSourcesJson: String = "[]",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Dao
interface DeskTabDao {
    @Query("SELECT * FROM desk_tabs WHERE owner_uid = :ownerUid ORDER BY isPinned DESC, orderIndex ASC, lastVisitedAt DESC")
    fun observeTabs(ownerUid: String): Flow<List<DeskTabEntity>>

    @Query("SELECT * FROM desk_tabs WHERE owner_uid = :ownerUid ORDER BY isPinned DESC, orderIndex ASC, lastVisitedAt DESC")
    suspend fun getTabs(ownerUid: String): List<DeskTabEntity>

    @Query("SELECT * FROM desk_tabs WHERE owner_uid = :ownerUid AND id = :id LIMIT 1")
    suspend fun getById(ownerUid: String, id: Long): DeskTabEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(tab: DeskTabEntity): Long

    @Update
    suspend fun update(tab: DeskTabEntity)

    @Query("DELETE FROM desk_tabs WHERE owner_uid = :ownerUid AND id = :id")
    suspend fun deleteById(ownerUid: String, id: Long)

    @Query("DELETE FROM desk_tabs WHERE owner_uid = :ownerUid")
    suspend fun clearAll(ownerUid: String)
}

@Dao
interface DeskBookmarkDao {
    @Query("SELECT * FROM desk_bookmarks WHERE owner_uid = :ownerUid ORDER BY createdAt DESC")
    fun observeBookmarks(ownerUid: String): Flow<List<DeskBookmarkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(bookmark: DeskBookmarkEntity): Long

    @Query("DELETE FROM desk_bookmarks WHERE owner_uid = :ownerUid AND url = :url")
    suspend fun deleteByUrl(ownerUid: String, url: String)

    @Query("DELETE FROM desk_bookmarks WHERE owner_uid = :ownerUid")
    suspend fun clearAll(ownerUid: String)
}

@Dao
interface DeskTaskDao {
    @Query("SELECT * FROM desk_tasks WHERE owner_uid = :ownerUid ORDER BY updatedAt DESC LIMIT 120")
    fun observeTasks(ownerUid: String): Flow<List<DeskTaskEntity>>

    @Query("SELECT * FROM desk_tasks WHERE owner_uid = :ownerUid AND id = :id LIMIT 1")
    suspend fun getById(ownerUid: String, id: Long): DeskTaskEntity?

    @Query("SELECT * FROM desk_tasks WHERE owner_uid = :ownerUid AND status IN ('WATCHING') AND type IN ('WATCH', 'SCHEDULED')")
    suspend fun getActiveWatches(ownerUid: String): List<DeskTaskEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(task: DeskTaskEntity): Long

    @Update
    suspend fun update(task: DeskTaskEntity)

    @Query("DELETE FROM desk_tasks WHERE owner_uid = :ownerUid AND id = :id")
    suspend fun deleteById(ownerUid: String, id: Long)

    @Query("DELETE FROM desk_tasks WHERE owner_uid = :ownerUid")
    suspend fun clearAll(ownerUid: String)
}

@Entity(
    tableName = "desk_threads",
    indices = [Index(value = ["owner_uid", "updatedAt"])],
)
data class DeskThreadEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "owner_uid", defaultValue = "'local_guest'")
    val ownerUid: String = SessionManager.LOCAL_GUEST_UID,
    val title: String,
    val summary: String = "",
    val status: String = "IDLE", // IDLE | RUNNING | NEEDS_USER | DONE | FAILED
    val stepCount: Int = 0,
    @ColumnInfo(defaultValue = "'[]'")
    val tabsJson: String = "[]",
    @ColumnInfo(defaultValue = "0")
    val turnsCount: Int = 0,
    @ColumnInfo(defaultValue = "'quick'")
    val lastMode: String = "quick",
    @ColumnInfo(defaultValue = "0")
    val totalSourcesCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "desk_messages",
    indices = [Index(value = ["owner_uid", "threadId", "createdAt"])],
)
data class DeskMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "owner_uid", defaultValue = "'local_guest'")
    val ownerUid: String = SessionManager.LOCAL_GUEST_UID,
    val threadId: Long,
    val role: String, // user | assistant | system
    val content: String = "",
    val stepsJson: String = "[]",
    val sourcesJson: String = "[]",
    val activeTabId: Long? = null,
    val isRunning: Boolean = false,
    val statusLine: String = "",
    val pauseReason: String? = null,
    val lastFrameBase64: String? = null,
    @ColumnInfo(defaultValue = "''")
    val lastFrameUrl: String = "",
    @ColumnInfo(defaultValue = "''")
    val lastFrameTitle: String = "",
    val handoffUrl: String? = null,
    @ColumnInfo(defaultValue = "'quick'")
    val taskMode: String = "quick",
    @ColumnInfo(defaultValue = "'[]'")
    val followUpsJson: String = "[]",
    @ColumnInfo(defaultValue = "0")
    val elapsedMs: Long = 0L,
    @ColumnInfo(defaultValue = "0")
    val sourcesCount: Int = 0,
    @ColumnInfo(defaultValue = "0")
    val livePagesCount: Int = 0,
    @ColumnInfo(defaultValue = "'[]'")
    val attachedImagesJson: String = "[]",
    val createdAt: Long = System.currentTimeMillis(),
)

@Dao
interface DeskThreadDao {
    @Query("SELECT * FROM desk_threads WHERE owner_uid = :ownerUid ORDER BY updatedAt DESC LIMIT 120")
    fun observeThreads(ownerUid: String): Flow<List<DeskThreadEntity>>

    @Query("SELECT * FROM desk_threads WHERE owner_uid = :ownerUid AND id = :threadId LIMIT 1")
    suspend fun getById(ownerUid: String, threadId: Long): DeskThreadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(thread: DeskThreadEntity): Long

    @Update
    suspend fun update(thread: DeskThreadEntity)

    @Query("DELETE FROM desk_threads WHERE owner_uid = :ownerUid AND id = :threadId")
    suspend fun deleteById(ownerUid: String, threadId: Long)

    @Query("DELETE FROM desk_threads WHERE owner_uid = :ownerUid")
    suspend fun clearAll(ownerUid: String)
}

@Dao
interface DeskMessageDao {
    @Query("SELECT * FROM desk_messages WHERE owner_uid = :ownerUid AND threadId = :threadId ORDER BY createdAt ASC, id ASC")
    fun observeMessages(ownerUid: String, threadId: Long): Flow<List<DeskMessageEntity>>

    @Query("SELECT * FROM desk_messages WHERE owner_uid = :ownerUid AND threadId = :threadId ORDER BY createdAt ASC, id ASC")
    suspend fun getMessages(ownerUid: String, threadId: Long): List<DeskMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: DeskMessageEntity): Long

    @Update
    suspend fun update(message: DeskMessageEntity)

    @Query("DELETE FROM desk_messages WHERE owner_uid = :ownerUid AND threadId = :threadId AND id >= :fromMessageId")
    suspend fun deleteFromMessageId(ownerUid: String, threadId: Long, fromMessageId: Long)

    @Query("DELETE FROM desk_messages WHERE owner_uid = :ownerUid AND threadId = :threadId")
    suspend fun deleteByThread(ownerUid: String, threadId: Long)

    @Query("DELETE FROM desk_messages WHERE owner_uid = :ownerUid")
    suspend fun clearAll(ownerUid: String)
}
