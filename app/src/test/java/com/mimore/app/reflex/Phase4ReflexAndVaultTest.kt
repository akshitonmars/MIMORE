package com.mimore.app.reflex

import com.mimore.app.brain.AgentOrchestrator
import com.mimore.app.perception.HardBlockGuard
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.PrunedUiNode
import com.mimore.app.security.LocalSecretVault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase4ReflexAndVaultTest {

    @Test
    fun `LocalSecretVault tokenizes phone and email, resolves locally, masks, and clears`() {
        val vault = LocalSecretVault()
        val raw = "Install Zomato, enter 9876543210 and email user.test@example.com to login"
        val tokenized = vault.tokenizeAndStore(raw)

        assertFalse(tokenized.contains("9876543210"))
        assertFalse(tokenized.contains("user.test@example.com"))
        assertTrue(tokenized.contains("{{USER_PHONE_1}}"))
        assertTrue(tokenized.contains("{{USER_EMAIL_1}}"))

        assertEquals("9876543210", vault.resolveForLocalExecution("{{USER_PHONE_1}}"))
        assertEquals("user.test@example.com", vault.resolveForLocalExecution("{{USER_EMAIL_1}}"))
        assertEquals("Entered {{USER_PHONE_1}}", vault.maskSecretsInText("Entered 9876543210"))

        vault.clear()
        assertFalse(vault.hasSecrets())
        assertEquals("{{USER_PHONE_1}}", vault.resolveForLocalExecution("{{USER_PHONE_1}}"))
    }

    @Test
    fun `DialogReflex handles runtime permissions and safe promo dismiss while blocking unsafe buttons`() {
        val reflex = DialogReflex(HardBlockGuard())
        val permScreen = PrunedScreen(
            packageName = "com.android.permissioncontroller",
            nodes = listOf(
                PrunedUiNode(1, "Button", text = "Allow", bounds = "[0,0,100,50]", clickable = true),
                PrunedUiNode(2, "Button", text = "While using the app", bounds = "[0,60,100,110]", clickable = true),
            ),
            nodeTargets = emptyMap(),
            compactText = "",
            screenHash = "h1",
            structuralFingerprint = "s1",
            clickableCount = 2,
            estimatedTokens = 10,
        )
        val permTap = reflex.evaluate(permScreen, "Open Maps")
        assertNotNull(permTap)
        assertEquals(2, permTap?.node?.nodeId)

        val unsafeScreen = permScreen.copy(
            packageName = "com.example.shop",
            nodes = listOf(
                PrunedUiNode(1, "Button", text = "Pay now", bounds = "[0,0,100,50]", clickable = true),
                PrunedUiNode(2, "Button", text = "Confirm order", bounds = "[0,60,100,110]", clickable = true),
            ),
        )
        assertNull(reflex.evaluate(unsafeScreen, "Order food"))

        val bankScreen = permScreen.copy(packageName = "com.phonepe.app")
        assertNull(reflex.evaluate(bankScreen, "Open PhonePe"))

        val promoScreen = unsafeScreen.copy(
            nodes = listOf(
                PrunedUiNode(3, "Button", text = "Not now", bounds = "[0,0,100,50]", clickable = true),
            ),
        )
        assertEquals(3, reflex.evaluate(promoScreen, "Search milk")?.node?.nodeId)
        assertNull(reflex.evaluate(promoScreen, "Rate this app"))
    }

    @Test
    fun `computeDynamicStepBudget scales multi-app workflows to 28 steps and keeps simple tasks at 15`() {
        assertEquals(15, AgentOrchestrator.computeDynamicStepBudget("Open Settings", 15))
        assertEquals(28, AgentOrchestrator.computeDynamicStepBudget("Install Zomato, enter mobile number, fetch OTP, login, and search momos", 15))
        assertEquals(28, AgentOrchestrator.computeDynamicStepBudget("Search Doomsday trailer on YouTube and share to WhatsApp", 15))
    }
}
