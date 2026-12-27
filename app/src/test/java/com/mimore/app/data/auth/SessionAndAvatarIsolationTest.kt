package com.mimore.app.data.auth

import com.mimore.app.data.db.LibraryItemEntity
import com.mimore.app.data.db.LocalUsageEventEntity
import com.mimore.app.data.db.MacroRecordEntity
import com.mimore.app.data.db.MemoryRecordEntity
import com.mimore.app.data.db.TaskLogEntity
import com.mimore.app.data.db.VipRuleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionAndAvatarIsolationTest {

    @Test
    fun `normalizePhotoUrl rejects blank literal null undefined and unsafe schemes`() {
        assertNull(AvatarUtils.normalizePhotoUrl(null))
        assertNull(AvatarUtils.normalizePhotoUrl(""))
        assertNull(AvatarUtils.normalizePhotoUrl("   "))
        assertNull(AvatarUtils.normalizePhotoUrl("null"))
        assertNull(AvatarUtils.normalizePhotoUrl("NULL"))
        assertNull(AvatarUtils.normalizePhotoUrl("undefined"))
        assertNull(AvatarUtils.normalizePhotoUrl("javascript:alert(1)"))
        assertNull(AvatarUtils.normalizePhotoUrl("https://"))
        assertNull(AvatarUtils.normalizePhotoUrl("content://"))
        assertEquals(
            "https://lh3.googleusercontent.com/a/photo",
            AvatarUtils.normalizePhotoUrl("  https://lh3.googleusercontent.com/a/photo  "),
        )
        assertEquals(
            "content://media/picker/1234",
            AvatarUtils.normalizePhotoUrl("content://media/picker/1234"),
        )
    }

    @Test
    fun `computeMonogram uses displayName then email then null for person icon fallback`() {
        assertEquals("A", AvatarUtils.computeMonogram("Akshit Sharma", "other@example.com"))
        assertEquals("R", AvatarUtils.computeMonogram("   ", "rahul@example.com"))
        assertEquals("K", AvatarUtils.computeMonogram(null, "kiran@example.com"))
        assertNull(AvatarUtils.computeMonogram("", ""))
        assertNull(AvatarUtils.computeMonogram("  !!!  ", "   "))
    }

    @Test
    fun `isLocalDeviceUri distinguishes content and file URIs from remote URLs`() {
        assertTrue(AvatarUtils.isLocalDeviceUri("content://com.android.providers.media/1"))
        assertTrue(AvatarUtils.isLocalDeviceUri("file:///storage/emulated/0/a.jpg"))
        assertFalse(AvatarUtils.isLocalDeviceUri("https://example.com/a.jpg"))
        assertFalse(AvatarUtils.isLocalDeviceUri("null"))
    }

    @Test
    fun `sanitizePathSegment keeps folder names safe across account uids`() {
        assertEquals("user_123-abc.ok", AvatarUtils.sanitizePathSegment("user/123-abc.ok"))
        assertEquals("local_guest", AvatarUtils.sanitizePathSegment("   "))
    }

    @Test
    fun `all Room entities default ownerUid to local_guest so unowned rows never merge into accounts`() {
        assertEquals(
            SessionManager.LOCAL_GUEST_UID,
            TaskLogEntity(taskId = 1, goal = "g", step = 0, packageName = "p", thought = "t", action = "a", result = "r", provider = "pr", status = "RUNNING").ownerUid,
        )
        assertEquals(
            SessionManager.LOCAL_GUEST_UID,
            LibraryItemEntity(title = "t", content = "c").ownerUid,
        )
        assertEquals(
            SessionManager.LOCAL_GUEST_UID,
            MemoryRecordEntity(category = "USER", title = "t", content = "c").ownerUid,
        )
        assertEquals(
            SessionManager.LOCAL_GUEST_UID,
            MacroRecordEntity(intentSignature = "sig", appPackage = "pkg", stepsJson = "[]").ownerUid,
        )
        assertEquals(
            SessionManager.LOCAL_GUEST_UID,
            LocalUsageEventEntity(clientRequestId = "r1", goalPreview = "g", localDate = "2026-12-27", timezoneId = "UTC", status = "running", startedAtMs = 1L).ownerUid,
        )
        assertEquals(
            SessionManager.LOCAL_GUEST_UID,
            VipRuleEntity(senderPattern = "Mom", triggerKeyword = "ticket").ownerUid,
        )
    }

    @Test
    fun `UserSession effectiveDisplayName falls back cleanly to email local part`() {
        assertEquals(
            "Akshit",
            UserSession(uid = "u1", email = "akshit@example.com", displayName = "Akshit").effectiveDisplayName,
        )
        assertEquals(
            "Akshit",
            UserSession(uid = "u1", email = "akshit@example.com", displayName = "").effectiveDisplayName,
        )
        assertEquals(
            "Mimore User",
            UserSession(uid = "u1", email = "", displayName = "").effectiveDisplayName,
        )
    }
}
