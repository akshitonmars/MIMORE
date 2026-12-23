package com.mimore.app.tier0

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import com.mimore.app.perception.MimoreAccessibilityService
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class IntentExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val knownPackages = mapOf(
        "zomato" to "com.application.zomato",
        "swiggy" to "in.swiggy.android",
        "whatsapp" to "com.whatsapp",
        "blinkit" to "com.grofers.customerapp",
        "zepto" to "com.zeptoconsumerapp",
        "amazon" to "in.amazon.mShop.android.shopping",
        "flipkart" to "com.flipkart.android",
        "youtube" to "com.google.android.youtube",
        "chrome" to "com.android.chrome",
        "maps" to "com.google.android.apps.maps",
        "gmail" to "com.google.android.gm",
        "settings" to "com.android.settings",
    )

    fun resolvePackageFromText(goalOrAppName: String): String? {
        val lowerGoal = goalOrAppName.trim().lowercase()
        if (listOf(" website", " web site", " homepage", " home page").any { lowerGoal.contains(it) } ||
            Regex("""https?://|\bwww\.[a-z0-9-]+\.[a-z]{2,}""").containsMatchIn(lowerGoal)
        ) return null
        val textLower = goalOrAppName.trim().lowercase()
        if (textLower.isEmpty()) return null

        // Direct package name match
        if (textLower.contains('.') && !textLower.contains(' ')) {
            if (context.packageManager.getLaunchIntentForPackage(goalOrAppName.trim()) != null) {
                return goalOrAppName.trim()
            }
        }

        // 1. Prefer an explicit opening verb ("open YouTube", "launch Keep") so multi-app
        // goals like "Open YouTube ... share on WhatsApp" always launch the SOURCE app first.
        OPEN_APP_LEAD_REGEX.find(textLower)?.let { match ->
            val leadPhrase = match.groupValues[1].trim()
            knownPackages.entries.firstOrNull { (keyword, _) ->
                Regex("""\b${Regex.escape(keyword)}\b""").containsMatchIn(leadPhrase)
            }?.let { return it.value }
        }

        // 2. Otherwise pick the earliest-mentioned known app in the sentence (not map order).
        var bestPkg: String? = null
        var bestPos = Int.MAX_VALUE
        for ((keyword, pkg) in knownPackages) {
            val hit = Regex("""\b${Regex.escape(keyword)}\b""").find(textLower)
            if (hit != null && hit.range.first < bestPos) {
                bestPos = hit.range.first
                bestPkg = pkg
            }
        }
        if (bestPkg != null) return bestPkg

        // 3. Fallback query across installed launcher apps (also earliest match wins)
        val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = context.packageManager.queryIntentActivities(mainIntent, 0)
        var bestLauncherPkg: String? = null
        var bestLauncherPos = Int.MAX_VALUE
        for (resolveInfo in activities) {
            val label = resolveInfo.loadLabel(context.packageManager)?.toString()?.lowercase().orEmpty()
            if (label.length >= 3) {
                val idx = textLower.indexOf(label)
                if (idx >= 0 && idx < bestLauncherPos) {
                    bestLauncherPos = idx
                    bestLauncherPkg = resolveInfo.activityInfo.packageName
                }
            }
        }
        return bestLauncherPkg
    }

    companion object {
        private val OPEN_APP_LEAD_REGEX = Regex(
            """^\s*(?:please\s+)?(?:open|launch|start|go\s+to)\s+([^,.;]+?)(?:,|\s+and\s+|\s+then\s+|\s+to\s+|$)""",
            RegexOption.IGNORE_CASE,
        )
    }

    fun launchApp(appNameOrPackage: String): Boolean {
        val pkg = if (appNameOrPackage.contains('.')) {
            appNameOrPackage.trim()
        } else {
            resolvePackageFromText(appNameOrPackage) ?: return false
        }

        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }

    fun isAppInstalled(appNameOrPackage: String): Boolean {
        val pkg = if (appNameOrPackage.contains('.')) {
            appNameOrPackage.trim()
        } else {
            resolvePackageFromText(appNameOrPackage) ?: return false
        }
        return context.packageManager.getLaunchIntentForPackage(pkg) != null
    }

    fun openPlayStoreForApp(appNameOrPackage: String): Boolean {
        val trimmed = appNameOrPackage.trim()
        val isPackageName = trimmed.contains('.') && !trimmed.contains(' ')
        val marketUri = if (isPackageName) {
            "market://details?id=${Uri.encode(trimmed)}"
        } else {
            "market://search?q=${Uri.encode(trimmed)}"
        }
        val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse(marketUri)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            setPackage("com.android.vending")
        }
        if (runCatching { context.startActivity(marketIntent); true }.getOrDefault(false)) {
            return true
        }
        val genericMarket = Intent(Intent.ACTION_VIEW, Uri.parse(marketUri)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(genericMarket); true }.getOrDefault(false)) {
            return true
        }
        val webUrl = if (isPackageName) {
            "https://play.google.com/store/apps/details?id=${Uri.encode(trimmed)}"
        } else {
            "https://play.google.com/store/search?q=${Uri.encode(trimmed)}&c=apps"
        }
        return openWebsite(webUrl)
    }

    fun openSettingsScreen(target: String): Boolean {
        val action = when (target.trim().lowercase()) {
            "wifi", "wi-fi", "internet" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display", "brightness", "dark mode" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound", "volume" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "notifications" -> Settings.ACTION_APP_NOTIFICATION_SETTINGS
            "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "apps", "applications" -> Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "airplane", "hotspot", "network", "data" -> Settings.ACTION_WIRELESS_SETTINGS
            "developer", "developer options" -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (action == Settings.ACTION_APP_NOTIFICATION_SETTINGS) {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun isAccessibilityServiceEnabledInSettings(): Boolean {
        val expected = ComponentName(context, MimoreAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    fun openWebsite(uriString: String): Boolean {
        val browserSelector = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
        val browserPackage = runCatching {
            context.packageManager.resolveActivity(browserSelector, 0)?.activityInfo?.packageName
                ?: context.packageManager.queryIntentActivities(browserSelector, 0).firstOrNull()?.activityInfo?.packageName
        }.getOrNull()
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            browserPackage?.takeIf { it.isNotBlank() }?.let { setPackage(it) }
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun dialNumber(phoneNumber: String): Boolean {
        val cleaned = phoneNumber.replace(Regex("""[^\d+*#]"""), "")
        if (cleaned.length < 3) return false
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$cleaned")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun setTimer(seconds: Int, label: String = "Timer"): Boolean {
        if (seconds <= 0) return false
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun setAlarm(hour24: Int, minute: Int, label: String = "Alarm"): Boolean {
        if (hour24 !in 0..23 || minute !in 0..59) return false
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour24)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, label)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun searchYouTube(query: String): Boolean {
        val encoded = Uri.encode(query.trim())
        if (encoded.isBlank()) return false
        val url = "https://www.youtube.com/results?search_query=$encoded"
        val ytIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            setPackage("com.google.android.youtube")
        }
        if (runCatching { context.startActivity(ytIntent); true }.getOrDefault(false)) {
            return true
        }
        return openWebsite(url)
    }

    fun openMapsSearch(query: String, navigate: Boolean = false): Boolean {
        val encoded = Uri.encode(query.trim())
        if (encoded.isBlank()) return false
        val uri = if (navigate) "google.navigation:q=$encoded" else "geo:0,0?q=$encoded"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            setPackage("com.google.android.apps.maps")
        }
        if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) {
            return true
        }
        val fallback = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(fallback); true }.getOrDefault(false)
    }

    fun openDeepLink(uriString: String, targetPackage: String? = null): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            targetPackage?.takeIf { it.isNotBlank() }?.let(::setPackage)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun buildSharePdfIntent(
        pdfUri: Uri,
        targetPackage: String? = "com.whatsapp",
        caption: String? = null,
    ): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, pdfUri)
            if (!caption.isNullOrBlank()) {
                putExtra(Intent.EXTRA_TEXT, caption)
            }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
        }
    }

    fun launchSharePdf(
        pdfUri: Uri,
        targetPackage: String? = "com.whatsapp",
        caption: String? = null,
    ): Boolean {
        val targeted = buildSharePdfIntent(pdfUri, targetPackage, caption)
        val directSuccess = runCatching {
            context.startActivity(targeted)
            true
        }.getOrDefault(false)
        if (directSuccess) return true

        val chooser = Intent.createChooser(buildSharePdfIntent(pdfUri, null, caption), "Send PDF").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }
}
