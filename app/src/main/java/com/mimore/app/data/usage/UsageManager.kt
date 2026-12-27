package com.mimore.app.data.usage

import com.mimore.app.data.auth.NeonAuthClient
import com.mimore.app.data.auth.ServerReservationResult
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.prefs.SecurePreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

sealed interface UsageUiState {
    data object Loading : UsageUiState
    data class Ready(val snapshot: UsageSnapshot) : UsageUiState
    data class Error(val message: String, val cached: UsageSnapshot? = null) : UsageUiState
}

/**
 * Strictly server-authoritative, read-only display cache for account usage & quotas.
 *
 * - Never increments, initializes, or resets usage counts on the client.
 * - Keys any local display snapshot strictly by Firebase `uid` (`usage_<uid>`).
 * - Guards every async fetch with `requestUid == sessionManager.currentUid` so
 *   stale responses from Account A can never overwrite Account B's UI.
 */
@Singleton
class UsageManager @Inject constructor(
    private val authClient: NeonAuthClient,
    private val securePreferences: SecurePreferences,
    private val sessionManager: SessionManager,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val _usageState = MutableStateFlow<UsageUiState>(UsageUiState.Loading)
    val usageState: StateFlow<UsageUiState> = _usageState.asStateFlow()

    private val _serverSnapshot = MutableStateFlow<UsageSnapshot?>(null)
    val serverSnapshot: StateFlow<UsageSnapshot?> = _serverSnapshot.asStateFlow()

    private val _usageLoading = MutableStateFlow(false)
    val usageLoading: StateFlow<Boolean> = _usageLoading.asStateFlow()

    @Volatile
    private var loadedForUid: String? = null

    @Volatile
    private var activeClientRequestId: String? = null

    @Volatile
    private var activeRequestUid: String? = null

    init {
        sessionManager.registerClearStateHook {
            resetInMemory()
        }
    }

    fun currentMemoryLimitBytes(): Long {
        val activeTier = _serverSnapshot.value?.plan
            ?: sessionManager.currentUser?.tier
            ?: "free"
        return UsagePolicy.limitsForPlan(activeTier).memoryLimitBytes
    }

    /**
     * Loads the cached snapshot ONLY for the given `uid` (if present), otherwise emits Loading
     * so we never flash the previous account's usage counts while refreshing.
     */
    fun onActiveAccountChanged(uid: String) {
        val cleanUid = uid.trim()
        if (cleanUid.isEmpty()) {
            resetInMemory()
            return
        }
        if (loadedForUid != cleanUid) {
            // Immediately drop the previous account's in-memory state.
            _serverSnapshot.value = null
            activeClientRequestId = null
            activeRequestUid = null
            loadedForUid = cleanUid

            val cached = readCachedSnapshot(cleanUid)
            if (cached != null) {
                _serverSnapshot.value = cached
                _usageState.value = UsageUiState.Ready(cached)
            } else {
                _usageState.value = UsageUiState.Loading
            }
        }
    }

    fun resetInMemory() {
        loadedForUid = null
        activeClientRequestId = null
        activeRequestUid = null
        _serverSnapshot.value = null
        _usageLoading.value = false
        _usageState.value = UsageUiState.Loading
    }

    suspend fun refreshFromServer() {
        val requestUid = sessionManager.currentUid ?: run {
            resetInMemory()
            return
        }
        onActiveAccountChanged(requestUid)
        _usageLoading.value = true
        try {
            val res = authClient.fetchServerUsageSnapshot(requestUid = requestUid)
            if (!sessionManager.isCurrentRequestUid(requestUid)) return
            res.fold(
                onSuccess = { snap ->
                    commitServerSnapshot(requestUid, snap)
                },
                onFailure = { err ->
                    val existing = _serverSnapshot.value?.takeIf { loadedForUid == requestUid }
                    _usageState.value = UsageUiState.Error(
                        message = err.message ?: "Unable to refresh usage from server.",
                        cached = existing,
                    )
                },
            )
        } finally {
            if (sessionManager.isCurrentRequestUid(requestUid)) {
                _usageLoading.value = false
            }
        }
    }

    /**
     * Applies server-returned usage embedded in `/api/v1/agent-step`, `/v1/usage/reserve`,
     * or `/v1/usage/complete` responses, strictly guarded by `requestUid`.
     */
    fun applyServerUsage(requestUid: String, snapshot: UsageSnapshot) {
        if (!sessionManager.isCurrentRequestUid(requestUid)) return
        val existing = _serverSnapshot.value?.takeIf { loadedForUid == requestUid }
        val merged = if (snapshot.dailyHistory.isEmpty() && existing != null && existing.dailyHistory.isNotEmpty()) {
            snapshot.copy(
                monthlyTasks = maxOf(snapshot.monthlyTasks, existing.monthlyTasks),
                completedTasks = maxOf(snapshot.completedTasks, existing.completedTasks),
                failedTasks = maxOf(snapshot.failedTasks, existing.failedTasks),
                dailyHistory = existing.dailyHistory,
            )
        } else {
            snapshot
        }
        commitServerSnapshot(requestUid, merged)
    }

    /**
     * Reserves a task slot atomically on the server.
     * Never invents local usage counts or bypasses server quota enforcement.
     */
    suspend fun reserveTaskSlot(
        goal: String,
        maxSteps: Int,
        explicitRequestId: String? = null,
    ): ReservationOutcome {
        val requestUid = sessionManager.currentUid
            ?: return ReservationOutcome.Blocked(
                reason = LimitReason.DAILY_LIMIT,
                message = "Please sign in to run tasks.",
                nextEligibleAtMs = null,
                resetAtMs = UsagePolicy.nextLocalMidnightMs(System.currentTimeMillis()),
                snapshot = UsageSnapshot(),
            )
        onActiveAccountChanged(requestUid)
        val requestId = explicitRequestId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val nowMs = System.currentTimeMillis()
        val fallbackReset = UsagePolicy.nextLocalMidnightMs(nowMs)

        return when (val serverRes = authClient.reserveTaskSlotOnServer(requestId, goal, maxSteps)) {
            is ServerReservationResult.Blocked -> {
                if (!sessionManager.isCurrentRequestUid(requestUid)) {
                    return ReservationOutcome.Blocked(
                        reason = serverRes.reason,
                        message = "Session changed. Please try again.",
                        nextEligibleAtMs = null,
                        resetAtMs = fallbackReset,
                        snapshot = UsageSnapshot(),
                    )
                }
                val updated = serverRes.usage?.copy(
                    limitReason = serverRes.reason,
                    nextEligibleAtMs = serverRes.nextEligibleAtMs,
                    dailyResetAtMs = serverRes.resetAtMs,
                ) ?: (_serverSnapshot.value ?: UsageSnapshot(syncedWithServer = true)).copy(
                    limitReason = serverRes.reason,
                    nextEligibleAtMs = serverRes.nextEligibleAtMs,
                    dailyResetAtMs = serverRes.resetAtMs,
                )
                applyServerUsage(requestUid, updated)
                ReservationOutcome.Blocked(
                    reason = serverRes.reason,
                    message = serverRes.message,
                    nextEligibleAtMs = serverRes.nextEligibleAtMs,
                    resetAtMs = serverRes.resetAtMs,
                    snapshot = updated,
                )
            }
            is ServerReservationResult.Allowed -> {
                if (!sessionManager.isCurrentRequestUid(requestUid)) {
                    return ReservationOutcome.Blocked(
                        reason = LimitReason.DAILY_LIMIT,
                        message = "Session changed. Please try again.",
                        nextEligibleAtMs = null,
                        resetAtMs = fallbackReset,
                        snapshot = UsageSnapshot(),
                    )
                }
                activeClientRequestId = requestId
                activeRequestUid = requestUid
                serverRes.usage?.let { applyServerUsage(requestUid, it) }
                val snap = _serverSnapshot.value ?: UsageSnapshot(
                    plan = sessionManager.currentUser?.tier ?: "free",
                    maxStepsPerTask = serverRes.maxSteps,
                    syncedWithServer = true,
                )
                ReservationOutcome.Allowed(
                    clientRequestId = requestId,
                    duplicate = serverRes.duplicate,
                    maxSteps = serverRes.maxSteps,
                    serverBacked = true,
                    snapshot = snap,
                )
            }
            is ServerReservationResult.Unavailable -> {
                val cached = _serverSnapshot.value?.takeIf { loadedForUid == requestUid } ?: UsageSnapshot()
                ReservationOutcome.Blocked(
                    reason = LimitReason.DAILY_LIMIT,
                    message = "Unable to verify quota with server (${serverRes.reason}). Check your connection and try again.",
                    nextEligibleAtMs = null,
                    resetAtMs = cached.dailyResetAtMs.takeIf { it > 0L } ?: fallbackReset,
                    snapshot = cached,
                )
            }
        }
    }

    suspend fun recordActiveTaskOutcome(status: String, stepsUsed: Int) {
        if (status == "running") return
        val claimedPair = synchronized(this) {
            val id = activeClientRequestId
            val uid = activeRequestUid
            if (id == null || uid == null) null
            else {
                activeClientRequestId = null
                activeRequestUid = null
                id to uid
            }
        } ?: return
        val (requestId, requestUid) = claimedPair
        if (!sessionManager.isCurrentRequestUid(requestUid)) return
        val updated = authClient.reportTaskCompletionToServer(requestId, status, stepsUsed)
        if (sessionManager.isCurrentRequestUid(requestUid)) {
            if (updated != null) {
                applyServerUsage(requestUid, updated)
            }
            refreshFromServer()
        }
    }

    private fun commitServerSnapshot(uid: String, snapshot: UsageSnapshot) {
        if (!sessionManager.isCurrentRequestUid(uid)) return
        loadedForUid = uid
        _serverSnapshot.value = snapshot
        _usageState.value = UsageUiState.Ready(snapshot)
        persistCachedSnapshot(uid, snapshot)
        sessionManager.updateSessionProfile(requestUid = uid, tier = snapshot.plan)
    }

    private fun persistCachedSnapshot(uid: String, snapshot: UsageSnapshot) {
        val dto = CachedUsageSnapshotDto(
            uid = uid,
            plan = snapshot.plan,
            dailyUsed = snapshot.dailyUsed,
            dailyLimit = snapshot.dailyLimit,
            hourlyUsed = snapshot.hourlyUsed,
            hourlyLimit = snapshot.hourlyLimit,
            maxStepsPerTask = snapshot.maxStepsPerTask,
            dailyResetAtMs = snapshot.dailyResetAtMs,
            nextEligibleAtMs = snapshot.nextEligibleAtMs,
            limitReason = snapshot.limitReason?.name,
            monthlyTasks = snapshot.monthlyTasks,
            completedTasks = snapshot.completedTasks,
            failedTasks = snapshot.failedTasks,
            dailyHistory = snapshot.dailyHistory.map {
                CachedDailyBucketDto(it.localDate, it.tasks, it.completed, it.failed, it.steps)
            },
        )
        runCatching {
            securePreferences.saveCachedUsageJson(uid, json.encodeToString(dto))
            securePreferences.saveCachedUsageTier(uid, snapshot.plan)
        }
    }

    private fun readCachedSnapshot(uid: String): UsageSnapshot? {
        val raw = securePreferences.getCachedUsageJson(uid) ?: return null
        return runCatching {
            val dto = json.decodeFromString<CachedUsageSnapshotDto>(raw)
            if (dto.uid != uid) return null
            UsageSnapshot(
                plan = dto.plan,
                dailyUsed = dto.dailyUsed,
                dailyLimit = dto.dailyLimit,
                hourlyUsed = dto.hourlyUsed,
                hourlyLimit = dto.hourlyLimit,
                maxStepsPerTask = dto.maxStepsPerTask,
                dailyResetAtMs = dto.dailyResetAtMs,
                nextEligibleAtMs = dto.nextEligibleAtMs,
                limitReason = dto.limitReason?.let { name ->
                    runCatching { LimitReason.valueOf(name) }.getOrNull()
                },
                monthlyTasks = dto.monthlyTasks,
                completedTasks = dto.completedTasks,
                failedTasks = dto.failedTasks,
                syncedWithServer = true,
                dailyHistory = dto.dailyHistory.map {
                    UsageDailyBucket(it.localDate, it.tasks, it.completed, it.failed, it.steps)
                },
            )
        }.getOrNull()
    }

    @Serializable
    private data class CachedUsageSnapshotDto(
        val uid: String,
        val plan: String = "free",
        val dailyUsed: Int = 0,
        val dailyLimit: Int = 10,
        val hourlyUsed: Int = 0,
        val hourlyLimit: Int = 3,
        val maxStepsPerTask: Int = 15,
        val dailyResetAtMs: Long = 0L,
        val nextEligibleAtMs: Long? = null,
        val limitReason: String? = null,
        val monthlyTasks: Int = 0,
        val completedTasks: Int = 0,
        val failedTasks: Int = 0,
        val dailyHistory: List<CachedDailyBucketDto> = emptyList(),
    )

    @Serializable
    private data class CachedDailyBucketDto(
        val localDate: String,
        val tasks: Int = 0,
        val completed: Int = 0,
        val failed: Int = 0,
        val steps: Int = 0,
    )
}
