package com.mimore.app.data.auth

import java.net.URI

/**
 * Pure Kotlin helpers for normalizing avatar URLs and computing monochrome monograms.
 * Zero Android framework dependency so it is cleanly unit-testable on the JVM.
 */
object AvatarUtils {

    private val ALLOWED_SCHEMES = setOf("http", "https", "content", "file")

    fun normalizePhotoUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (trimmed.equals("null", ignoreCase = true) || trimmed.equals("undefined", ignoreCase = true)) {
            return null
        }
        val scheme = trimmed.substringBefore(':', missingDelimiterValue = "").lowercase()
        if (scheme !in ALLOWED_SCHEMES) return null
        if (scheme == "http" || scheme == "https") {
            val host = runCatching { URI(trimmed).host }.getOrNull()
            if (host.isNullOrBlank()) return null
        } else if (trimmed.length <= scheme.length + 3) {
            return null
        }
        return trimmed
    }

    /**
     * Returns a single uppercase monogram letter: first letter/digit of displayName,
     * falling back to email, or null when neither contains a usable character (render person icon).
     */
    fun computeMonogram(displayName: String?, email: String?): String? {
        val nameChar = displayName
            ?.trim()
            ?.firstOrNull { it.isLetterOrDigit() }
        if (nameChar != null) return nameChar.uppercaseChar().toString()

        val emailLocal = email?.trim()?.substringBefore('@').orEmpty()
        val emailChar = emailLocal.firstOrNull { it.isLetterOrDigit() }
        if (emailChar != null) return emailChar.uppercaseChar().toString()

        return null
    }

    fun isLocalDeviceUri(raw: String?): Boolean {
        val normalized = normalizePhotoUrl(raw) ?: return false
        return normalized.startsWith("content://", ignoreCase = true) ||
            normalized.startsWith("file://", ignoreCase = true)
    }

    fun sanitizePathSegment(raw: String?): String {
        val cleaned = raw?.trim().orEmpty().replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return cleaned.take(64).ifBlank { "local_guest" }
    }
}
