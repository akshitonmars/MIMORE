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
    tableName = "library_items",
    indices = [Index(value = ["owner_uid", "createdAtMs"])],
)
data class LibraryItemEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "owner_uid", defaultValue = "'local_guest'")
    val ownerUid: String = SessionManager.LOCAL_GUEST_UID,
    val title: String,
    val content: String,
    val category: String = "fact",
    val sourceApp: String = "",
    val promptGoal: String = "",
    val pinned: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
)

@Dao
interface LibraryDao {
    @Query("SELECT * FROM library_items WHERE owner_uid = :ownerUid ORDER BY pinned DESC, createdAtMs DESC")
    fun observeAll(ownerUid: String): Flow<List<LibraryItemEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: LibraryItemEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<LibraryItemEntity>)

    @Update
    suspend fun update(item: LibraryItemEntity)

    @Query("DELETE FROM library_items WHERE owner_uid = :ownerUid AND id = :id")
    suspend fun deleteById(ownerUid: String, id: Long)

    @Query("DELETE FROM library_items WHERE owner_uid = :ownerUid")
    suspend fun clearAll(ownerUid: String)
}
