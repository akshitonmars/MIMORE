package com.mimore.app.overlay

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resolves Android package names to clean human-readable display labels (cached)
 * and formats HUD step titles without leaking raw/truncated package identifiers
 * like "Zeptoconsumera" or "Systemui".
 */
@Singleton
class AppLabelResolver @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val cache = ConcurrentHashMap<String, String>()

    fun resolve(packageName: String): String {
        val raw = packageName.trim()
        if (raw.isEmpty()) return "Phone"

        cache[raw]?.let { return it }

        val resolved = resolveUncached(raw)
        cache[raw] = resolved
        return resolved
    }

    private fun resolveUncached(pkg: String): String {
        val lower = pkg.lowercase()
        EXPLICIT_LABELS[lower]?.let { return it }

        if (isHomeOrSystemPackage(lower)) return "Home"

        // Ask Android PackageManager for the true user-visible app label first.
        val pmLabel = runCatching {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(info)?.toString()?.trim()
        }.getOrNull()

        if (!pmLabel.isNullOrBlank() && !pmLabel.equals(pkg, ignoreCase = true)) {
            return pmLabel
        }

        return fallbackHumanLabel(pkg)
    }

    companion object {
        private val EXPLICIT_LABELS = mapOf(
            "com.android.systemui" to "Home",
            "com.mimore.app" to "Mimore",
            "com.zeptoconsumerapp" to "Zepto",
            "com.grofers.customerapp" to "Blinkit",
            "com.application.zomato" to "Zomato",
            "in.swiggy.android" to "Swiggy",
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp Business",
            "com.instagram.android" to "Instagram",
            "com.google.android.youtube" to "YouTube",
            "com.google.android.apps.maps" to "Maps",
            "com.google.android.gm" to "Gmail",
            "com.google.android.keep" to "Keep",
            "com.android.chrome" to "Chrome",
            "com.android.vending" to "Play Store",
            "com.android.settings" to "Settings",
            "org.telegram.messenger" to "Telegram",
            "com.reddit.frontpage" to "Reddit",
            "in.amazon.mShop.android.shopping".lowercase() to "Amazon",
            "com.flipkart.android" to "Flipkart",
            "com.ubercab" to "Uber",
            "com.spotify.music" to "Spotify",
        )

        private val LAUNCHER_MARKERS = listOf(
            "nexuslauncher",
            "quickstep",
            "trebuchet",
            "miui.home",
            "sec.android.app.launcher",
            "oneplus.launcher",
            "oppo.launcher",
            "bbk.launcher",
            "launcher",
        )

        private val MANGLED_TOKEN_REPLACEMENTS = listOf(
            Regex("""\bzeptoconsumera[a-z]*\b""", RegexOption.IGNORE_CASE) to "Zepto",
            Regex("""\bgrofers\.?customerapp\b""", RegexOption.IGNORE_CASE) to "Blinkit",
            Regex("""\bsystemui\b""", RegexOption.IGNORE_CASE) to "Home",
            Regex("""\bnexuslauncher\b""", RegexOption.IGNORE_CASE) to "Home",
            Regex("""\bandroid\.vending\b""", RegexOption.IGNORE_CASE) to "Play Store",
            Regex("""\bcustomerapp\b""", RegexOption.IGNORE_CASE) to "",
        )

        fun isHomeOrSystemPackage(lowerPkg: String): Boolean {
            return lowerPkg == "com.android.systemui" || LAUNCHER_MARKERS.any { lowerPkg.contains(it) }
        }

        /**
         * Pure-Kotlin resolver safe for JVM unit tests (no Android Context required).
         */
        fun fallbackHumanLabel(packageName: String): String {
            val raw = packageName.trim()
            if (raw.isEmpty()) return "Phone"
            val lower = raw.lowercase()
            EXPLICIT_LABELS[lower]?.let { return it }
            if (isHomeOrSystemPackage(lower)) return "Home"
            val tail = raw.substringAfterLast('.')
                .replace(Regex("""(consumer|customer|android)?app$""", RegexOption.IGNORE_CASE), "")
                .replace('_', ' ')
                .replace('-', ' ')
                .trim()
            val cleaned = tail.ifBlank { raw.substringAfterLast('.') }
            return cleaned.replaceFirstChar { it.uppercase() }
        }

        fun sanitizeLabelText(input: String): String {
            var out = input.trim()
            for ((pattern, replacement) in MANGLED_TOKEN_REPLACEMENTS) {
                out = pattern.replace(out, replacement)
            }
            return out.replace(Regex("""\s{2,}"""), " ").trim()
        }

        fun formatStepTitle(
            actionType: String,
            appLabel: String,
            targetText: String? = null,
            queryText: String? = null,
        ): String {
            val safeApp = sanitizeLabelText(appLabel).ifBlank { "Phone" }
            val cleanQuery = queryText?.trim()?.take(24).orEmpty()
            val cleanTarget = targetText?.trim()?.let(::sanitizeLabelText)?.take(22).orEmpty()
            return when (actionType.trim().uppercase()) {
                "OPEN_APP" -> {
                    val dest = cleanTarget.ifBlank { safeApp }
                    "Opening $dest"
                }
                "TYPE" -> if (cleanQuery.isNotBlank()) {
                    "Searching '$cleanQuery' in $safeApp"
                } else {
                    "Typing in $safeApp"
                }
                "TAP" -> if (cleanTarget.isNotBlank()) {
                    "Tapping $cleanTarget in $safeApp"
                } else {
                    "Tapping in $safeApp"
                }
                "SCROLL" -> "Browsing $safeApp"
                "BACK" -> "Going back in $safeApp"
                "HOME" -> "Going Home"
                "WAIT" -> "Checking $safeApp"
                "DEEP_LINK" -> "Opening $safeApp"
                "SHARE_FILE" -> "Sharing in $safeApp"
                "OPEN_SETTINGS" -> "Opening Settings"
                "DONE" -> "Done"
                else -> "Working in $safeApp"
            }
        }
    }
}
