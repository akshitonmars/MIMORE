package com.mimore.app.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "vip_rules")
data class VipRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val senderPattern: String,
    val packageFilter: String = "com.whatsapp",
    val triggerKeyword: String,
    val quickReplyTemplate: String = "Okay, finding it",
    val fileKeyword: String = "",
    val autoSendWhenUnlocked: Boolean = false,
    val enabled: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis(),
)

@Dao
interface VipRuleDao {
    @Query("SELECT * FROM vip_rules ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<VipRuleEntity>>

    @Query("SELECT * FROM vip_rules WHERE enabled = 1")
    suspend fun getAllEnabled(): List<VipRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(rule: VipRuleEntity): Long

    @Update
    suspend fun update(rule: VipRuleEntity)

    @Query("DELETE FROM vip_rules WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT COUNT(*) FROM vip_rules")
    suspend fun count(): Int
}
