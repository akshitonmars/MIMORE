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
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "context_style_profiles",
    primaryKeys = ["owner_uid", "profileId"],
    indices = [Index(value = ["owner_uid", "isDefault", "updatedAtMs"])],
)
data class ContextStyleProfileEntity(
    @ColumnInfo(name = "owner_uid", defaultValue = "'local_guest'")
    val ownerUid: String = SessionManager.LOCAL_GUEST_UID,
    val profileId: String,
    val name: String,
    val relationshipTone: String = "friend",
    val isDefault: Boolean = false,
    val profileJson: String,
    val samplesJson: String = "[]",
    val updatedAtMs: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "context_sandbox_messages",
    indices = [Index(value = ["owner_uid", "createdAtMs"])],
)
data class ContextSandboxMessageEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "owner_uid", defaultValue = "'local_guest'")
    val ownerUid: String = SessionManager.LOCAL_GUEST_UID,
    val speaker: String, // "THEM" | "ME" | "SYSTEM"
    val text: String,
    val safetyFlag: String? = null,
    val reason: String? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
)

@Dao
interface ContextStyleProfileDao {
    @Query(
        "SELECT * FROM context_style_profiles WHERE owner_uid = :ownerUid ORDER BY isDefault DESC, updatedAtMs DESC",
    )
    fun observeProfiles(ownerUid: String): Flow<List<ContextStyleProfileEntity>>

    @Query(
        "SELECT * FROM context_style_profiles WHERE owner_uid = :ownerUid ORDER BY isDefault DESC, updatedAtMs DESC",
    )
    suspend fun getProfiles(ownerUid: String): List<ContextStyleProfileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ContextStyleProfileEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<ContextStyleProfileEntity>)

    @Query("DELETE FROM context_style_profiles WHERE owner_uid = :ownerUid AND profileId = :profileId")
    suspend fun deleteProfile(ownerUid: String, profileId: String)

    @Query("DELETE FROM context_style_profiles WHERE owner_uid = :ownerUid")
    suspend fun clearAll(ownerUid: String)
}

@Dao
interface ContextSandboxDao {
    @Query(
        "SELECT * FROM context_sandbox_messages WHERE owner_uid = :ownerUid ORDER BY createdAtMs ASC, id ASC LIMIT 80",
    )
    fun observeMessages(ownerUid: String): Flow<List<ContextSandboxMessageEntity>>

    @Insert
    suspend fun insert(entity: ContextSandboxMessageEntity): Long

    @Query("DELETE FROM context_sandbox_messages WHERE owner_uid = :ownerUid")
    suspend fun clearAll(ownerUid: String)
}
