package com.mimore.app.data.db

import com.mimore.app.brain.CapturedMemoryCandidate
import com.mimore.app.brain.LibrarySink
import com.mimore.app.brain.SummaryCard
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.perception.PiiRedactor
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomLibrarySink @Inject constructor(
    private val libraryDao: LibraryDao,
    private val configSource: BackendConfigSource,
    private val piiRedactor: PiiRedactor,
) : LibrarySink {

    override suspend fun saveCapturedItems(
        goal: String,
        items: List<CapturedMemoryCandidate>,
        summaryCards: List<SummaryCard>,
    ): Int {
        val prefs = configSource.currentConfig()
        if (!prefs.allowLibraryCapture) return 0

        val entities = mutableListOf<LibraryItemEntity>()

        if (prefs.allowCaptureFacts) {
            for (item in items) {
                val title = piiRedactor.redactText(item.title.trim())
                val content = piiRedactor.redactText(item.content.trim())
                if (title.isBlank() || content.length < 16) continue
                if (isMundaneChatter(title, content) || containsRedactedSecretMarker(content)) continue
                entities += LibraryItemEntity(
                    title = title,
                    content = content,
                    category = item.category.trim().ifEmpty { "fact" },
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
                    title = piiRedactor.redactText(goal).take(60),
                    content = formatted,
                    category = "comparison",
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
}
