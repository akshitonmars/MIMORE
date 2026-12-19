package com.mimore.app.data.usage

import com.mimore.app.data.db.LocalUsageEventEntity
import com.mimore.app.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class UsagePolicyTest {

    private val ist = ZoneId.of("Asia/Kolkata")
    private val utc = ZoneId.of("UTC")

    private fun event(
        id: String,
        startedAtMs: Long,
        zoneId: ZoneId = utc,
        status: String = "completed",
        stepsUsed: Int = 6,
    ): LocalUsageEventEntity = LocalUsageEventEntity(
        clientRequestId = id,
        goalPreview = "Test task $id",
        localDate = UsagePolicy.localDateString(startedAtMs, zoneId),
        timezoneId = zoneId.id,
        status = status,
        stepsUsed = stepsUsed,
        maxSteps = 20,
        startedAtMs = startedAtMs,
    )

    @Test
    fun `first task is allowed on free plan`() {
        val now = Instant.parse("2026-12-19T10:00:00Z").toEpochMilli()
        val outcome = UsagePolicy.checkLocalReservation(emptyList(), "req-1", now, utc)
        assertTrue(outcome is ReservationOutcome.Allowed)
        val allowed = outcome as ReservationOutcome.Allowed
        assertFalse(allowed.duplicate)
        assertEquals(20, allowed.maxSteps)
        assertEquals(5, allowed.snapshot.dailyRemaining)
    }

    @Test
    fun `rolling 60 minute window blocks second task with exact next eligible time`() {
        val now = Instant.parse("2026-12-19T10:30:00Z").toEpochMilli()
        val firstStart = now - 25L * 60L * 1000L
        val outcome = UsagePolicy.checkLocalReservation(
            events = listOf(event("req-1", firstStart)),
            clientRequestId = "req-2",
            nowMs = now,
            zoneId = utc,
        )
        assertTrue(outcome is ReservationOutcome.Blocked)
        val blocked = outcome as ReservationOutcome.Blocked
        assertEquals(LimitReason.HOURLY_LIMIT, blocked.reason)
        assertEquals(firstStart + UsagePolicy.ROLLING_HOUR_MS, blocked.nextEligibleAtMs)
    }

    @Test
    fun `task allowed after 61 minutes even within same clock hour logic`() {
        val now = Instant.parse("2026-12-19T10:05:00Z").toEpochMilli()
        val prev = now - 61L * 60L * 1000L
        val outcome = UsagePolicy.checkLocalReservation(
            events = listOf(event("req-1", prev)),
            clientRequestId = "req-2",
            nowMs = now,
            zoneId = utc,
        )
        assertTrue(outcome is ReservationOutcome.Allowed)
    }

    @Test
    fun `five tasks in local day triggers daily limit resetting at local midnight`() {
        val now = Instant.parse("2026-12-19T18:00:00Z").toEpochMilli() // 23:30 IST
        val events = (0 until 5).map { idx ->
            event("req-$idx", now - (idx * 2L + 2L) * 3_600_000L, ist, if (idx == 4) "failed" else "completed")
        }
        val outcome = UsagePolicy.checkLocalReservation(events, "req-6", now, ist)
        assertTrue(outcome is ReservationOutcome.Blocked)
        val blocked = outcome as ReservationOutcome.Blocked
        assertEquals(LimitReason.DAILY_LIMIT, blocked.reason)
        assertEquals("2026-12-19T18:30:00Z", Instant.ofEpochMilli(blocked.resetAtMs).toString())
        assertEquals(4, blocked.snapshot.completedTasks)
        assertEquals(1, blocked.snapshot.failedTasks)
    }

    @Test
    fun `duplicate client request id is idempotent and does not double charge`() {
        val now = Instant.parse("2026-12-19T12:00:00Z").toEpochMilli()
        val existing = event("same-id", now - 5L * 60L * 1000L, status = "running")
        val outcome = UsagePolicy.checkLocalReservation(listOf(existing), "same-id", now, utc)
        assertTrue(outcome is ReservationOutcome.Allowed)
        assertTrue((outcome as ReservationOutcome.Allowed).duplicate)
    }

    @Test
    fun `default theme mode falls back to warm dark`() {
        assertEquals(ThemeMode.WARM_DARK, ThemeMode.fromWire(null))
        assertEquals(ThemeMode.WARM_DARK, ThemeMode.fromWire("unknown"))
        assertEquals(ThemeMode.WARM_LIGHT, ThemeMode.fromWire("warm_light"))
        assertEquals(ThemeMode.SYSTEM, ThemeMode.fromWire("system"))
    }
}
