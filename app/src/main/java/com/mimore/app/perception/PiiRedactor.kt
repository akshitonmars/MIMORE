package com.mimore.app.perception

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Mandatory local privacy filter run before any UI tree or text leaves the device.
 * Masks passwords, OTPs, payment card numbers, CVVs, UPI IDs, and sensitive field values.
 */
@Singleton
class PiiRedactor @Inject constructor() {

    private val sensitiveFieldKeywords = listOf(
        "password",
        "passcode",
        "passwd",
        "pin",
        "otp",
        "cvv",
        "cvc",
        "card_number",
        "cardnumber",
        "credit_card",
        "debit_card",
        "aadhaar",
        "aadhar",
        "ssn",
        "social_security",
        "secret",
        "token",
        "mpin",
        "upi_pin",
    )

    private val cardNumberRegex = Regex(
        """(?<!\d)(?:\d[ -]?){13,18}\d(?!\d)"""
    )

    private val cvvContextRegex = Regex(
        """(?i)\b(cvv|cvc|security code)\s*[:=\-#]?\s*\d{3,4}\b"""
    )

    private val otpBeforeCodeRegex = Regex(
        """(?i)\b(otp|one[- ]time(?: password)?|verification code|verify code|auth(?:entication)? code|login code|security code|passcode|pin|mpin)\b[^0-9\n]{0,24}(\d{4,8})\b"""
    )

    private val otpAfterCodeRegex = Regex(
        """(?i)\b(\d{4,8})\b[^0-9\n]{0,20}\b(is your (?:otp|verification code|login code|code|pin)|otp|verification code)\b"""
    )

    private val upiIdRegex = Regex(
        """(?i)\b[a-z0-9._-]{2,}@(okicici|okhdfcbank|okaxis|oksbi|ybl|ibl|axl|paytm|upi|apl|icici|hdfcbank|sbi|kotak)\b"""
    )

    private val standaloneDigitsRegex = Regex("""^\s*\d{4,8}\s*$""")

    fun redactNode(node: RawUiNode): RawUiNode {
        val idLower = node.viewIdResourceName.orEmpty().lowercase()
        val hintLower = node.hintText.orEmpty().lowercase()
        val descLower = node.contentDescription.orEmpty().lowercase()
        val isSensitiveField = node.isPassword ||
            sensitiveFieldKeywords.any { kw ->
                idLower.contains(kw) || hintLower.contains(kw) || descLower.contains(kw)
            }

        val redactedText = when {
            node.text.isNullOrBlank() -> node.text
            node.isPassword -> REDACTED_PASSWORD
            isSensitiveField && standaloneDigitsRegex.matches(node.text) -> REDACTED_OTP
            isSensitiveField -> REDACTED_SENSITIVE
            else -> redactText(node.text)
        }

        val redactedDesc = when {
            node.contentDescription.isNullOrBlank() -> node.contentDescription
            node.isPassword -> REDACTED_PASSWORD
            else -> redactText(node.contentDescription)
        }

        val redactedHint = node.hintText?.let { redactText(it) }

        return node.copy(
            text = redactedText,
            contentDescription = redactedDesc,
            hintText = redactedHint,
            children = node.children.map(::redactNode),
        )
    }

    fun redactText(input: String): String {
        if (input.isBlank()) return input

        var result = input
        result = cardNumberRegex.replace(result) { match ->
            val digitsOnly = match.value.filter(Char::isDigit)
            if (digitsOnly.length in 13..19 && passesLuhnOrLongCard(digitsOnly)) {
                REDACTED_CARD
            } else {
                match.value
            }
        }

        result = cvvContextRegex.replace(result) { match ->
            "${match.groupValues[1]} $REDACTED_CVV"
        }

        result = otpBeforeCodeRegex.replace(result) { match ->
            match.value.replace(match.groupValues[2], REDACTED_OTP)
        }

        result = otpAfterCodeRegex.replace(result) { match ->
            match.value.replace(match.groupValues[1], REDACTED_OTP)
        }

        result = upiIdRegex.replace(result, REDACTED_UPI)

        return result
    }

    private fun passesLuhnOrLongCard(digits: String): Boolean {
        if (digits.length == 16) return true
        var sum = 0
        var alternate = false
        for (i in digits.length - 1 downTo 0) {
            var n = digits[i] - '0'
            if (alternate) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            alternate = !alternate
        }
        return sum % 10 == 0
    }

    companion object {
        const val REDACTED_PASSWORD = "[REDACTED_PASSWORD]"
        const val REDACTED_OTP = "[REDACTED_OTP]"
        const val REDACTED_CARD = "[REDACTED_CARD]"
        const val REDACTED_CVV = "[REDACTED_CVV]"
        const val REDACTED_UPI = "[REDACTED_UPI]"
        const val REDACTED_SENSITIVE = "[REDACTED_SENSITIVE]"
    }
}
