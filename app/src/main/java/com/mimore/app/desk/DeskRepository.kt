package com.mimore.app.desk

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.work.WorkManager
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.db.DeskBookmarkDao
import com.mimore.app.data.db.DeskBookmarkEntity
import com.mimore.app.data.db.DeskTabDao
import com.mimore.app.data.db.DeskTabEntity
import com.mimore.app.data.db.DeskTaskDao
import com.mimore.app.data.db.DeskTaskEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owner-UID isolated repository for Mimore Desk tabs, bookmarks, and background/watch tasks.
 * Atomic sign-out teardown cancels active WorkManager watches for that uid, stops running
 * foreground Desk jobs, clears in-memory state, and wipes WebView cookies/storage.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class DeskRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionManager: SessionManager,
    private val tabDao: DeskTabDao,
    private val bookmarkDao: DeskBookmarkDao,
    private val taskDao: DeskTaskDao,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val tabsFlow: Flow<List<DeskTabEntity>> = sessionManager.activeUidFlow
        .flatMapLatest { uid -> if (uid.isBlank()) flowOf(emptyList()) else tabDao.observeTabs(uid) }

    val bookmarksFlow: Flow<List<DeskBookmarkEntity>> = sessionManager.activeUidFlow
        .flatMapLatest { uid -> if (uid.isBlank()) flowOf(emptyList()) else bookmarkDao.observeBookmarks(uid) }

    val tasksFlow: Flow<List<DeskTaskEntity>> = sessionManager.activeUidFlow
        .flatMapLatest { uid -> if (uid.isBlank()) flowOf(emptyList()) else taskDao.observeTasks(uid) }

    private val _activeTabId = MutableStateFlow<Long?>(null)
    val activeTabId: StateFlow<Long?> = _activeTabId.asStateFlow()

    init {
        sessionManager.registerStopWorkHook {
            val uid = sessionManager.currentUid.orEmpty()
            runCatching { DeskForegroundService.stopAll(context) }
            if (uid.isNotBlank()) {
                runCatching { WorkManager.getInstance(context).cancelAllWorkByTag(watchTagForUid(uid)) }
            }
        }
        sessionManager.registerClearStateHook {
            _activeTabId.value = null
            wipeWebSessionStorage()
        }
    }

    fun selectTab(tabId: Long?) {
        _activeTabId.value = tabId
    }

    suspend fun openOrCreateTab(url: String, title: String = ""): Long {
        val uid = sessionManager.currentUid ?: return -1L
        val normalized = DeskUrlHelper.normalizeUrl(url)
        val existing = tabDao.getTabs(uid).firstOrNull { it.url.equals(normalized, ignoreCase = true) }
        if (existing != null) {
            tabDao.update(existing.copy(lastVisitedAt = System.currentTimeMillis(), title = title.ifBlank { existing.title }))
            _activeTabId.value = existing.id
            return existing.id
        }
        val nextOrder = (tabDao.getTabs(uid).maxOfOrNull { it.orderIndex } ?: -1) + 1
        val newId = tabDao.insert(
            DeskTabEntity(
                ownerUid = uid,
                url = normalized,
                title = title.ifBlank { DeskUrlHelper.extractDomain(normalized) },
                orderIndex = nextOrder,
            ),
        )
        _activeTabId.value = newId
        return newId
    }

    suspend fun updateTabMetadata(tabId: Long, url: String, title: String) {
        val uid = sessionManager.currentUid ?: return
        val existing = tabDao.getById(uid, tabId) ?: return
        tabDao.update(
            existing.copy(
                url = url.ifBlank { existing.url },
                title = title.ifBlank { DeskUrlHelper.extractDomain(url.ifBlank { existing.url }) },
                lastVisitedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun closeTab(tabId: Long) {
        val uid = sessionManager.currentUid ?: return
        tabDao.deleteById(uid, tabId)
        if (_activeTabId.value == tabId) {
            _activeTabId.value = tabDao.getTabs(uid).firstOrNull()?.id
        }
    }

    suspend fun toggleBookmark(url: String, title: String, currentlyBookmarked: Boolean) {
        val uid = sessionManager.currentUid ?: return
        val norm = DeskUrlHelper.normalizeUrl(url)
        if (currentlyBookmarked) {
            bookmarkDao.deleteByUrl(uid, norm)
        } else {
            bookmarkDao.insert(
                DeskBookmarkEntity(
                    ownerUid = uid,
                    url = norm,
                    title = title.ifBlank { DeskUrlHelper.extractDomain(norm) },
                ),
            )
        }
    }

    suspend fun createTask(
        type: DeskTaskType,
        goal: String,
        targetUrl: String = "",
        condition: String = "",
        intervalMinutes: Int = 60,
        status: DeskTaskStatus = if (type == DeskTaskType.ONE_SHOT) DeskTaskStatus.RUNNING else DeskTaskStatus.WATCHING,
    ): DeskTaskEntity? {
        val uid = sessionManager.currentUid ?: return null
        val now = System.currentTimeMillis()
        val entity = DeskTaskEntity(
            ownerUid = uid,
            type = type.wire,
            goal = goal.trim(),
            targetUrl = targetUrl.trim(),
            condition = condition.trim().ifBlank { goal.trim() },
            intervalMinutes = intervalMinutes.coerceAtLeast(15),
            status = status.wire,
            statusLine = if (type == DeskTaskType.ONE_SHOT) "Starting…" else "Scheduled",
            createdAt = now,
            updatedAt = now,
        )
        val id = taskDao.insert(entity)
        return entity.copy(id = id)
    }

    suspend fun updateTask(task: DeskTaskEntity) {
        taskDao.update(task.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun updateTaskResult(
        taskId: Long,
        ownerUid: String,
        status: DeskTaskStatus,
        statusLine: String,
        resultCard: DeskResultCard? = null,
        pauseReason: String? = null,
    ) {
        val existing = taskDao.getById(ownerUid, taskId) ?: return
        taskDao.update(
            existing.copy(
                status = status.wire,
                statusLine = statusLine,
                pauseReason = pauseReason,
                resultTitle = resultCard?.title ?: existing.resultTitle,
                resultSummary = resultCard?.summary ?: existing.resultSummary,
                resultHighlightsJson = resultCard?.let { json.encodeToString(it.highlights) } ?: existing.resultHighlightsJson,
                resultSourcesJson = resultCard?.let { json.encodeToString(it.sources) } ?: existing.resultSourcesJson,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun getTask(ownerUid: String, taskId: Long): DeskTaskEntity? = taskDao.getById(ownerUid, taskId)

    suspend fun getAllTabsForOwner(ownerUid: String): List<DeskTabEntity> = tabDao.getTabs(ownerUid)

    suspend fun deleteTask(taskId: Long) {
        val uid = sessionManager.currentUid ?: return
        taskDao.deleteById(uid, taskId)
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(watchWorkName(uid, taskId)) }
    }

    suspend fun clearAllForDeletedAccount(uid: String) {
        tabDao.clearAll(uid)
        bookmarkDao.clearAll(uid)
        taskDao.clearAll(uid)
        runCatching { WorkManager.getInstance(context).cancelAllWorkByTag(watchTagForUid(uid)) }
        wipeWebSessionStorage()
    }

    fun decodeHighlights(raw: String): List<String> =
        runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())

    fun decodeSources(raw: String): List<DeskSourceLink> =
        runCatching { json.decodeFromString<List<DeskSourceLink>>(raw) }.getOrDefault(emptyList())

    fun wipeWebSessionStorage() {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
        }
    }

    companion object {
        fun watchTagForUid(uid: String): String = "desk_watch_uid_$uid"
        fun watchWorkName(uid: String, taskId: Long): String = "desk_watch_${uid}_$taskId"
    }
}
