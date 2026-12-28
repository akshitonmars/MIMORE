package com.mimore.app.ui

import com.mimore.app.data.prefs.VoiceProfile
import com.mimore.app.ui.components.SIDEBAR_CLOSE_PROGRESS_THRESHOLD
import com.mimore.app.ui.components.SIDEBAR_OPEN_PROGRESS_THRESHOLD
import com.mimore.app.ui.components.resolveSidebarOpenState
import com.mimore.app.ui.screens.buildDistinctSuggestedActions
import com.mimore.app.ui.viewmodel.MimoreMainViewModel
import com.mimore.app.ui.viewmodel.TaskSessionUi
import com.mimore.app.voice.ui.OrbSignature
import com.mimore.app.voice.wake.WakeWordDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiAndVoiceOverhaulTest {

    @Test
    fun `deduplicateSessions collapses normalized duplicates while preserving latest original casing`() {
        val sessions = listOf(
            TaskSessionUi(taskId = 1, goal = "open youtube", status = "COMPLETED", summary = "", startedAtMs = 1000L, steps = emptyList()),
            TaskSessionUi(taskId = 2, goal = "  Open   YouTube!  ", status = "COMPLETED", summary = "", startedAtMs = 3000L, steps = emptyList()),
            TaskSessionUi(taskId = 3, goal = "Check Zomato", status = "COMPLETED", summary = "", startedAtMs = 2000L, steps = emptyList()),
            TaskSessionUi(taskId = 4, goal = "check zomato.", status = "COMPLETED", summary = "", startedAtMs = 500L, steps = emptyList()),
        )
        val deduped = MimoreMainViewModel.deduplicateSessions(sessions)
        assertEquals(2, deduped.size)
        assertEquals("  Open   YouTube!  ", deduped[0].goal)
        assertEquals(3000L, deduped[0].startedAtMs)
        assertEquals("Check Zomato", deduped[1].goal)
        assertEquals(2000L, deduped[1].startedAtMs)
    }

    @Test
    fun `buildDistinctSuggestedActions excludes visible recents and avoids truncated sentences`() {
        val recents = listOf(
            TaskSessionUi(taskId = 1, goal = "play ashke on youtube", status = "COMPLETED", summary = "", startedAtMs = 3000L, steps = emptyList()),
            TaskSessionUi(taskId = 2, goal = "go to blinkit add two breads to cart", status = "COMPLETED", summary = "", startedAtMs = 2000L, steps = emptyList()),
        )
        val suggestions = buildDistinctSuggestedActions(
            allSessions = recents,
            visibleRecents = recents,
        )
        assertTrue(suggestions.isNotEmpty())
        suggestions.forEach { item ->
            assertFalse("Suggestion should not be truncated with ellipsis: ${item.label}", item.label.contains("…"))
            assertFalse("Suggestion should not duplicate recent YouTube task: ${item.label}", item.label.contains("YouTube", ignoreCase = true))
            assertFalse("Suggestion should not duplicate recent Blinkit task: ${item.label}", item.label.contains("Blinkit", ignoreCase = true))
            assertTrue("Suggestion label should stay concise: ${item.label}", item.label.split(' ').size <= 3)
        }
    }

    @Test
    fun `phonetic wake phrase matcher handles common Hey Mimore variants and strips prefix`() {
        assertTrue(WakeWordDetector.matchesPhoneticWakePhrase("Hey Mimore open YouTube"))
        assertTrue(WakeWordDetector.matchesPhoneticWakePhrase("hey me more, check weather"))
        assertTrue(WakeWordDetector.matchesPhoneticWakePhrase("Hey mimor"))
        assertTrue(WakeWordDetector.matchesPhoneticWakePhrase("hey memore set an alarm"))
        assertTrue(WakeWordDetector.matchesPhoneticWakePhrase("hey my more find pdf"))
        assertFalse(WakeWordDetector.matchesPhoneticWakePhrase("open youtube now"))

        assertEquals("open YouTube", WakeWordDetector.stripWakePrefix("Hey Mimore open YouTube"))
        assertEquals("check weather", WakeWordDetector.stripWakePrefix("hey me more, check weather"))
        assertEquals("", WakeWordDetector.stripWakePrefix("Hey Mimore"))
    }

    @Test
    fun `each VoiceProfile maps to a distinct OrbSignature`() {
        val signatures = VoiceProfile.entries.map { OrbSignature.forVoice(it) }
        assertEquals(VoiceProfile.entries.size, signatures.toSet().size)
    }

    @Test
    fun `resolveSidebarOpenState opens on shorter swipe distance or rightward flick`() {
        val thresholdPx = 480f
        assertFalse(
            resolveSidebarOpenState(
                isCurrentlyOpen = false,
                progress = SIDEBAR_OPEN_PROGRESS_THRESHOLD - 0.01f,
                velocityXPx = 0f,
                openVelocityThresholdPx = thresholdPx,
                closeVelocityThresholdPx = thresholdPx,
            ),
        )
        assertTrue(
            resolveSidebarOpenState(
                isCurrentlyOpen = false,
                progress = SIDEBAR_OPEN_PROGRESS_THRESHOLD,
                velocityXPx = 0f,
                openVelocityThresholdPx = thresholdPx,
                closeVelocityThresholdPx = thresholdPx,
            ),
        )
        assertTrue(
            resolveSidebarOpenState(
                isCurrentlyOpen = false,
                progress = 0.05f,
                velocityXPx = thresholdPx + 1f,
                openVelocityThresholdPx = thresholdPx,
                closeVelocityThresholdPx = thresholdPx,
            ),
        )
        assertFalse(
            resolveSidebarOpenState(
                isCurrentlyOpen = true,
                progress = SIDEBAR_CLOSE_PROGRESS_THRESHOLD - 0.01f,
                velocityXPx = 0f,
                openVelocityThresholdPx = thresholdPx,
                closeVelocityThresholdPx = thresholdPx,
            ),
        )
        assertFalse(
            resolveSidebarOpenState(
                isCurrentlyOpen = true,
                progress = 0.95f,
                velocityXPx = -(thresholdPx + 1f),
                openVelocityThresholdPx = thresholdPx,
                closeVelocityThresholdPx = thresholdPx,
            ),
        )
    }
}
