package com.mimore.app.reflex

import com.mimore.app.perception.HardBlockGuard
import com.mimore.app.perception.PrunedScreen
import com.mimore.app.perception.PrunedUiNode
import javax.inject.Inject
import javax.inject.Singleton

data class ReflexTap(
    val node: PrunedUiNode,
    val logMessage: String,
    val reason: String,
)

/**
 * Zero-LLM deterministic dialog & permission controller reflex (<50ms, 0 API calls).
 * Strictly refuses destructive/financial/storage-all-files actions and banking/UPI packages.
 */
@Singleton
class DialogReflex @Inject constructor(
    private val hardBlockGuard: HardBlockGuard,
) {
    fun evaluate(
        screen: PrunedScreen,
        goal: String,
        userBlockedPackages: Set<String> = emptySet(),
    ): ReflexTap? {
        if (hardBlockGuard.evaluate(screen.packageName, userBlockedPackages = userBlockedPackages).isBlocked) {
            return null
        }
        val pkgLower = screen.packageName.lowercase()
        val clickable = screen.nodes.filter { it.clickable && it.enabled }
        if (clickable.isEmpty()) return null

        // 1. Standard runtime permission modals (never "Allow all files" / "All the time").
        if (pkgLower in PERMISSION_CONTROLLER_PACKAGES) {
            val preferredLabels = listOf(
                "while using the app",
                "only this time",
                "allow",
            )
            for (target in preferredLabels) {
                val match = clickable.firstOrNull { node ->
                    val label = normalizedLabel(node)
                    label == target && !isUnsafeButton(label)
                }
                if (match != null) {
                    return ReflexTap(
                        node = match,
                        logMessage = "[REFLEX] Granted runtime permission (${match.text ?: match.desc})",
                        reason = "Auto-handled standard Android runtime permission dialog",
                    )
                }
            }
            return null
        }

        // 2. Non-destructive promo / rating / nudge modal dismissal.
        if (GOAL_WANTS_ENGAGEMENT_REGEX.containsMatchIn(goal)) {
            return null
        }
        val dismissMatch = clickable.firstOrNull { node ->
            val label = normalizedLabel(node)
            label in SAFE_DISMISS_LABELS && !isUnsafeButton(label)
        }
        if (dismissMatch != null) {
            return ReflexTap(
                node = dismissMatch,
                logMessage = "[REFLEX] Dismissed modal",
                reason = "Dismissed safe non-destructive overlay (${dismissMatch.text ?: dismissMatch.desc})",
            )
        }
        return null
    }

    private fun normalizedLabel(node: PrunedUiNode): String =
        (node.text?.takeIf { it.isNotBlank() } ?: node.desc.orEmpty()).trim().lowercase()

    private fun isUnsafeButton(label: String): Boolean {
        if (label.isBlank()) return true
        return UNSAFE_BUTTON_KEYWORDS.any { kw ->
            Regex("""\b${Regex.escape(kw)}\b""").containsMatchIn(label)
        }
    }

    companion object {
        private val PERMISSION_CONTROLLER_PACKAGES = setOf(
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.samsung.android.permissioncontroller",
            "com.miui.securitycenter",
            "com.coloros.securitypermission",
            "com.vivo.permissionmanager",
            "com.oplus.securitypermission",
        )

        private val SAFE_DISMISS_LABELS = setOf(
            "not now",
            "maybe later",
            "skip for now",
            "no thanks",
            "skip",
            "dismiss",
        )

        private val UNSAFE_BUTTON_KEYWORDS = listOf(
            "confirm",
            "pay",
            "buy",
            "order",
            "send",
            "delete",
            "remove",
            "uninstall",
            "allow all files",
            "all files access",
            "all the time",
            "manage all files",
        )

        private val GOAL_WANTS_ENGAGEMENT_REGEX = Regex(
            """\b(rate|review|subscribe|membership|upgrade|premium|pro plan|trial)\b""",
            RegexOption.IGNORE_CASE,
        )
    }
}
