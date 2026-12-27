package com.mimore.app.reflex

import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.mimore.app.perception.AccessibilityBridge
import com.mimore.app.perception.ActionExecutor
import com.mimore.app.perception.ActionResult
import com.mimore.app.perception.PerceptionState
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.PrunedUiNode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import javax.inject.Inject
import javax.inject.Singleton

data class OtpReflexResult(
    val filled: Boolean,
    val redactedLogMessage: String,
)

/**
 * 100% local, zero-cloud OTP extraction & fill reflex.
 * HARD PRIVACY RULE: extracted OTP digits are NEVER logged, saved to traces, or sent to /backend.
 */
@Singleton
class OtpHelper @Inject constructor(
    @ApplicationContext private val context: Context,
    private val accessibilityBridge: AccessibilityBridge,
    private val actionExecutor: ActionExecutor,
) {
    fun isOtpScreen(screen: PrunedScreen, goal: String): Boolean {
        val goalWantsAuth = OTP_GOAL_REGEX.containsMatchIn(goal)
        val combinedText = screen.nodes.joinToString(" ") {
            listOfNotNull(it.text, it.desc, it.hint).joinToString(" ")
        }.lowercase()
        val hasOtpCopy = OTP_SCREEN_COPY_REGEX.containsMatchIn(combinedText)
        val editableCount = screen.nodes.count { it.editable && it.enabled }
        val looksLikeSplitBoxes = editableCount in 4..6 && (hasOtpCopy || goalWantsAuth)
        return hasOtpCopy || looksLikeSplitBoxes
    }

    /**
     * Stage 1: Wait 2.5s locally for SMS Retriever auto-fill or Gboard 1-tap OTP suggestion chip.
     * Stage 2: Peek default SMS app locally, extract 4-6 digit code, return immediately to origin app,
     *          and fill single or split digit boxes locally. Returns ONLY redacted status text.
     */
    suspend fun fetchAndFillOtp(
        senderHint: String,
        originScreen: PrunedScreen,
    ): OtpReflexResult {
        val returnPackage = originScreen.packageName
        if (returnPackage.isBlank()) {
            return OtpReflexResult(false, "[REFLEX] Cannot identify app for OTP fill")
        }

        // Stage 1: 2.5s grace window for OS autofill / Gboard OTP chip.
        val waited = waitForAutofillOrTapChip(senderHint)
        if (waited != null) return waited

        // Stage 2: Local Messages peek (zero LLM calls, zero backend traffic).
        val smsPackage = runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: "com.google.android.apps.messaging"

        val smsIntent = context.packageManager.getLaunchIntentForPackage(smsPackage)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return OtpReflexResult(false, "[REFLEX] No default SMS app found for local OTP peek")

        val launchedSms = runCatching { context.startActivity(smsIntent); true }.getOrDefault(false)
        if (!launchedSms) {
            return OtpReflexResult(false, "[REFLEX] Could not open Messages for local OTP peek")
        }

        delay(SMS_SETTLE_MS)
        val code = scanMessagesForOtp(senderHint)

        // Return immediately to original app regardless of whether code was found.
        returnToApp(returnPackage)
        delay(RETURN_SETTLE_MS)

        if (code == null) {
            return OtpReflexResult(false, "[REFLEX] No matching OTP found locally in Messages")
        }

        val freshScreen = (accessibilityBridge.captureScreenSettled() as? PerceptionState.Ready)?.screen
            ?: return OtpReflexResult(false, "[REFLEX] Returned from Messages but target screen unavailable")

        val filled = fillOtpIntoScreen(freshScreen, code)
        return if (filled) {
            OtpReflexResult(true, "[REFLEX] Filled ${code.length}-digit OTP locally (redacted)")
        } else {
            OtpReflexResult(false, "[REFLEX] Found ${code.length}-digit OTP locally but could not populate field (redacted)")
        }
    }

    private suspend fun waitForAutofillOrTapChip(senderHint: String): OtpReflexResult? {
        var elapsed = 0L
        while (elapsed < AUTOFILL_GRACE_MS) {
            delay(500L)
            elapsed += 500L
            val current = (accessibilityBridge.captureScreen() as? PerceptionState.Ready)?.screen ?: continue
            // If a single OTP input now holds 4-6 digits, SMS Retriever filled it automatically.
            val autoFilled = current.nodes.any { node ->
                node.editable && node.text?.trim()?.matches(EXACT_OTP_DIGITS_REGEX) == true
            }
            if (autoFilled) {
                return OtpReflexResult(true, "[REFLEX] OTP auto-filled by system (redacted)")
            }
            // Look for Gboard / OS 1-tap OTP suggestion chip matching 4-6 digits.
            val chip = current.nodes.firstOrNull { node ->
                node.clickable && !node.editable && node.enabled &&
                    (node.text?.trim()?.matches(EXACT_OTP_DIGITS_REGEX) == true)
            }
            if (chip != null) {
                val tapRes = actionExecutor.tap(chip.nodeId)
                if (tapRes is ActionResult.Success) {
                    val len = chip.text?.trim()?.length ?: 6
                    return OtpReflexResult(true, "[REFLEX] Filled $len-digit OTP via suggestion chip (redacted)")
                }
            }
        }
        return null
    }

    private suspend fun scanMessagesForOtp(senderHint: String): String? {
        val hintLower = senderHint.trim().lowercase()
        val firstScreen = (accessibilityBridge.captureScreenSettled() as? PerceptionState.Ready)?.screen ?: return null
        val rows = firstScreen.nodes.filter { !it.text.isNullOrBlank() || !it.desc.isNullOrBlank() }

        // Direct extraction if OTP already visible in message list preview.
        extractMatchingOtp(rows, hintLower)?.let { return it }

        // Otherwise tap the top matching thread once and re-scan locally.
        val threadCandidate = firstScreen.nodes.firstOrNull { node ->
            node.clickable && node.enabled && run {
                val txt = "${node.text.orEmpty()} ${node.desc.orEmpty()}".lowercase()
                (hintLower.isNotBlank() && txt.contains(hintLower)) ||
                    txt.contains("otp") ||
                    txt.contains("verification")
            }
        } ?: return null

        actionExecutor.tap(threadCandidate.nodeId)
        delay(600L)
        val threadScreen = (accessibilityBridge.captureScreenSettled() as? PerceptionState.Ready)?.screen ?: return null
        val threadRows = threadScreen.nodes.filter { !it.text.isNullOrBlank() || !it.desc.isNullOrBlank() }
        return extractMatchingOtp(threadRows, hintLower, requireSenderMatch = false)
    }

    private fun extractMatchingOtp(
        nodes: List<PrunedUiNode>,
        hintLower: String,
        requireSenderMatch: Boolean = true,
    ): String? {
        val joinedLines = nodes.mapNotNull {
            listOfNotNull(it.text, it.desc).joinToString(" ").trim().takeIf { s -> s.isNotEmpty() }
        }
        // Prefer lines mentioning senderHint + OTP keyword.
        val prioritized = joinedLines.sortedByDescending { line ->
            val l = line.lowercase()
            var score = 0
            if (hintLower.isNotBlank() && l.contains(hintLower)) score += 5
            if (l.contains("otp") || l.contains("verification") || l.contains("code")) score += 3
            score
        }
        for (line in prioritized) {
            val l = line.lowercase()
            val matchesContext = (hintLower.isNotBlank() && l.contains(hintLower)) ||
                l.contains("otp") || l.contains("verification") || l.contains("passcode") || l.contains("code")
            if (requireSenderMatch && !matchesContext) continue
            val code = OTP_CODE_REGEX.find(line)?.groupValues?.getOrNull(1)
            if (code != null) return code
        }
        return null
    }

    private suspend fun fillOtpIntoScreen(screen: PrunedScreen, code: String): Boolean {
        val editables = screen.nodes
            .filter { it.editable && it.enabled }
            .sortedBy { it.nodeId }
        if (editables.isEmpty()) return false

        // Split 4-6 single-digit OTP boxes.
        if (editables.size in 4..6 && code.length == editables.size) {
            var allOk = true
            for (i in code.indices) {
                val res = actionExecutor.typeText(editables[i].nodeId, code[i].toString(), submit = false)
                if (res !is ActionResult.Success) allOk = false
            }
            return allOk
        }

        // Standard single OTP EditText.
        val target = editables.firstOrNull { node ->
            val meta = "${node.hint.orEmpty()} ${node.desc.orEmpty()} ${node.resId.orEmpty()}".lowercase()
            meta.contains("otp") || meta.contains("code") || meta.contains("verify")
        } ?: editables.first()
        val res = actionExecutor.typeText(target.nodeId, code, submit = false)
        return res is ActionResult.Success
    }

    private fun returnToApp(returnPackage: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(returnPackage)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        } ?: return
        runCatching { context.startActivity(intent) }
    }

    companion object {
        private const val AUTOFILL_GRACE_MS = 2_500L
        private const val SMS_SETTLE_MS = 1_200L
        private const val RETURN_SETTLE_MS = 700L

        private val OTP_GOAL_REGEX = Regex("""\b(otp|login|log\s*in|sign\s*in|verify|verification)\b""", RegexOption.IGNORE_CASE)
        private val OTP_SCREEN_COPY_REGEX = Regex("""\b(enter\s+otp|verification\s+code|enter\s+code|verify\s+otp|4[- ]digit|6[- ]digit|sent\s+to\s+\+?[\d*]+)\b""", RegexOption.IGNORE_CASE)
        private val EXACT_OTP_DIGITS_REGEX = Regex("""^\d{4,6}$""")
        private val OTP_CODE_REGEX = Regex("""\b(\d{4,6})\b""")
    }
}
