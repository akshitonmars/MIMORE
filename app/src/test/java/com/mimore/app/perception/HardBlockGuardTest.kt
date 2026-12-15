package com.mimore.app.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HardBlockGuardTest {

    private val guard = HardBlockGuard()

    @Test
    fun `blocks payment banking and password manager packages`() {
        val gpay = guard.evaluate("com.google.android.apps.nbu.paisa.user")
        assertTrue(gpay.isBlocked)
        assertEquals(HardBlockGuard.PAUSED_MESSAGE, gpay.reason)

        assertTrue(guard.evaluate("com.phonepe.app").isBlocked)
        assertTrue(guard.evaluate("net.one97.paytm").isBlocked)
        assertTrue(guard.evaluate("com.x8bit.bitwarden").isBlocked)
    }

    @Test
    fun `blocks android settings security and biometric screens only`() {
        val securityScreen = guard.evaluate(
            packageName = "com.android.settings",
            screenSignals = listOf("Security & privacy", "Fingerprint Unlock"),
        )
        assertTrue(securityScreen.isBlocked)

        val displaySettings = guard.evaluate(
            packageName = "com.android.settings",
            screenSignals = listOf("Display", "Adaptive brightness"),
        )
        assertFalse(displaySettings.isBlocked)
    }

    @Test
    fun `allows normal consumer apps`() {
        assertFalse(guard.evaluate("com.application.zomato").isBlocked)
        assertFalse(guard.evaluate("com.whatsapp").isBlocked)
    }
}
