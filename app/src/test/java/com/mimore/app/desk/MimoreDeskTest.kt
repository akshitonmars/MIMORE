package com.mimore.app.desk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MimoreDeskTest {

    @Test
    fun `DeskAdBlocker blocks ad and tracker domains while allowing content sites`() {
        assertTrue(DeskAdBlocker.isBlockedUrl("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js"))
        assertTrue(DeskAdBlocker.isBlockedUrl("https://www.google-analytics.com/analytics.js"))
        assertTrue(DeskAdBlocker.isBlockedUrl("https://static.doubleclick.net/instream/ad_status.js"))
        assertTrue(DeskAdBlocker.isBlockedUrl("https://connect.facebook.net/en_US/fbevents.js"))
        assertFalse(DeskAdBlocker.isBlockedUrl("https://www.gsmarena.com/xiaomi_redmi_note_14-123.php"))
        assertFalse(DeskAdBlocker.isBlockedUrl("https://www.amazon.in/dp/B0EXAMPLE"))
    }

    @Test
    fun `DeskUrlHelper normalizes URLs and computes stable zero-token SHA256 hashes`() {
        assertTrue(DeskUrlHelper.looksLikeUrl("gsmarena.com/phones"))
        assertTrue(DeskUrlHelper.looksLikeUrl("https://example.com"))
        assertFalse(DeskUrlHelper.looksLikeUrl("compare two phones under 25k"))

        assertEquals("https://gsmarena.com", DeskUrlHelper.normalizeUrl("gsmarena.com"))
        assertTrue(DeskUrlHelper.normalizeUrl("best phones 2026").startsWith("https://duckduckgo.com/?q="))

        val h1 = DeskUrlHelper.computeSnapshotHash("Price   ₹24,999\n\nIn stock")
        val h2 = DeskUrlHelper.computeSnapshotHash("price ₹24,999 in stock")
        val h3 = DeskUrlHelper.computeSnapshotHash("price ₹22,999 in stock")
        assertEquals(h1, h2)
        assertNotEquals(h1, h3)
    }

    @Test
    fun `DeskCommandMatcher routes open desk, watches, and background research`() {
        val openDesk = DeskCommandMatcher.match("open Desk")
        assertNotNull(openDesk)
        assertNull(openDesk?.type)

        val watch = DeskCommandMatcher.match("watch this price drop below 25000")
        assertEquals(DeskTaskType.WATCH, watch?.type)

        val bg = DeskCommandMatcher.match("compare top 3 phones across sites in background")
        assertEquals(DeskTaskType.ONE_SHOT, bg?.type)

        val scheduled = DeskCommandMatcher.match("check daily AI headlines every morning check")
        assertEquals(DeskTaskType.SCHEDULED, scheduled?.type)

        assertNull(DeskCommandMatcher.match("weather in Bengaluru"))
    }
}
