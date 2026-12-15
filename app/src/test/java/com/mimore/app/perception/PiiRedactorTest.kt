package com.mimore.app.perception

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiiRedactorTest {

    private val redactor = PiiRedactor()

    @Test
    fun `masks password nodes completely`() {
        val node = RawUiNode(
            packageName = "com.example.app",
            className = "android.widget.EditText",
            text = "MySuperSecret123!",
            isPassword = true,
            isEditable = true,
        )

        val redacted = redactor.redactNode(node)
        assertEquals(PiiRedactor.REDACTED_PASSWORD, redacted.text)
    }

    @Test
    fun `masks otp card cvv and upi ids while keeping prices and etas`() {
        val otpText = redactor.redactText("Your verification code is 492817 for login")
        assertTrue(otpText.contains(PiiRedactor.REDACTED_OTP))
        assertFalse(otpText.contains("492817"))

        val cardText = redactor.redactText("Pay with card 4532 1234 5678 9010 and CVV 842")
        assertTrue(cardText.contains(PiiRedactor.REDACTED_CARD))
        assertTrue(cardText.contains(PiiRedactor.REDACTED_CVV))
        assertFalse(cardText.contains("4532"))
        assertFalse(cardText.contains("842"))

        val upiText = redactor.redactText("Send to akshit.test@okhdfcbank")
        assertEquals("Send to ${PiiRedactor.REDACTED_UPI}", upiText)

        val menuText = "Bikanervala · Rasgulla (2 pcs) · ₹140 · 24 mins"
        assertEquals(menuText, redactor.redactText(menuText))
    }

    @Test
    fun `masks otp in node labeled as otp field`() {
        val node = RawUiNode(
            packageName = "com.example.app",
            className = "android.widget.EditText",
            viewIdResourceName = "com.example.app:id/otp_input",
            text = "839201",
            isEditable = true,
        )

        val redacted = redactor.redactNode(node)
        assertEquals(PiiRedactor.REDACTED_OTP, redacted.text)
    }
}
