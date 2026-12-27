package com.mimore.app.security

import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ephemeral, task-scoped in-memory PII placeholder vault.
 * Scrubs raw Indian mobile numbers (and email addresses) from goals before anything reaches
 * /backend, logs, telemetry, or HTML traces, and resolves placeholders strictly on-device
 * right inside ActionExecutor / deep-link execution. Cleared immediately when the task ends.
 */
@Singleton
class LocalSecretVault @Inject constructor() {
    private val activeSecrets = LinkedHashMap<String, String>()

    @Synchronized
    fun clear() {
        activeSecrets.clear()
    }

    @Synchronized
    fun tokenizeAndStore(rawGoal: String): String {
        if (rawGoal.isBlank()) return rawGoal
        var result = rawGoal
        var phoneIdx = 1
        var emailIdx = 1

        result = INDIAN_PHONE_REGEX.replace(result) { match ->
            val raw = match.value
            val existing = activeSecrets.entries.firstOrNull { it.value == raw }?.key
            if (existing != null) {
                existing
            } else {
                val token = "{{USER_PHONE_${phoneIdx++}}}"
                activeSecrets[token] = raw
                token
            }
        }

        result = EMAIL_REGEX.replace(result) { match ->
            val raw = match.value
            val existing = activeSecrets.entries.firstOrNull { it.value == raw }?.key
            if (existing != null) {
                existing
            } else {
                val token = "{{USER_EMAIL_${emailIdx++}}}"
                activeSecrets[token] = raw
                token
            }
        }

        return result
    }

    @Synchronized
    fun resolveForLocalExecution(input: String): String {
        if (activeSecrets.isEmpty() || !input.contains("{{USER_")) return input
        var out = input
        for ((token, secret) in activeSecrets) {
            out = out.replace(token, secret)
        }
        return out
    }

    @Synchronized
    fun maskSecretsInText(input: String): String {
        if (activeSecrets.isEmpty() || input.isBlank()) return input
        var out = input
        for ((token, secret) in activeSecrets) {
            out = out.replace(secret, token)
        }
        return out
    }

    @Synchronized
    fun hasSecrets(): Boolean = activeSecrets.isNotEmpty()

    companion object {
        private val INDIAN_PHONE_REGEX = Regex("""(?<!\d)[6-9]\d{9}(?!\d)""")
        private val EMAIL_REGEX = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    }
}
