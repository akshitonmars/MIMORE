package com.mimore.app.tier0

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LocalPdfScorerTest {

    @Test
    fun `matches keyword and prefers most recent pdf`() {
        val candidates = listOf(
            PdfCandidate("train_tickets_old.pdf", modifiedEpochSec = 1000L, sizeBytes = 1200L, uriString = "u1"),
            PdfCandidate("electricity_bill.pdf", modifiedEpochSec = 3000L, sizeBytes = 800L, uriString = "u2"),
            PdfCandidate("train_tickets.pdf", modifiedEpochSec = 2500L, sizeBytes = 1400L, uriString = "u3"),
        )

        val match = LocalPdfScorer.selectBestMatch(candidates, "Send me the tickets pdf")
        assertNotNull(match)
        assertEquals("train_tickets.pdf", match!!.displayName)
    }

    @Test
    fun `handles singular and plural ticket keyword stems`() {
        val candidates = listOf(
            PdfCandidate("flight_ticket_blr.pdf", modifiedEpochSec = 5000L, sizeBytes = 900L, uriString = "u1"),
        )

        val match = LocalPdfScorer.selectBestMatch(candidates, "tickets")
        assertEquals("flight_ticket_blr.pdf", match?.displayName)
    }

    @Test
    fun `returns null when no filename matches specific keyword`() {
        val candidates = listOf(
            PdfCandidate("resume_2026.pdf", modifiedEpochSec = 5000L, sizeBytes = 900L, uriString = "u1"),
        )

        assertNull(LocalPdfScorer.selectBestMatch(candidates, "passport"))
    }
}
