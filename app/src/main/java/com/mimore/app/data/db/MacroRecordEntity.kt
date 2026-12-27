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

@Entity(
    tableName = "macro_records",
    indices = [
        Index(value = ["owner_uid", "intentSignature", "appPackage"], unique = true),
    ],
)
data class MacroRecordEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "owner_uid", defaultValue = "'local_guest'")
    val ownerUid: String = SessionManager.LOCAL_GUEST_UID,
    val intentSignature: String,
    val appPackage: String,
    val stepsJson: String,
    val successCount: Int = 1,
    val lastUsedAtMs: Long = System.currentTimeMillis(),
    val createdAtMs: Long = System.currentTimeMillis(),
)

@Dao
interface MacroDao {
    @Query(
        "SELECT * FROM macro_records WHERE owner_uid = :ownerUid AND intentSignature = :intentSignature AND appPackage = :appPackage LIMIT 1",
    )
    suspend fun find(ownerUid: String, intentSignature: String, appPackage: String): MacroRecordEntity?

    @Query("SELECT * FROM macro_records WHERE owner_uid = :ownerUid ORDER BY lastUsedAtMs DESC LIMIT 50")
    suspend fun listAll(ownerUid: String): List<MacroRecordEntity>

    @Query("SELECT COUNT(*) FROM macro_records WHERE owner_uid = :ownerUid")
    suspend fun count(ownerUid: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: MacroRecordEntity): Long

    @Query("UPDATE macro_records SET successCount = successCount + 1, lastUsedAtMs = :nowMs WHERE owner_uid = :ownerUid AND id = :id")
    suspend fun recordHit(ownerUid: String, id: Long, nowMs: Long = System.currentTimeMillis())

    @Query("DELETE FROM macro_records WHERE owner_uid = :ownerUid AND id = :id")
    suspend fun deleteById(ownerUid: String, id: Long)

    @Query("DELETE FROM macro_records WHERE owner_uid = :ownerUid")
    suspend fun clearAll(ownerUid: String)
}
