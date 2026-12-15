package com.mimore.app.tier0

import com.mimore.app.data.db.VipRuleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class VipRuleMatcherTest {

    private val matcher = VipRuleMatcher()

    @Test
    fun `matches whatsapp VIP sender and extracts ticket keyword`() {
        val rules = listOf(
            VipRuleEntity(
                id = 1L,
                senderPattern = "Mom",
                packageFilter = "com.whatsapp",
                triggerKeyword = "ticket",
                quickReplyTemplate = "Okay, finding it",
            ),
        )

        val match = matcher.findMatch(
            rules = rules,
            packageName = "com.whatsapp",
            sender = "Mom ❤️",
            messageText = "Send me the train tickets pdf",
        )

        assertNotNull(match)
        assertEquals("Okay, finding it", match!!.rule.quickReplyTemplate)
        assertEquals("train tickets", match.extractedFileKeyword)
    }

    @Test
    fun `ignores disabled rules and non-matching packages`() {
        val rules = listOf(
            VipRuleEntity(
                id = 1L,
                senderPattern = "Mom",
                packageFilter = "com.whatsapp",
                triggerKeyword = "ticket",
                enabled = false,
            ),
            VipRuleEntity(
                id = 2L,
                senderPattern = "Boss",
                packageFilter = "com.slack",
                triggerKeyword = "invoice",
                enabled = true,
            ),
        )

        assertNull(matcher.findMatch(rules, "com.whatsapp", "Mom", "Send me the tickets pdf"))
        assertNull(matcher.findMatch(rules, "com.whatsapp", "Boss", "Send invoice"))
    }
}
