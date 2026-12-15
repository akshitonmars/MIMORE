package com.mimore.app.tier0

import com.mimore.app.data.db.VipRuleEntity
import javax.inject.Inject
import javax.inject.Singleton

data class VipMatchResult(
    val rule: VipRuleEntity,
    val extractedFileKeyword: String,
)

@Singleton
class VipRuleMatcher @Inject constructor() {

    fun findMatch(
        rules: List<VipRuleEntity>,
        packageName: String,
        sender: String,
        messageText: String,
    ): VipMatchResult? {
        if (sender.isBlank() || messageText.isBlank()) return null

        val senderLower = sender.trim().lowercase()
        val msgLower = messageText.trim().lowercase()

        for (rule in rules) {
            if (!rule.enabled) continue

            val pkgMatches = rule.packageFilter == "*" ||
                rule.packageFilter.equals(packageName, ignoreCase = true)
            if (!pkgMatches) continue

            val senderPatternLower = rule.senderPattern.trim().lowercase()
            if (senderPatternLower.isEmpty() || !senderLower.contains(senderPatternLower)) continue

            val triggerLower = rule.triggerKeyword.trim().lowercase()
            if (triggerLower.isNotEmpty() && !msgLower.contains(triggerLower)) continue

            val fileKeyword = rule.fileKeyword.trim().ifEmpty {
                extractFileKeyword(messageText, rule.triggerKeyword)
            }
            return VipMatchResult(rule = rule, extractedFileKeyword = fileKeyword)
        }
        return null
    }

    private fun extractFileKeyword(message: String, fallbackTrigger: String): String {
        val cleaned = message.lowercase()
            .replace(Regex("""\b(send|share|find|give|me|my|the|please|pls|pdf|file|document)\b"""), " ")
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .trim()
        return cleaned.ifEmpty { fallbackTrigger }
    }
}
