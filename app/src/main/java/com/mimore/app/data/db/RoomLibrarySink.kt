package com.mimore.app.data.db

import com.mimore.app.brain.CapturedMemoryCandidate
import com.mimore.app.brain.LibrarySink
import com.mimore.app.brain.SummaryCard
import com.mimore.app.data.prefs.BackendConfigSource
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomLibrarySink @Inject constructor(
    private val libraryDao: LibraryDao,
    private val configSource: BackendConfigSource,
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
                if (item.title.isBlank() || item.content.isBlank()) continue
                entities += LibraryItemEntity(
                    title = item.title.trim(),
                    content = item.content.trim(),
                    category = item.category.trim().ifEmpty { "fact" },
                    sourceApp = item.sourceApp.trim(),
                    promptGoal = goal,
                )
            }
        }

        if (prefs.allowCaptureComparisons && entities.isEmpty() && summaryCards.isNotEmpty()) {
            val formatted = summaryCards.joinToString("\n") { card ->
                listOf(card.title, card.subtitle, card.meta)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
            }
            entities += LibraryItemEntity(
                title = goal.take(60),
                content = formatted,
                category = "comparison",
                sourceApp = summaryCards.firstOrNull()?.targetPackage
                    ?.substringAfterLast('.')
                    ?.replaceFirstChar { it.uppercase() }
                    .orEmpty(),
                promptGoal = goal,
            )
        }

        if (entities.isEmpty()) return 0
        libraryDao.insertAll(entities)
        return entities.size
    }
}
