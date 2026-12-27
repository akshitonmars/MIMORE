package com.mimore.app.data.db

import com.mimore.app.brain.CapturedMemoryCandidate
import com.mimore.app.brain.LibrarySink
import com.mimore.app.brain.SummaryCard
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.perception.PiiRedactor
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomLibrarySink @Inject constructor(
    private val libraryDao: LibraryDao,
    private val configSource: BackendConfigSource,
    private val piiRedactor: PiiRedactor,
    private val sessionManager: SessionManager,
) : LibrarySink {

    override suspend fun saveCapturedItems(
        goal: String,
        items: List<CapturedMemoryCandidate>,
        summaryCards: List<SummaryCard>,
    ): Int {
        val prefs = configSource.currentConfig()
        if (!prefs.allowLibraryCapture) return 0
        val ownerUid = sessionManager.currentOwnerUidOrGuest()

        val entities = mutableListOf<LibraryItemEntity>()

        if (prefs.allowCaptureFacts) {
            for (item in items) {
                val title = piiRedactor.redactText(item.title.trim())
                val content = piiRedactor.redactText(item.content.trim())
                if (title.isBlank() || content.length < 16) continue
                if (isMundaneChatter(title, content) || containsRedactedSecretMarker(content)) continue
                val cleanCategory = normalizeCategory(item.category, goal, "$title $content")
                entities += LibraryItemEntity(
                    ownerUid = ownerUid,
                    title = title,
                    content = content,
                    category = cleanCategory,
                    sourceApp = item.sourceApp.trim(),
                    promptGoal = piiRedactor.redactText(goal),
                )
            }
        }

        if (prefs.allowCaptureComparisons && entities.isEmpty() && summaryCards.isNotEmpty()) {
            val formatted = summaryCards.joinToString("\n") { card ->
                listOf(card.title, card.subtitle, card.meta)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
            }.let(piiRedactor::redactText)
            if (formatted.length >= 16 && !isMundaneChatter(goal, formatted)) {
                entities += LibraryItemEntity(
                    ownerUid = ownerUid,
                    title = piiRedactor.redactText(goal).take(60),
                    content = formatted,
                    category = inferCategory(goal, formatted),
                    sourceApp = summaryCards.firstOrNull()?.targetPackage
                        ?.substringAfterLast('.')
                        ?.replaceFirstChar { it.uppercase() }
                        .orEmpty(),
                    promptGoal = piiRedactor.redactText(goal),
                )
            }
        }

        if (entities.isEmpty()) return 0
        libraryDao.insertAll(entities)
        return entities.size
    }

    private fun containsRedactedSecretMarker(text: String): Boolean {
        return text.contains("[REDACTED_PASSWORD]") ||
            text.contains("[REDACTED_OTP]") ||
            text.contains("[REDACTED_CARD]") ||
            text.contains("[REDACTED_CVV]") ||
            text.contains("[REDACTED_UPI]") ||
            text.contains("[REDACTED_SENSITIVE]")
    }

    private fun isMundaneChatter(title: String, content: String): Boolean {
        val combined = "$title $content".lowercase()
        return combined.contains("sent hi") ||
            combined.contains("said hello") ||
            combined.contains("opened app") ||
            combined.contains("tapped search") ||
            combined.contains("scrolled down") ||
            combined.contains("message sent successfully") ||
            combined.contains("navigated back")
    }

    companion object {
        fun normalizeCategory(raw: String, goal: String, content: String): String {
            val trimmed = raw.trim().replace(Regex("\\s+"), " ")
            if (trimmed.isEmpty()) return inferCategory(goal, content)
            val lower = trimmed.lowercase()
            return when {
                lower == "fact" || lower == "note" || lower == "general" -> inferCategory(goal, content)
                lower == "comparison" || lower == "prices" || lower == "price" -> {
                    if (looksLikePriceOrComparison("$goal $content")) "Prices" else inferCategory(goal, content)
                }
                lower == "file" -> "Files"
                else -> trimmed.split(' ')
                    .take(2)
                    .joinToString(" ") { word ->
                        word.replaceFirstChar { if (it.isLowerCase()) it.uppercase() else it.toString() }
                    }
                    .take(20)
            }
        }

        fun inferCategory(goal: String, content: String): String {
            val text = "$goal $content".lowercase()
            return when {
                looksLikePriceOrComparison(text) -> "Prices"
                listOf("ticket", "train", "flight", "pnr", "boarding", "booking", "hotel").any { text.contains(it) } -> "Travel"
                listOf("receipt", "invoice", "bill", "paid", "order").any { text.contains(it) } -> "Receipts"
                listOf("coffee", "restaurant", "cafe", "menu", "food", "pizza", "biryani", "zomato", "swiggy").any { text.contains(it) } -> "Food"
                listOf("map", "directions", "nearby", "route", "address", "location").any { text.contains(it) } -> "Places"
                listOf("youtube", "video", "song", "music", "playlist", "podcast", "movie").any { text.contains(it) } -> "Media"
                listOf("cart", "buy", "product", "amazon", "flipkart", "blinkit", "zepto", "grocery").any { text.contains(it) } -> "Shopping"
                listOf("setting", "wifi", "wi-fi", "bluetooth", "battery", "display").any { text.contains(it) } -> "Device"
                listOf("message", "whatsapp", "email", "mail", "chat", "reply").any { text.contains(it) } -> "Messages"
                else -> "Notes"
            }
        }

        private fun looksLikePriceOrComparison(text: String): Boolean {
            return Regex("""\b(compare|price|prices|cheaper|cost|rs\.?|inr|usd|\$)\b|₹\s*\d""").containsMatchIn(text)
        }
    }
}
