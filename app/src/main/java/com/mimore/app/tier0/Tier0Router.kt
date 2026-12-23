package com.mimore.app.tier0

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.mimore.app.brain.Tier0ActionOutcome
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.perception.HardBlockGuard
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

private data class CachedReplyAction(
    val sender: String,
    val packageName: String,
    val action: Notification.Action,
    val postedAtMs: Long,
)

/**
 * Deterministic Tier 0 fast-path router resolving common OS actions directly
 * via Android Intents (<500ms, 0 LLM calls) before waking the Accessibility loop:
 * - Fuzzy launcher map (cached in memory)
 * - System Settings deep links (Wi-Fi, Bluetooth, Display, Battery, Sound, etc.)
 * - Local Downloads/ / Documents/ PDF lookup via MediaStore / SAF
 * - Alarms & timers (AlarmClock.ACTION_SET_ALARM / ACTION_SET_TIMER)
 * - Direct WhatsApp RemoteInput reply for recent VIP notifications
 */
@Singleton
class Tier0Router @Inject constructor(
    @ApplicationContext private val context: Context,
    private val intentExecutor: IntentExecutor,
    private val localFileFinder: LocalFileFinder,
    private val hardBlockGuard: HardBlockGuard,
    private val configSource: BackendConfigSource,
) {
    @Volatile
    private var cachedLauncherMap: Map<String, String> = emptyMap()

    @Volatile
    private var lastLauncherCacheMs: Long = 0L

    private val vipReplyActions = ConcurrentHashMap<String, CachedReplyAction>()

    fun registerVipReplyAction(sender: String, packageName: String, notification: Notification) {
        val replyAction = notification.actions?.firstOrNull {
            !it.remoteInputs.isNullOrEmpty() && it.actionIntent != null
        } ?: return
        val key = sender.trim().lowercase()
        if (key.isNotEmpty()) {
            vipReplyActions[key] = CachedReplyAction(
                sender = sender.trim(),
                packageName = packageName,
                action = replyAction,
                postedAtMs = System.currentTimeMillis(),
            )
        }
    }

    fun resolveFuzzyAppPackage(goalOrAppName: String): String? {
        intentExecutor.resolvePackageFromText(goalOrAppName)?.let { return it }
        val map = getOrRefreshLauncherMap()
        val lower = goalOrAppName.trim().lowercase()
        if (lower.isBlank()) return null

        // Exact substring match first
        map.entries.firstOrNull { (label, _) ->
            label.length >= 3 && Regex("""\b${Regex.escape(label)}\b""").containsMatchIn(lower)
        }?.let { return it.value }

        // Token-based fuzzy match (handles slight typos / prefixes)
        val tokens = lower.split(Regex("""[^a-z0-9]+""")).filter { it.length >= 4 }
        for (token in tokens) {
            map.entries.firstOrNull { (label, _) ->
                label.startsWith(token) || token.startsWith(label) && label.length >= 4
            }?.let { return it.value }
        }
        return null
    }

    /**
     * Non-terminal Tier 0 head-start: jumps directly to a deep-linked screen (e.g. YouTube
     * search results) for multi-step goals so the AI loop starts partway through the flow.
     */
    fun tryHeadStart(goal: String): Tier0ActionOutcome? {
        val trimmed = goal.trim()
        val blocked = configSource.currentConfig().protectedAppPackages
        YOUTUBE_MULTISTEP_SEARCH_REGEX.find(trimmed)?.let { match ->
            val query = match.groupValues[1].trim().trim('"', '\'', ' ', ',', '.')
            if (query.length >= 2 &&
                !hardBlockGuard.evaluate("com.google.android.youtube", userBlockedPackages = blocked).isBlocked &&
                intentExecutor.searchYouTube(query)
            ) {
                return Tier0ActionOutcome(true, "Opened YouTube search for \"$query\".")
            }
        }
        return null
    }

    suspend fun tryResolve(goal: String): Tier0ActionOutcome? {
        val trimmed = goal.trim()
        val lower = trimmed.lowercase()
        val blocked = configSource.currentConfig().protectedAppPackages

        // 1. Direct WhatsApp RemoteInput reply for cached VIP notification
        VIP_REPLY_REGEX.find(trimmed)?.let { match ->
            val senderQuery = match.groupValues[1].trim().lowercase()
            val replyText = match.groupValues[2].trim()
            if (replyText.isNotEmpty() && sendCachedVipReply(senderQuery, replyText)) {
                return Tier0ActionOutcome(true, "Replied to $senderQuery on WhatsApp: \"$replyText\".")
            }
        }

        // 2. Local Downloads/Documents PDF lookup ("find latest pdf", "find invoice pdf in downloads")
        PDF_LOOKUP_REGEX.find(lower)?.let { match ->
            val keyword = match.groupValues[1].trim()
            val normalizedKeyword = if (keyword in setOf("latest", "recent", "newest", "last", "any", "my")) "" else keyword
            val pdf = localFileFinder.findBestPdf(normalizedKeyword)
            if (pdf != null) {
                return Tier0ActionOutcome(true, "Found PDF: ${pdf.displayName}")
            }
        }

        // 3. Direct dial (ACTION_DIAL — safe user-confirmed call)
        DIAL_NUMBER_REGEX.find(trimmed)?.let { match ->
            val rawNum = match.groupValues[1].trim()
            if (rawNum.count { it.isDigit() } >= 7) {
                val ok = intentExecutor.dialNumber(rawNum)
                return if (ok) Tier0ActionOutcome(true, "Opened dialer for $rawNum.")
                else Tier0ActionOutcome(false, "Could not open dialer for $rawNum.")
            }
        }

        // 4. Timer shortcut
        TIMER_REGEX.find(lower)?.let { match ->
            val amount = match.groupValues[1].toIntOrNull() ?: return@let
            val unit = match.groupValues[2]
            val seconds = when {
                unit.startsWith("h") -> amount * 3600
                unit.startsWith("m") -> amount * 60
                else -> amount
            }
            if (seconds in 1..(24 * 3600)) {
                val ok = intentExecutor.setTimer(seconds, "Timer")
                if (ok) return Tier0ActionOutcome(true, "Set timer for $amount $unit.")
            }
        }

        // 5. Alarm shortcut
        ALARM_REGEX.find(lower)?.let { match ->
            var hour = match.groupValues[1].toIntOrNull() ?: return@let
            val minute = match.groupValues[2].toIntOrNull() ?: 0
            val ampm = match.groupValues[3]
            if (ampm == "pm" && hour in 1..11) hour += 12
            if (ampm == "am" && hour == 12) hour = 0
            if (hour in 0..23 && minute in 0..59) {
                val ok = intentExecutor.setAlarm(hour, minute, "Alarm")
                if (ok) {
                    val fmt = String.format(
                        "%d:%02d%s",
                        if (hour % 12 == 0) 12 else hour % 12,
                        minute,
                        if (hour >= 12) " PM" else " AM",
                    )
                    return Tier0ActionOutcome(true, "Set alarm for $fmt.")
                }
            }
        }

        // 6. Direct YouTube search
        YOUTUBE_SEARCH_REGEX.find(trimmed)?.let { match ->
            val query = match.groupValues[1].trim().trimEnd('.', '?', '!')
            if (query.length >= 2 && !hardBlockGuard.evaluate("com.google.android.youtube", userBlockedPackages = blocked).isBlocked) {
                if (intentExecutor.searchYouTube(query)) {
                    return Tier0ActionOutcome(true, "Searched YouTube for \"$query\".")
                }
            }
        }

        // 7. Maps directions / nearby search (also catches "start a direction for X", "directions for X", "take me to X")
        MAPS_NAV_REGEX.find(trimmed)?.let { match ->
            val query = match.groupValues[1].trim().trimEnd('.', '?', '!')
            if (query.length >= 2 && !hardBlockGuard.evaluate("com.google.android.apps.maps", userBlockedPackages = blocked).isBlocked) {
                if (intentExecutor.openMapsSearch(query, navigate = true)) {
                    return Tier0ActionOutcome(true, "Opened directions to $query in Maps.")
                }
            }
        }
        MAPS_NEARBY_REGEX.find(trimmed)?.let { match ->
            val query = match.groupValues[1].trim().trimEnd('.', '?', '!')
            if (query.length >= 2 && !hardBlockGuard.evaluate("com.google.android.apps.maps", userBlockedPackages = blocked).isBlocked) {
                if (intentExecutor.openMapsSearch(query, navigate = false)) {
                    return Tier0ActionOutcome(true, "Searched Maps for $query.")
                }
            }
        }

        // 8. System Settings deep links
        SETTINGS_SHORTCUT_REGEX.find(lower)?.let { match ->
            val target = match.groupValues[1].trim()
            if (target in SUPPORTED_SETTINGS_TARGETS && intentExecutor.openSettingsScreen(target)) {
                return Tier0ActionOutcome(true, "Opened $target settings.")
            }
        }

        return null
    }

    /**
     * Non-terminal Tier 0 head-start: jumps directly to a deep-linked screen (e.g. YouTube
     * search results) for multi-step goals so the AI loop starts partway through the flow.
     */
    fun tryHeadStart(goal: String): Tier0ActionOutcome? {
        val trimmed = goal.trim()
        val blocked = configSource.currentConfig().protectedAppPackages
        YOUTUBE_MULTISTEP_SEARCH_REGEX.find(trimmed)?.let { match ->
            val query = match.groupValues[1].trim().trim('"', '\'', ' ', ',', '.')
            if (query.length >= 2 &&
                !hardBlockGuard.evaluate("com.google.android.youtube", userBlockedPackages = blocked).isBlocked &&
                intentExecutor.searchYouTube(query)
            ) {
                return Tier0ActionOutcome(true, "Opened YouTube search for \"$query\".")
            }
        }
        return null
    }

    private fun sendCachedVipReply(senderQuery: String, replyText: String): Boolean {
        val now = System.currentTimeMillis()
        val entry = vipReplyActions.values.firstOrNull { cached ->
            now - cached.postedAtMs <= REPLY_TTL_MS &&
                (cached.sender.lowercase() == senderQuery || cached.sender.lowercase().contains(senderQuery))
        } ?: return false

        val remoteInputs = entry.action.remoteInputs ?: return false
        val replyIntent = Intent()
        val results = Bundle()
        for (input in remoteInputs) {
            results.putCharSequence(input.resultKey, replyText)
        }
        RemoteInput.addResultsToIntent(remoteInputs, replyIntent, results)
        return runCatching {
            entry.action.actionIntent.send(context, 0, replyIntent)
            true
        }.getOrDefault(false)
    }

    private fun getOrRefreshLauncherMap(): Map<String, String> {
        val now = System.currentTimeMillis()
        if (cachedLauncherMap.isNotEmpty() && now - lastLauncherCacheMs < LAUNCHER_CACHE_TTL_MS) {
            return cachedLauncherMap
        }
        val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = runCatching { context.packageManager.queryIntentActivities(mainIntent, 0) }.getOrDefault(emptyList())
        val map = linkedMapOf<String, String>()
        for (resolveInfo in activities) {
            val label = resolveInfo.loadLabel(context.packageManager)?.toString()?.trim()?.lowercase().orEmpty()
            val pkg = resolveInfo.activityInfo?.packageName.orEmpty()
            if (label.length >= 2 && pkg.isNotBlank()) {
                map[label] = pkg
            }
        }
        cachedLauncherMap = map
        lastLauncherCacheMs = now
        return map
    }

    companion object {
        private const val LAUNCHER_CACHE_TTL_MS = 10 * 60 * 1000L
        private const val REPLY_TTL_MS = 30 * 60 * 1000L

        private val VIP_REPLY_REGEX = Regex("""^reply\s+to\s+([a-z0-9\s]{2,28})\s*(?:on\s+whatsapp)?\s*[:\-]\s*(.+)$""", RegexOption.IGNORE_CASE)
        private val PDF_LOOKUP_REGEX = Regex("""^(?:find|locate|look\s+up)\s+(?:the\s+|my\s+)?([a-z0-9\s_-]{0,28}?)\s*pdf(?:\s+in\s+(?:downloads|documents))?$""")
        private val DIAL_NUMBER_REGEX = Regex("""^(?:call|dial|phone)\s+(\+?[0-9][0-9\s\-()]{5,18})$""", RegexOption.IGNORE_CASE)
        private val TIMER_REGEX = Regex("""^(?:set\s+)?(?:a\s+)?timer\s+(?:for\s+)?(\d{1,3})\s*(seconds?|secs?|s|minutes?|mins?|m|hours?|hrs?|h)$""")
        private val ALARM_REGEX = Regex("""^(?:set\s+(?:an\s+)?alarm\s+(?:for|at)|wake\s+me\s+(?:up\s+)?at)\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?$""")
        private val YOUTUBE_SEARCH_REGEX = Regex("""^(?:search|find|play|watch)\s+(?:for\s+)?(.+?)\s+on\s+youtube$""", RegexOption.IGNORE_CASE)
        private val YOUTUBE_MULTISTEP_SEARCH_REGEX = Regex("""open\s+youtube\s*[,;:]?\s*(?:and\s+)?search\s+(?:for\s+)?['"]?([^'",;]+?)['"]?(?:\s*[,;]|\s+and\s+|\s+then\s+)""", RegexOption.IGNORE_CASE)
        private val MAPS_NAV_REGEX = Regex("""^(?:(?:start|get|show|find|give\s+me)\s+(?:a\s+|the\s+)?)?(?:directions?|navigation|navigate|route|take\s+me|guide\s+me)\s+(?:to|for)\s+(.+)$""", RegexOption.IGNORE_CASE)
        private val MAPS_NEARBY_REGEX = Regex("""^(?:find|search)\s+(?:for\s+)?(.+?)\s+(?:nearby|on\s+(?:google\s+)?maps)$""", RegexOption.IGNORE_CASE)
        private val SETTINGS_SHORTCUT_REGEX = Regex("""^(?:open|show|go\s+to)\s+(wifi|wi-fi|bluetooth|display|brightness|dark mode|sound|volume|battery|notifications|storage|apps|accessibility|location|hotspot|airplane|developer options)(?:\s+settings)?$""")
        private val SUPPORTED_SETTINGS_TARGETS = setOf(
            "wifi", "wi-fi", "bluetooth", "display", "brightness", "dark mode",
            "sound", "volume", "battery", "notifications", "storage", "apps",
            "accessibility", "location", "hotspot", "airplane", "developer options",
        )
    }
}
