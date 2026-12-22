package com.mimore.app.data.usage

import com.mimore.app.data.db.LocalUsageEventEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class UsagePlanLimits(
    val planName: String,
    val hourlyLimit: Int,
    val dailyLimit: Int,
    val maxStepsPerTask: Int,
    val memoryLimitBytes: Long = 64L * 1024L,
)

data class MemoryStorageStats(
    val usedBytes: Long = 0L,
    val limitBytes: Long = UsagePolicy.FREE_LIMITS.memoryLimitBytes,
    val itemCount: Int = 0,
    val isPro: Boolean = false,
) {
    val usedRatio: Float
        get() = (usedBytes.toDouble() / limitBytes.coerceAtLeast(1L).toDouble()).toFloat().coerceIn(0f, 1f)
    val usedPercent: Int
        get() = if (usedBytes <= 0L) 0 else ((usedBytes.toDouble() / limitBytes.coerceAtLeast(1L).toDouble()) * 100.0).toInt().coerceIn(1, 100)
    val isFull: Boolean get() = usedBytes >= limitBytes
}

data class UsageDailyBucket(
    val localDate: String,
    val tasks: Int,
    val completed: Int,
    val failed: Int,
    val steps: Int,
)

data class UsageSnapshot(
    val plan: String = "free",
    val dailyUsed: Int = 0,
    val dailyLimit: Int = UsagePolicy.FREE_LIMITS.dailyLimit,
    val hourlyUsed: Int = 0,
    val hourlyLimit: Int = UsagePolicy.FREE_LIMITS.hourlyLimit,
    val maxStepsPerTask: Int = UsagePolicy.FREE_LIMITS.maxStepsPerTask,
    val dailyResetAtMs: Long = 0L,
    val nextEligibleAtMs: Long? = null,
    val limitReason: LimitReason? = null,
    val monthlyTasks: Int = 0,
    val completedTasks: Int = 0,
    val failedTasks: Int = 0,
    val syncedWithServer: Boolean = false,
    val dailyHistory: List<UsageDailyBucket> = emptyList(),
) {
    val dailyRemaining: Int get() = (dailyLimit - dailyUsed).coerceAtLeast(0)
    val hourlyRemaining: Int get() = (hourlyLimit - hourlyUsed).coerceAtLeast(0)
    val canStartTask: Boolean get() = limitReason == null
}

enum class LimitReason { HOURLY_LIMIT, DAILY_LIMIT }

sealed interface ReservationOutcome {
    data class Allowed(
        val clientRequestId: String,
        val duplicate: Boolean,
        val maxSteps: Int,
        val serverBacked: Boolean,
        val snapshot: UsageSnapshot,
    ) : ReservationOutcome

    data class Blocked(
        val reason: LimitReason,
        val message: String,
        val nextEligibleAtMs: Long?,
        val resetAtMs: Long,
        val snapshot: UsageSnapshot,
    ) : ReservationOutcome
}

/**
 * Pure Kotlin usage policy matching backend/api/v1/_lib/usagePolicy.js:
 * - Rolling 60-minute window (not clock-hour reset)
 * - Local-timezone midnight daily reset
 * - Duplicate clientRequestId idempotency
 */
object UsagePolicy {
    const val ROLLING_HOUR_MS: Long = 60L * 60L * 1000L

    val FREE_LIMITS = UsagePlanLimits(
        planName = "free",
        hourlyLimit = 3,
        dailyLimit = 10,
        maxStepsPerTask = 15,
        memoryLimitBytes = 64L * 1024L,
    )

    val PRO_LIMITS = UsagePlanLimits(
        planName = "pro",
        hourlyLimit = 5,
        dailyLimit = 30,
        maxStepsPerTask = 30,
        memoryLimitBytes = 512L * 1024L,
    )

