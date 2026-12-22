package com.mimore.app.tier0

import com.mimore.app.brain.Tier0ActionOutcome
import com.mimore.app.brain.Tier0Gateway
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.perception.HardBlockGuard
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultTier0Gateway @Inject constructor(
    private val intentExecutor: IntentExecutor,
    private val localFileFinder: LocalFileFinder,
    private val hardBlockGuard: HardBlockGuard,
    private val configSource: BackendConfigSource,
) : Tier0Gateway {

    override fun resolvePackageHint(goalOrAppName: String): String? {
        return intentExecutor.resolvePackageFromText(goalOrAppName)
    }

    override fun isAccessibilitySettingEnabled(): Boolean {
        return intentExecutor.isAccessibilityServiceEnabledInSettings()
    }

    override suspend fun openWebsite(url: String): Tier0ActionOutcome {
        val ok = intentExecutor.openWebsite(url)
        return if (ok) Tier0ActionOutcome(true, "Opened $url through the system web handler")
        else Tier0ActionOutcome(false, "Could not open website '$url'")
    }

    override suspend fun launchApp(appNameOrPackage: String): Tier0ActionOutcome {
        val resolvedPkg = if (appNameOrPackage.contains('.') && !appNameOrPackage.contains(' ')) {
            appNameOrPackage.trim()
        } else {
            intentExecutor.resolvePackageFromText(appNameOrPackage)
        }
        if (!resolvedPkg.isNullOrBlank()) {
            val block = hardBlockGuard.evaluate(
                packageName = resolvedPkg,
                userBlockedPackages = configSource.currentConfig().protectedAppPackages,
            )
            if (block.isBlocked) {
                return Tier0ActionOutcome(
                    success = false,
                    detail = "${block.reason ?: HardBlockGuard.PAUSED_MESSAGE}: $resolvedPkg is blocked in Privacy settings.",
                )
            }
        }
        val ok = intentExecutor.launchApp(resolvedPkg ?: appNameOrPackage)
        return if (ok) {
            Tier0ActionOutcome(true, "Launched ${resolvedPkg ?: appNameOrPackage}")
        } else {
            Tier0ActionOutcome(false, "Could not launch '$appNameOrPackage'")
        }
    }

    override suspend fun openSettings(target: String): Tier0ActionOutcome {
        val ok = intentExecutor.openSettingsScreen(target)
        return if (ok) {
            Tier0ActionOutcome(true, "Opened $target settings")
        } else {
            Tier0ActionOutcome(false, "Could not open '$target' settings")
        }
    }

    override suspend fun shareLocalFile(
        keywordOrPath: String,
        targetPackage: String?,
        caption: String?,
    ): Tier0ActionOutcome {
        val pkg = targetPackage ?: "com.whatsapp"
        val block = hardBlockGuard.evaluate(
            packageName = pkg,
            userBlockedPackages = configSource.currentConfig().protectedAppPackages,
        )
        if (block.isBlocked) {
            return Tier0ActionOutcome(false, "${block.reason ?: HardBlockGuard.PAUSED_MESSAGE}: $pkg is blocked in Privacy settings.")
        }
        val pdf = localFileFinder.findBestPdf(keywordOrPath)
            ?: return Tier0ActionOutcome(false, "No local PDF matched '$keywordOrPath'")
        val shared = intentExecutor.launchSharePdf(
            pdfUri = pdf.uri,
            targetPackage = pkg,
            caption = caption,
        )
        return if (shared) {
            Tier0ActionOutcome(true, "Launched share intent for ${pdf.displayName}")
        } else {
            Tier0ActionOutcome(false, "Failed to share ${pdf.displayName}")
        }
    }

    override suspend fun tryNativeShortcut(goal: String): Tier0ActionOutcome? {
        val trimmed = goal.trim()
        val lower = trimmed.lowercase()
        val blocked = configSource.currentConfig().protectedAppPackages

        // 1. Direct dial by phone number (safe ACTION_DIAL, user confirms call)
        DIAL_NUMBER_REGEX.find(trimmed)?.let { match ->
            val rawNum = match.groupValues[1].trim()
            if (rawNum.count { it.isDigit() } >= 7) {
                val ok = intentExecutor.dialNumber(rawNum)
                return if (ok) Tier0ActionOutcome(true, "Opened dialer for $rawNum.")
                else Tier0ActionOutcome(false, "Could not open dialer for $rawNum.")
            }
        }

        // 2. Timer shortcut ("set timer for 5 minutes", "timer 30 sec")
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
                return if (ok) Tier0ActionOutcome(true, "Set timer for $amount $unit.")
                else null
            }
        }

        // 3. Alarm shortcut ("set alarm for 7:30 am", "wake me up at 6 am")
        ALARM_REGEX.find(lower)?.let { match ->
            var hour = match.groupValues[1].toIntOrNull() ?: return@let
            val minute = match.groupValues[2].toIntOrNull() ?: 0
            val ampm = match.groupValues[3]
            if (ampm == "pm" && hour in 1..11) hour += 12
            if (ampm == "am" && hour == 12) hour = 0
            if (hour in 0..23 && minute in 0..59) {
                val ok = intentExecutor.setAlarm(hour, minute, "Alarm")
                val fmt = String.format("%d:%02d%s", if (hour % 12 == 0) 12 else hour % 12, minute, if (hour >= 12) " PM" else " AM")
                return if (ok) Tier0ActionOutcome(true, "Set alarm for $fmt.")
                else null
            }
        }

        // 4. Direct YouTube search ("search X on youtube")
        YOUTUBE_SEARCH_REGEX.find(trimmed)?.let { match ->
            val query = match.groupValues[1].trim().trimEnd('.', '?', '!')
            if (query.length >= 2 && !hardBlockGuard.evaluate("com.google.android.youtube", userBlockedPackages = blocked).isBlocked) {
                val ok = intentExecutor.searchYouTube(query)
                if (ok) return Tier0ActionOutcome(true, "Searched YouTube for \"$query\".")
            }
        }

        // 5. Maps directions or nearby search
        MAPS_NAV_REGEX.find(trimmed)?.let { match ->
            val query = match.groupValues[1].trim().trimEnd('.', '?', '!')
            if (query.length >= 2 && !hardBlockGuard.evaluate("com.google.android.apps.maps", userBlockedPackages = blocked).isBlocked) {
                val ok = intentExecutor.openMapsSearch(query, navigate = true)
                if (ok) return Tier0ActionOutcome(true, "Opened directions to $query in Maps.")
            }
        }
        MAPS_NEARBY_REGEX.find(trimmed)?.let { match ->
            val query = match.groupValues[1].trim().trimEnd('.', '?', '!')
            if (query.length >= 2 && !hardBlockGuard.evaluate("com.google.android.apps.maps", userBlockedPackages = blocked).isBlocked) {
                val ok = intentExecutor.openMapsSearch(query, navigate = false)
                if (ok) return Tier0ActionOutcome(true, "Searched Maps for $query.")
            }
        }

        // 6. Simple settings page ("open wifi settings", "open bluetooth", "open dark mode")
        SETTINGS_SHORTCUT_REGEX.find(lower)?.let { match ->
            val target = match.groupValues[1].trim()
            if (target in SUPPORTED_SETTINGS_TARGETS) {
                val ok = intentExecutor.openSettingsScreen(target)
                if (ok) return Tier0ActionOutcome(true, "Opened $target settings.")
            }
        }

        return null
    }

    companion object {
        private val DIAL_NUMBER_REGEX = Regex("""^(?:call|dial|phone)\s+(\+?[0-9][0-9\s\-()]{5,18})$""", RegexOption.IGNORE_CASE)
        private val TIMER_REGEX = Regex("""^(?:set\s+)?(?:a\s+)?timer\s+(?:for\s+)?(\d{1,3})\s*(seconds?|secs?|s|minutes?|mins?|m|hours?|hrs?|h)$""")
        private val ALARM_REGEX = Regex("""^(?:set\s+(?:an\s+)?alarm\s+(?:for|at)|wake\s+me\s+(?:up\s+)?at)\s+(\d{1,2})(?::(\d{2}))?\s*(am|pm)?$""")
        private val YOUTUBE_SEARCH_REGEX = Regex("""^(?:search|find|play|watch)\s+(?:for\s+)?(.+?)\s+on\s+youtube$""", RegexOption.IGNORE_CASE)
        private val MAPS_NAV_REGEX = Regex("""^(?:directions|navigate)\s+to\s+(.+)$""", RegexOption.IGNORE_CASE)
        private val MAPS_NEARBY_REGEX = Regex("""^(?:find|search)\s+(?:for\s+)?(.+?)\s+(?:nearby|on\s+(?:google\s+)?maps)$""", RegexOption.IGNORE_CASE)
        private val SETTINGS_SHORTCUT_REGEX = Regex("""^(?:open|show|go\s+to)\s+(wifi|wi-fi|bluetooth|display|brightness|dark mode|sound|volume|battery|notifications|storage|apps|accessibility|location|hotspot|airplane|developer options)(?:\s+settings)?$""")
        private val SUPPORTED_SETTINGS_TARGETS = setOf(
            "wifi", "wi-fi", "bluetooth", "display", "brightness", "dark mode",
            "sound", "volume", "battery", "notifications", "storage", "apps",
            "accessibility", "location", "hotspot", "airplane", "developer options",
        )
    }
}
