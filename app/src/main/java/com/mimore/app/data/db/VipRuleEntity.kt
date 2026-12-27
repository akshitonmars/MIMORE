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
    tableName = "vip_rules",
    indices = [Index(value = ["owner_uid", "createdAtMs"])],
)
data class VipRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "owner_uid", defaultValue = "'local_guest'")
    val ownerUid: String = SessionManager.LOCAL_GUEST_UID,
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
    @Query("SELECT * FROM vip_rules WHERE owner_uid = :ownerUid ORDER BY createdAtMs DESC")
    fun observeAll(ownerUid: String): Flow<List<VipRuleEntity>>

    @Query("SELECT * FROM vip_rules WHERE owner_uid = :ownerUid AND enabled = 1")
    suspend fun getAllEnabled(ownerUid: String): List<VipRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(rule: VipRuleEntity): Long

    @Update
    suspend fun update(rule: VipRuleEntity)

    @Query("DELETE FROM vip_rules WHERE owner_uid = :ownerUid AND id = :id")
    suspend fun deleteById(ownerUid: String, id: Long)

    @Query("SELECT COUNT(*) FROM vip_rules WHERE owner_uid = :ownerUid")
    suspend fun count(ownerUid: String): Int
}