    fun limitsForPlan(plan: String?): UsagePlanLimits =
        if (plan.equals("pro", ignoreCase = true)) PRO_LIMITS else FREE_LIMITS

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> {
                val kb = safe / 1024.0
                if (kb >= 10.0) String.format(Locale.US, "%.0f KB", kb)
                else String.format(Locale.US, "%.1f KB", kb)
            }
            else -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
        }
    }

    fun localDateString(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        return Instant.ofEpochMilli(epochMs).atZone(zoneId).toLocalDate().toString()
    }

    fun nextLocalMidnightMs(nowMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): Long {
        val tomorrow: LocalDate = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate().plusDays(1)
        return tomorrow.atStartOfDay(zoneId).toInstant().toEpochMilli()
    }

    fun evaluate(
        events: List<LocalUsageEventEntity>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        limits: UsagePlanLimits = FREE_LIMITS,
        syncedWithServer: Boolean = false,
    ): UsageSnapshot {
        val today = localDateString(nowMs, zoneId)
        val monthPrefix = today.take(7)
        val hourAgo = nowMs - ROLLING_HOUR_MS
        val resetAtMs = nextLocalMidnightMs(nowMs, zoneId)

        val todayEvents = events.filter {
            it.localDate == today || localDateString(it.startedAtMs, zoneId) == today
        }
        val rollingEvents = events
            .filter { it.startedAtMs > hourAgo && it.startedAtMs <= nowMs }
            .sortedBy { it.startedAtMs }

        val dailyUsed = todayEvents.size
        val hourlyUsed = rollingEvents.size

        val reason = when {
            dailyUsed >= limits.dailyLimit -> LimitReason.DAILY_LIMIT
            hourlyUsed >= limits.hourlyLimit -> LimitReason.HOURLY_LIMIT
            else -> null
        }

        val nextEligible = when (reason) {
            LimitReason.DAILY_LIMIT -> resetAtMs
            LimitReason.HOURLY_LIMIT -> rollingEvents.firstOrNull()?.let { it.startedAtMs + ROLLING_HOUR_MS }
            null -> null
        }

        val dailyBuckets = events
            .groupBy { it.localDate.ifBlank { localDateString(it.startedAtMs, zoneId) } }
            .entries
            .map { (date, list) ->
                UsageDailyBucket(
                    localDate = date,
                    tasks = list.size,
                    completed = list.count { it.status == "completed" },
                    failed = list.count { it.status == "failed" || it.status == "cancelled" },
                    steps = list.sumOf { it.stepsUsed.coerceAtLeast(0) },
                )
            }
            .sortedByDescending { it.localDate }
            .take(14)

        return UsageSnapshot(
            plan = limits.planName,
            dailyUsed = dailyUsed,
            dailyLimit = limits.dailyLimit,
            hourlyUsed = hourlyUsed,
            hourlyLimit = limits.hourlyLimit,
            maxStepsPerTask = limits.maxStepsPerTask,
            dailyResetAtMs = resetAtMs,
            nextEligibleAtMs = nextEligible,
            limitReason = reason,
            monthlyTasks = events.count {
                val d = it.localDate.ifBlank { localDateString(it.startedAtMs, zoneId) }
                d.startsWith(monthPrefix)
            },
            completedTasks = events.count { it.status == "completed" },
            failedTasks = events.count { it.status == "failed" || it.status == "cancelled" },
            syncedWithServer = syncedWithServer,
            dailyHistory = dailyBuckets,
        )
    }

    fun checkLocalReservation(
        events: List<LocalUsageEventEntity>,
        clientRequestId: String,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        limits: UsagePlanLimits = FREE_LIMITS,
    ): ReservationOutcome {
        val duplicate = events.firstOrNull { it.clientRequestId == clientRequestId }
        val snapshot = evaluate(events, nowMs, zoneId, limits, syncedWithServer = false)
        if (duplicate != null) {
            return ReservationOutcome.Allowed(
                clientRequestId = clientRequestId,
                duplicate = true,
                maxSteps = duplicate.maxSteps,
                serverBacked = false,
                snapshot = snapshot,
            )
        }
        return when (snapshot.limitReason) {
            LimitReason.DAILY_LIMIT -> ReservationOutcome.Blocked(
                reason = LimitReason.DAILY_LIMIT,
                message = "You've used all ${limits.dailyLimit} tasks for today. Your allowance resets at midnight.",
                nextEligibleAtMs = snapshot.dailyResetAtMs,
                resetAtMs = snapshot.dailyResetAtMs,
                snapshot = snapshot,
            )
            LimitReason.HOURLY_LIMIT -> {
                val eligibleAt = snapshot.nextEligibleAtMs ?: (nowMs + ROLLING_HOUR_MS)
                ReservationOutcome.Blocked(
                    reason = LimitReason.HOURLY_LIMIT,
                    message = "${if (limits.planName == "pro") "Pro" else "Free"} plan allows ${limits.hourlyLimit} tasks per rolling hour. Next task opens at ${formatClockTime(eligibleAt, zoneId)}.",
                    nextEligibleAtMs = eligibleAt,
                    resetAtMs = snapshot.dailyResetAtMs,
                    snapshot = snapshot,
                )
            }
            null -> ReservationOutcome.Allowed(
                clientRequestId = clientRequestId,
                duplicate = false,
                maxSteps = limits.maxStepsPerTask,
                serverBacked = false,
                snapshot = snapshot,
            )
        }
    }

    fun formatClockTime(epochMs: Long, zoneId: ZoneId = ZoneId.systemDefault()): String {
        val formatter = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault()).withZone(zoneId)
        return formatter.format(Instant.ofEpochMilli(epochMs))
    }
}
