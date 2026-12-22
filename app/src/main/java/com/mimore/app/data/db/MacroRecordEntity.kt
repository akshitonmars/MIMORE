package com.mimore.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

@Entity(
    tableName = "macro_records",
    indices = [
        Index(value = ["intentSignature", "appPackage"], unique = true),
    ],
)
data class MacroRecordEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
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
        "SELECT * FROM macro_records WHERE intentSignature = :intentSignature AND appPackage = :appPackage LIMIT 1",
    )
    suspend fun find(intentSignature: String, appPackage: String): MacroRecordEntity?

    @Query("SELECT * FROM macro_records ORDER BY lastUsedAtMs DESC LIMIT 50")
    suspend fun listAll(): List<MacroRecordEntity>

    @Query("SELECT COUNT(*) FROM macro_records")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: MacroRecordEntity): Long

    @Query("UPDATE macro_records SET successCount = successCount + 1, lastUsedAtMs = :nowMs WHERE id = :id")
    suspend fun recordHit(id: Long, nowMs: Long = System.currentTimeMillis())

    @Query("DELETE FROM macro_records WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM macro_records")
    suspend fun clearAll()
}
