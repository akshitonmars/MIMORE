package com.mimore.app.data.usage

import com.mimore.app.data.auth.ServerReservationResult
import com.mimore.app.data.auth.NeonAuthClient
import com.mimore.app.data.db.LocalUsageEventDao
import com.mimore.app.data.db.LocalUsageEventEntity
import com.mimore.app.data.prefs.SecurePreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates plan-aware usage enforcement:
 * - Prefers atomic backend reservation via Neon when signed in.
 * - Falls back cleanly to Room local_usage_events so offline/local usage stays accurate.
 * - Guarantees idempotency (duplicate taps never double-charge) and never bills retries.
 */
@Singleton
class UsageManager @Inject constructor(
    private val usageDao: LocalUsageEventDao,
    private val authClient: NeonAuthClient,
    private val securePreferences: SecurePreferences,
) {
    private val _serverSnapshot = MutableStateFlow<UsageSnapshot?>(null)
    val serverSnapshot: StateFlow<UsageSnapshot?> = _serverSnapshot.asStateFlow()

    val recentEvents: Flow<List<LocalUsageEventEntity>> = usageDao.observeRecent(200)

    val localSnapshot: Flow<UsageSnapshot> = recentEvents.map { events ->
        UsagePolicy.evaluate(
            events = events,
            nowMs = System.currentTimeMillis(),
            zoneId = ZoneId.systemDefault(),
            limits = UsagePolicy.limitsForPlan(_serverSnapshot.value?.plan),
        )
    }

    @Volatile
    private var activeClientRequestId: String? = null

    fun currentMemoryLimitBytes(): Long {
        return UsagePolicy.limitsForPlan(_serverSnapshot.value?.plan).memoryLimitBytes
    }

    suspend fun ensureUsageOwner(userId: String) {
        val cleanOwner = userId.trim()
        val storedOwner = securePreferences.getUsageOwnerUserId()
        if (storedOwner != cleanOwner) {
            usageDao.clearAll()
            _serverSnapshot.value = null
            activeClientRequestId = null
            securePreferences.setUsageOwnerUserId(cleanOwner)
        }
    }

    suspend fun resetForAccountChange(newUserId: String = "") {
        usageDao.clearAll()
        _serverSnapshot.value = null
        activeClientRequestId = null
        securePreferences.setUsageOwnerUserId(newUserId.trim())
    }

    suspend fun refreshFromServer() {
        val currentUserId = securePreferences.currentConfig().authUserId
        if (!authClient.isSignedIn) {
            _serverSnapshot.value = null
            return
        }
        ensureUsageOwner(currentUserId)
        val res = authClient.fetchServerUsageSnapshot()
        if (res.isSuccess && securePreferences.currentConfig().authUserId == currentUserId) {
            _serverSnapshot.value = res.getOrNull()
        }
    }

    /**
     * Fast local-only quota check (<5ms) so Execute starts immediately without waiting
     * for a cold-starting HTTPS round-trip.
     */
    suspend fun reserveTaskSlotLocal(
        goal: String,
        maxSteps: Int,
        explicitRequestId: String? = null,
    ): ReservationOutcome {
        // Guarantee local_usage_events strictly belongs to the currently signed-in account.
        ensureUsageOwner(securePreferences.currentConfig().authUserId)
        val requestId = explicitRequestId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val nowMs = System.currentTimeMillis()
        val zoneId = ZoneId.systemDefault()
        val sinceMs = nowMs - 32L * 24L * 60L * 60L * 1000L
        val localEvents = usageDao.listSince(sinceMs)
        val activeLimits = UsagePolicy.limitsForPlan(_serverSnapshot.value?.plan)

        return when (val localOutcome = UsagePolicy.checkLocalReservation(localEvents, requestId, nowMs, zoneId, activeLimits)) {
            is ReservationOutcome.Blocked -> localOutcome
            is ReservationOutcome.Allowed -> {
                val effectiveMaxSteps = maxSteps.coerceIn(1, activeLimits.maxStepsPerTask)
                if (!localOutcome.duplicate) {
                    recordLocalStart(requestId, goal, nowMs, zoneId, effectiveMaxSteps)
                }
                activeClientRequestId = requestId
                val updated = UsagePolicy.evaluate(
                    usageDao.listSince(sinceMs), nowMs, zoneId,
                    limits = activeLimits, syncedWithServer = false,
                )
                localOutcome.copy(
                    maxSteps = if (localOutcome.duplicate) localOutcome.maxSteps else effectiveMaxSteps,
                    snapshot = updated,
                )
            }
        }
    }

    /**
     * Reconciles a locally-started reservation with the server off the UI critical path.
     * Returns Blocked only if the server explicitly enforces a hard quota limit.
     */
    suspend fun verifyReservationWithServer(
        requestId: String,
        goal: String,
        maxSteps: Int,
    ): ReservationOutcome.Blocked? {
        if (!authClient.isSignedIn) return null
        val nowMs = System.currentTimeMillis()
        val zoneId = ZoneId.systemDefault()
        val sinceMs = nowMs - 32L * 24L * 60L * 60L * 1000L
        return when (val serverRes = authClient.reserveTaskSlotOnServer(requestId, goal, maxSteps)) {
            is ServerReservationResult.Blocked -> {
                val localEvents = usageDao.listSince(sinceMs)
                val snap = UsagePolicy.evaluate(
                    localEvents, nowMs, zoneId,
                    limits = UsagePolicy.limitsForPlan(_serverSnapshot.value?.plan),
                    syncedWithServer = true,
                ).copy(
                    limitReason = serverRes.reason,
                    nextEligibleAtMs = serverRes.nextEligibleAtMs,
                    dailyResetAtMs = serverRes.resetAtMs,
                )
                _serverSnapshot.value = snap
                usageDao.updateOutcome(requestId, "cancelled", 0, System.currentTimeMillis())
                if (activeClientRequestId == requestId) {
                    activeClientRequestId = null
                }
                ReservationOutcome.Blocked(
                    reason = serverRes.reason,
                    message = serverRes.message,
                    nextEligibleAtMs = serverRes.nextEligibleAtMs,
                    resetAtMs = serverRes.resetAtMs,
                    snapshot = snap,
                )
            }
            is ServerReservationResult.Allowed -> {
                refreshFromServer()
                null
            }
            is ServerReservationResult.Unavailable -> null
        }
    }

    suspend fun reserveTaskSlot(
        goal: String,
        maxSteps: Int,
        explicitRequestId: String? = null,
    ): ReservationOutcome {
        ensureUsageOwner(securePreferences.currentConfig().authUserId)
        val requestId = explicitRequestId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val nowMs = System.currentTimeMillis()
        val zoneId = ZoneId.systemDefault()
        val sinceMs = nowMs - 32L * 24L * 60L * 60L * 1000L
        val localEvents = usageDao.listSince(sinceMs)

        // Check backend atomically first when authenticated with Firebase.
        if (authClient.isSignedIn) {
            when (val serverRes = authClient.reserveTaskSlotOnServer(requestId, goal, maxSteps)) {
                is ServerReservationResult.Blocked -> {
                    val snap = UsagePolicy.evaluate(
                        localEvents, nowMs, zoneId,
                        limits = UsagePolicy.limitsForPlan(_serverSnapshot.value?.plan),
                        syncedWithServer = true,
                    ).copy(
                        limitReason = serverRes.reason,
                        nextEligibleAtMs = serverRes.nextEligibleAtMs,
                        dailyResetAtMs = serverRes.resetAtMs,
                    )
                    _serverSnapshot.value = snap
                    return ReservationOutcome.Blocked(
                        reason = serverRes.reason,
                        message = serverRes.message,
                        nextEligibleAtMs = serverRes.nextEligibleAtMs,
                        resetAtMs = serverRes.resetAtMs,
                        snapshot = snap,
                    )
                }
                is ServerReservationResult.Allowed -> {
                    if (!serverRes.duplicate) {
                        recordLocalStart(requestId, goal, nowMs, zoneId, serverRes.maxSteps)
                    }
                    activeClientRequestId = requestId
                    val snap = _serverSnapshot.value
                        ?: UsagePolicy.evaluate(usageDao.listSince(sinceMs), nowMs, zoneId, syncedWithServer = true)
                    return ReservationOutcome.Allowed(
                        clientRequestId = requestId,
                        duplicate = serverRes.duplicate,
                        maxSteps = serverRes.maxSteps,
                        serverBacked = true,
                        snapshot = snap,
                    )
                }
                is ServerReservationResult.Unavailable -> {
                    // Fall through to local Room enforcement so limits remain honest offline.
                }
            }
        }

        val activeLimits = UsagePolicy.limitsForPlan(_serverSnapshot.value?.plan)
        return when (val localOutcome = UsagePolicy.checkLocalReservation(localEvents, requestId, nowMs, zoneId, activeLimits)) {
            is ReservationOutcome.Blocked -> localOutcome
            is ReservationOutcome.Allowed -> {
                val effectiveMaxSteps = maxSteps.coerceIn(1, activeLimits.maxStepsPerTask)
                if (!localOutcome.duplicate) {
                    recordLocalStart(requestId, goal, nowMs, zoneId, effectiveMaxSteps)
                }
                activeClientRequestId = requestId
                val updated = UsagePolicy.evaluate(
                    usageDao.listSince(sinceMs), nowMs, zoneId,
                    limits = activeLimits, syncedWithServer = false,
                )
                localOutcome.copy(maxSteps = if (localOutcome.duplicate) localOutcome.maxSteps else effectiveMaxSteps, snapshot = updated)
            }
        }
    }

    suspend fun recordActiveTaskOutcome(status: String, stepsUsed: Int) {
        val requestId = activeClientRequestId ?: return
        val finishedAt = if (status == "running") null else System.currentTimeMillis()
        usageDao.updateOutcome(requestId, status, stepsUsed.coerceAtLeast(0), finishedAt)
        // Only sync terminal outcomes over the network so step loops never stall on HTTP.
        if (status != "running") {
            if (authClient.isSignedIn) {
                authClient.reportTaskCompletionToServer(requestId, status, stepsUsed)
                refreshFromServer()
            }
            activeClientRequestId = null
        }
    }

    suspend fun clearLocalUsage() {
        usageDao.clearAll()
        activeClientRequestId = null
    }

    private suspend fun recordLocalStart(
        requestId: String,
        goal: String,
        nowMs: Long,
        zoneId: ZoneId,
        maxSteps: Int,
    ) {
        usageDao.insertIgnore(
            LocalUsageEventEntity(
                clientRequestId = requestId,
                goalPreview = goal.trim().take(120),
                localDate = UsagePolicy.localDateString(nowMs, zoneId),
                timezoneId = zoneId.id,
                status = "running",
                stepsUsed = 0,
                maxSteps = maxSteps.coerceIn(1, UsagePolicy.PRO_LIMITS.maxStepsPerTask),
                startedAtMs = nowMs,
            ),
        )
    }
}
