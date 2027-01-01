package com.mimore.app.desk

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.MediaStore
import java.net.URLEncoder

/**
 * Zero-permission local Android Intent fast-path executed directly from Desk's composer.
 * Handles simple device requests (alarms, timers, navigation, camera, dialer, WhatsApp drafts)
 * using standard Android Intents — zero AccessibilityService required.
 */
object LocalIntentRouter {

    data class LocalActionResult(
        val handled: Boolean,
        val replyText: String,
    )

    private val ALARM_RE = Regex(
        """\b(?:set|create|add)\s+(?:an?\s+)?alarm\s+(?:for|at)\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\b""",
        RegexOption.IGNORE_CASE,
    )
    private val TIMER_RE = Regex(
        """\b(?:set|start)\s+(?:a\s+)?(\d+)\s*(min|minute|minutes|sec|second|seconds|hr|hour|hours)\s+timer\b|\btimer\s+(?:for\s+)?(\d+)\s*(min|minute|minutes|sec|second|seconds|hr|hour|hours)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val NAV_RE = Regex(
        """^\s*(?:navigate|directions|take\s+me|route)\s+to\s+(.+)$""",
        RegexOption.IGNORE_CASE,
    )
    private val CAMERA_RE = Regex(
        """^\s*(?:open|launch|take\s+a?\s*photo|selfie|start)\s*(?:the\s+)?camera\s*[.!]*$|^\s*take\s+a\s+(?:photo|picture|selfie)\s*[.!]*$""",
        RegexOption.IGNORE_CASE,
    )
    private val CALL_RE = Regex(
        """^\s*(?:call|dial|phone)\s+(.+)$""",
        RegexOption.IGNORE_CASE,
    )
    private val WHATSAPP_RE = Regex(
        """^\s*(?:draft|send|write|message)\s+(?:a\s+)?whatsapp\s+(?:to\s+)?([^\s:]+)(?:[\s:,-]+(.*))?$""",
        RegexOption.IGNORE_CASE,
    )

    fun tryHandle(context: Context, rawInput: String): LocalActionResult? {
        val text = rawInput.trim()
        if (text.isEmpty() || text.length > 140) return null

        // 1. Alarm
        ALARM_RE.find(text)?.let { m ->
            var hour = m.groupValues[1].toIntOrNull() ?: return null
            val minute = m.groupValues[2].toIntOrNull() ?: 0
            val ampm = m.groupValues[3].lowercase()
            if (ampm == "pm" && hour in 1..11) hour += 12
            if (ampm == "am" && hour == 12) hour = 0
            if (hour !in 0..23 || minute !in 0..59) return null
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, minute)
                putExtra(AlarmClock.EXTRA_MESSAGE, "Mimore Alarm")
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val ok = launchSafe(context, intent)
            val disp = "%d:%02d %s".format(
                when {
                    hour == 0 -> 12
                    hour > 12 -> hour - 12
                    else -> hour
                },
                minute,
                if (hour >= 12) "PM" else "AM",
            )
            return if (ok) LocalActionResult(true, "Opened your Clock app to set an alarm for **$disp**.")
            else LocalActionResult(false, "Couldn't open your Clock app to set that alarm.")
        }

        // 2. Timer
        TIMER_RE.find(text)?.let { m ->
            val valueStr = m.groupValues[1].ifBlank { m.groupValues[3] }
            val unitStr = m.groupValues[2].ifBlank { m.groupValues[4] }.lowercase()
            val amount = valueStr.toIntOrNull() ?: return null
            val seconds = when {
                unitStr.startsWith("hr") || unitStr.startsWith("hour") -> amount * 3600
                unitStr.startsWith("min") -> amount * 60
                else -> amount
            }
            if (seconds <= 0) return null
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(AlarmClock.EXTRA_MESSAGE, "Mimore Timer")
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val ok = launchSafe(context, intent)
            return if (ok) LocalActionResult(true, "Started a **$amount $unitStr** timer.")
            else LocalActionResult(false, "Couldn't open your Clock app to start that timer.")
        }

        // 3. Navigation
        NAV_RE.find(text)?.let { m ->
            val dest = m.groupValues[1].trim().trimEnd('.', '!')
            if (dest.isEmpty()) return null
            val encoded = URLEncoder.encode(dest, "UTF-8")
            val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$encoded")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val geoIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val ok = launchSafe(context, navIntent) || launchSafe(context, geoIntent)
            return if (ok) LocalActionResult(true, "Opening directions to **$dest**.")
            else LocalActionResult(false, "Couldn't open a maps app for **$dest**.")
        }

        // 4. Camera
        if (CAMERA_RE.containsMatchIn(text)) {
            val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val ok = launchSafe(context, intent)
            return if (ok) LocalActionResult(true, "Opened your Camera.")
            else LocalActionResult(false, "Couldn't open your Camera app.")
        }

        // 5. Dialer
        CALL_RE.find(text)?.let { m ->
            val target = m.groupValues[1].trim().trimEnd('.', '!')
            val digits = target.replace(Regex("""[^\d+*#]"""), "")
            val uri = if (digits.length >= 3) Uri.parse("tel:$digits") else Uri.parse("tel:")
            val intent = Intent(Intent.ACTION_DIAL, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val ok = launchSafe(context, intent)
            return if (ok) {
                val msg = if (digits.length >= 3) "Opened your dialer with **$digits**."
                else "Opened your dialer so you can select **$target**."
                LocalActionResult(true, msg)
            } else {
                LocalActionResult(false, "Couldn't open your Phone app.")
            }
        }

        // 6. WhatsApp draft (standard wa.me link — zero Accessibility!)
        WHATSAPP_RE.find(text)?.let { m ->
            val target = m.groupValues[1].trim()
            val message = m.groupValues[2].trim()
            val digits = target.replace(Regex("""[^\d]"""), "")
            val encodedMsg = URLEncoder.encode(message, "UTF-8")
            val url = if (digits.length >= 7) {
                "https://wa.me/$digits${if (message.isNotEmpty()) "?text=$encodedMsg" else ""}"
            } else {
                "https://wa.me/${if (message.isNotEmpty()) "?text=$encodedMsg" else ""}"
            }
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val ok = launchSafe(context, intent)
            return if (ok) LocalActionResult(true, "Opened WhatsApp with your draft ready to send.")
            else LocalActionResult(false, "Couldn't open WhatsApp on this device.")
        }

        return null
    }

    private fun launchSafe(context: Context, intent: Intent): Boolean =
        runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
}
