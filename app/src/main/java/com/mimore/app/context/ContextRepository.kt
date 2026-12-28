package com.mimore.app.context

import android.content.Context
import android.content.SharedPreferences
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.db.ContextSandboxDao
import com.mimore.app.data.db.ContextSandboxMessageEntity
import com.mimore.app.data.db.ContextStyleProfileDao
import com.mimore.app.data.db.ContextStyleProfileEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owner-UID isolated repository for Mimore Context Texting DNA profiles, sandbox history,
 * per-user enable toggle, and server-authoritative quota status.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ContextRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionManager: SessionManager,
    private val profileDao: ContextStyleProfileDao,
    private val sandboxDao: ContextSandboxDao,
    private val apiClient: ContextApiClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    // Separate prefs file keyed strictly by owner_uid; never bleeds across accounts.
    private val contextPrefs: SharedPreferences by lazy {
        context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
    }

    private val _status = MutableStateFlow(ContextStatusSnapshot())
    val status: StateFlow<ContextStatusSnapshot> = _status.asStateFlow()

    private val _contextEnabled = MutableStateFlow(true)
    val contextEnabled: StateFlow<Boolean> = _contextEnabled.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _sandboxLoading = MutableStateFlow(false)
    val sandboxLoading: StateFlow<Boolean> = _sandboxLoading.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    val profilesFlow: Flow<List<ContextProfileRecord>> = sessionManager.activeUidFlow
        .flatMapLatest { uid ->
            if (uid.isBlank()) {
                flowOf(emptyList())
            } else {
                profileDao.observeProfiles(uid).map { rows ->
                    rows.mapNotNull { row -> decodeProfileEntity(row) }
                }
            }
        }

    val sandboxMessagesFlow: Flow<List<ContextSandboxMessageEntity>> = sessionManager.activeUidFlow
        .flatMapLatest { uid ->
            if (uid.isBlank()) flowOf(emptyList()) else sandboxDao.observeMessages(uid)
        }

    init {
        sessionManager.registerClearStateHook {
            _status.value = ContextStatusSnapshot()
            _contextEnabled.value = true
            _loading.value = false
            _sandboxLoading.value = false
            _lastError.value = null
        }
    }

    fun onActiveAccountChanged(uid: String) {
        val clean = uid.trim()
        if (clean.isEmpty()) {
            _status.value = ContextStatusSnapshot()
            _contextEnabled.value = true
            return
        }
        _contextEnabled.value = contextPrefs.getBoolean(KEY_ENABLED_PREFIX + clean, true)
    }

    fun setContextEnabled(enabled: Boolean) {
        val uid = sessionManager.currentUid?.trim().orEmpty()
        if (uid.isNotEmpty()) {
            contextPrefs.edit().putBoolean(KEY_ENABLED_PREFIX + uid, enabled).apply()
        }
        _contextEnabled.value = enabled
    }

    fun clearError() {
        _lastError.value = null
    }

    fun applyQuotaUpdate(
        sessionsUsed: Int?,
        sessionsLimit: Int?,
        maxTurnsPerSession: Int? = null,
        resetsAt: String? = null,
        tier: String? = null,
    ) {
        _status.update { current ->
            current.copy(
                sessionsUsed = sessionsUsed ?: current.sessionsUsed,
                sessionsLimit = sessionsLimit ?: current.sessionsLimit,
                maxTurnsPerSession = maxTurnsPerSession ?: current.maxTurnsPerSession,
                resetsAt = resetsAt?.takeIf { it.isNotBlank() } ?: current.resetsAt,
                tier = tier?.takeIf { it.isNotBlank() } ?: current.tier,
            )
        }
    }

    suspend fun refreshStatus(): Result<ContextStatusSnapshot> {
        val requestUid = sessionManager.currentUid ?: return Result.failure(IllegalStateException("Not signed in."))
        _loading.value = true
        return try {
            val res = apiClient.fetchStatus()
            if (!sessionManager.isCurrentRequestUid(requestUid)) return res
            res.onSuccess { snapshot ->
                persistProfiles(requestUid, snapshot.profiles)
                _status.value = snapshot
                _lastError.value = null
            }.onFailure { err ->
                // Fall back to cached local profiles for this exact owner_uid.
                val cached = profileDao.getProfiles(requestUid).mapNotNull(::decodeProfileEntity)
                if (cached.isNotEmpty()) {
                    _status.update { it.copy(hasProfile = true, profiles = cached) }
                }
                _lastError.value = err.message
            }
            res
        } finally {
            if (sessionManager.isCurrentRequestUid(requestUid)) {
                _loading.value = false
            }
        }
    }

    suspend fun calibrateOrRefine(
        sampleReplies: List<String> = emptyList(),
        pastedSamples: List<String> = emptyList(),
        refinement: String? = null,
        profileName: String? = null,
        profileId: String? = null,
        relationshipTone: String = "friend",
        existingProfile: TextingStyleProfile? = null,
    ): Result<ContextStatusSnapshot> {
        val requestUid = sessionManager.currentUid ?: return Result.failure(IllegalStateException("Sign in required."))
        _loading.value = true
        _lastError.value = null
        return try {
            val res = apiClient.calibrate(
                sampleReplies = sampleReplies,
                pastedSamples = pastedSamples,
                refinement = refinement,
                profileName = profileName,
                profileId = profileId,
                relationshipTone = relationshipTone,
                existingProfile = existingProfile,
            )
            if (!sessionManager.isCurrentRequestUid(requestUid)) return res
            res.onSuccess { snapshot ->
                persistProfiles(requestUid, snapshot.profiles)
                _status.value = snapshot
            }.onFailure { err ->
                _lastError.value = err.message ?: "Calibration failed."
            }
            res
        } finally {
            if (sessionManager.isCurrentRequestUid(requestUid)) {
                _loading.value = false
            }
        }
    }

    suspend fun deleteRelationshipProfile(profileId: String): Result<ContextStatusSnapshot> {
        val requestUid = sessionManager.currentUid ?: return Result.failure(IllegalStateException("Sign in required."))
        _loading.value = true
        return try {
            val res = apiClient.deleteProfile(profileId)
            if (!sessionManager.isCurrentRequestUid(requestUid)) return res
            res.onSuccess { snapshot ->
                profileDao.deleteProfile(requestUid, profileId)
                persistProfiles(requestUid, snapshot.profiles)
                _status.value = snapshot
            }.onFailure { err ->
                _lastError.value = err.message
            }
            res
        } finally {
            if (sessionManager.isCurrentRequestUid(requestUid)) {
                _loading.value = false
            }
        }
    }

    suspend fun sendSandboxIncoming(
        incomingText: String,
        goal: String = "Reply naturally in my voice",
        tone: ContextTone = ContextTone.FRIEND,
        profileId: String? = null,
    ): Result<ContextTurnDecision> {
        val requestUid = sessionManager.currentUid ?: return Result.failure(IllegalStateException("Sign in required."))
        val trimmed = incomingText.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("Empty message."))

        val profiles = profileDao.getProfiles(requestUid).mapNotNull(::decodeProfileEntity)
        val activeProfile = profiles.firstOrNull { it.profileId == profileId }
            ?: profiles.firstOrNull { it.isDefault }
            ?: profiles.firstOrNull()
        val styleProfile = activeProfile?.profile ?: TextingStyleProfile()

        sandboxDao.insert(
            ContextSandboxMessageEntity(
                ownerUid = requestUid,
                speaker = "THEM",
                text = trimmed,
            ),
        )

        val history = listOf(ContextTranscriptMessage(speaker = "THEM", text = trimmed))
        _sandboxLoading.value = true
        return try {
            val res = apiClient.sandboxTurn(
                styleProfile = styleProfile,
                relationshipTone = activeProfile?.relationshipTone ?: tone.wireValue,
                goal = goal,
                transcript = history,
                contactName = "Alex",
                relationshipProfile = activeProfile,
            )
            if (!sessionManager.isCurrentRequestUid(requestUid)) return res
            res.onSuccess { decision ->
                when (decision.decision) {
                    "reply" -> {
                        decision.messages.forEach { reply ->
                            sandboxDao.insert(
                                ContextSandboxMessageEntity(
                                    ownerUid = requestUid,
                                    speaker = "ME",
                                    text = reply,
                                ),
                            )
                        }
                    }
                    "pause_for_user" -> {
                        sandboxDao.insert(
                            ContextSandboxMessageEntity(
                                ownerUid = requestUid,
                                speaker = "SYSTEM",
                                text = ContextMicroCopy.safetyPause(decision.safetyFlag, decision.reason),
                                safetyFlag = decision.safetyFlag,
                                reason = decision.reason,
                            ),
                        )
                    }
                    "done" -> {
                        sandboxDao.insert(
                            ContextSandboxMessageEntity(
                                ownerUid = requestUid,
                                speaker = "SYSTEM",
                                text = ContextMicroCopy.FINISHED,
                            ),
                        )
                    }
                    else -> {
                        sandboxDao.insert(
                            ContextSandboxMessageEntity(
                                ownerUid = requestUid,
                                speaker = "SYSTEM",
                                text = decision.reason.ifBlank { ContextMicroCopy.OBSERVING },
                            ),
                        )
                    }
                }
            }.onFailure { err ->
                sandboxDao.insert(
                    ContextSandboxMessageEntity(
                        ownerUid = requestUid,
                        speaker = "SYSTEM",
                        text = err.message ?: "Sandbox unavailable.",
                    ),
                )
            }
            res
        } finally {
            if (sessionManager.isCurrentRequestUid(requestUid)) {
                _sandboxLoading.value = false
            }
        }
    }

    suspend fun clearSandbox() {
        val uid = sessionManager.currentUid ?: return
        sandboxDao.clearAll(uid)
    }

    suspend fun getActiveStyleProfile(profileId: String? = null): Pair<TextingStyleProfile, ContextProfileRecord?> {
        val uid = sessionManager.currentUid ?: return TextingStyleProfile() to null
        val rows = profileDao.getProfiles(uid).mapNotNull(::decodeProfileEntity)
        val defaultRecord = rows.firstOrNull { it.isDefault } ?: rows.firstOrNull()
        val selectedRecord = profileId?.let { id -> rows.firstOrNull { it.profileId == id } }
        return (selectedRecord?.profile ?: defaultRecord?.profile ?: TextingStyleProfile()) to selectedRecord
    }

    suspend fun clearAllForDeletedAccount(uid: String) {
        profileDao.clearAll(uid)
        sandboxDao.clearAll(uid)
        contextPrefs.edit().remove(KEY_ENABLED_PREFIX + uid).apply()
    }

    private suspend fun persistProfiles(ownerUid: String, profiles: List<ContextProfileRecord>) {
        if (profiles.isEmpty()) return
        val now = System.currentTimeMillis()
        val entities = profiles.map { rec ->
            ContextStyleProfileEntity(
                ownerUid = ownerUid,
                profileId = rec.profileId,
                name = rec.name,
                relationshipTone = rec.relationshipTone,
                isDefault = rec.isDefault,
                profileJson = json.encodeToString(TextingStyleProfile.serializer(), rec.profile),
                samplesJson = "[]",
                updatedAtMs = now,
            )
        }
        profileDao.upsertAll(entities)
    }

    private fun decodeProfileEntity(entity: ContextStyleProfileEntity): ContextProfileRecord? =
        runCatching {
            ContextProfileRecord(
                profileId = entity.profileId,
                name = entity.name,
                relationshipTone = entity.relationshipTone,
                isDefault = entity.isDefault,
                profile = json.decodeFromString(TextingStyleProfile.serializer(), entity.profileJson),
                updatedAt = "",
            )
        }.getOrNull()

    companion object {
        private const val PREFS_FILE = "mimore_context_prefs"
        private const val KEY_ENABLED_PREFIX = "enabled_uid_"
    }
}
