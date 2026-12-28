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
