package com.mimore.app.desk

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.mimore.app.MainActivity
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.db.DeskTaskEntity
import com.mimore.app.web.MimoreWebViewController
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * WorkManager worker for continuous WATCH & SCHEDULED Mimore Desk tasks.
 *
 * Implements the Zero-Token Diff Gate:
 * 1. Fast lightweight HTTP fetch + HTML text strip (no WebView overhead).
 * 2. Falls back to short-lived off-screen WebView ONLY when page needs JS rendering / shell HTML.
 * 3. Normalizes text and compares SHA-256 snapshot_hash against last_snapshot_hash.
 * 4. If unchanged on a WATCH task -> updates last_checked_at and exits immediately (0 LLM tokens!).
 * 5. Calls POST /desk/evaluate-watch ONLY when content actually changed (or SCHEDULED digest is due).
 */
class DeskWatchWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DeskWorkerEntryPoint {
        fun sessionManager(): SessionManager
        fun deskRepository(): DeskRepository
        fun deskApiClient(): DeskApiClient
    }

    override suspend fun doWork(): Result {
        val ownerUid = inputData.getString(KEY_OWNER_UID).orEmpty()
        val taskId = inputData.getLong(KEY_TASK_ID, -1L)
        if (ownerUid.isBlank() || taskId <= 0L) return Result.failure()

        val ep = EntryPointAccessors.fromApplication(applicationContext, DeskWorkerEntryPoint::class.java)
        val session = ep.sessionManager()
        val repo = ep.deskRepository()
        val api = ep.deskApiClient()

        session.initializeOnce()
        // Refuse to evaluate watches belonging to a signed-out / different account.
        if (!session.isCurrentRequestUid(ownerUid)) {
            return Result.success()
        }

        val task = repo.getTask(ownerUid, taskId) ?: return Result.success()
        if (task.status != DeskTaskStatus.WATCHING.wire || task.targetUrl.isBlank()) {
            return Result.success()
        }

        val now = System.currentTimeMillis()
        val extracted = fetchVisiblePageText(task.targetUrl)
        if (extracted.isBlank()) {
            repo.updateTask(
                task.copy(
                    lastCheckedAt = now,
                    statusLine = "Couldn't reach page",
                ),
            )
            return Result.retry()
        }

        val newHash = DeskUrlHelper.computeSnapshotHash(extracted)
        val excerpt = extracted.take(2200)
        val isWatch = task.type == DeskTaskType.WATCH.wire

        // ZERO-TOKEN DIFF GATE: unchanged WATCH page spends 0 LLM tokens!
        if (isWatch && task.lastSnapshotHash.isNotBlank() && newHash == task.lastSnapshotHash) {
            repo.updateTask(
                task.copy(
                    lastCheckedAt = now,
                    statusLine = "No change",
                ),
            )
            return Result.success()
        }

        // First snapshot of a WATCH task seeds the baseline hash without false triggering.
        if (isWatch && task.lastSnapshotHash.isBlank()) {
            repo.updateTask(
                task.copy(
                    lastSnapshotHash = newHash,
                    lastExcerpt = excerpt,
                    lastCheckedAt = now,
                    statusLine = "Baseline saved",
                ),
            )
            return Result.success()
        }

        val evalRes = api.evaluateWatch(
            condition = task.condition.ifBlank { task.goal },
            url = task.targetUrl,
            previousExcerpt = task.lastExcerpt,
            currentExcerpt = excerpt,
        )

        evalRes.onSuccess { eval ->
            val card = if (eval.triggered || !isWatch) {
                DeskResultCard(
                    title = eval.headline.ifBlank { task.goal.take(60) },
                    summary = eval.summary,
                    sources = listOf(DeskSourceLink(DeskUrlHelper.extractDomain(task.targetUrl), task.targetUrl)),
                )
            } else {
                null
            }
            repo.updateTask(
                task.copy(
                    lastSnapshotHash = newHash,
                    lastExcerpt = excerpt,
                    lastCheckedAt = now,
                    statusLine = if (eval.triggered) eval.headline else "Checked · condition not met",
                    resultTitle = card?.title ?: task.resultTitle,
                    resultSummary = card?.summary ?: task.resultSummary,
                ),
            )
            if (eval.triggered || !isWatch) {
                postWatchNotification(
                    title = eval.headline.ifBlank { "Mimore Desk update" },
                    body = eval.summary.ifBlank { "Tap to view details." },
                    taskId = taskId,
                )
            }
        }.onFailure {
            repo.updateTask(
                task.copy(
                    lastCheckedAt = now,
                    statusLine = "Check deferred",
                ),
            )
        }

        return Result.success()
    }

    private suspend fun fetchVisiblePageText(url: String): String {
        val httpText = withContext(Dispatchers.IO) {
            runCatching {
                val client = OkHttpClient.Builder()
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.SECONDS)
                    .build()
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) "" else stripHtmlToVisibleText(resp.body?.string().orEmpty())
                }
            }.getOrDefault("")
        }
        if (httpText.length >= 120) {
            return httpText.take(4000)
        }
        // Fallback to short-lived off-screen WebView for JS-rendered / SPA pages.
        return withContext(Dispatchers.Main.immediate) {
            val wv = MimoreWebViewController(applicationContext)
            try {
                wv.adBlockEnabled = true
                wv.blockExternalSchemes = true
                wv.loadUrlAndSettle(url, timeoutMs = 8_000L)
                wv.extractVisibleText(4000)
            } catch (_: Throwable) {
                httpText
            } finally {
                wv.destroy()
            }
        }
    }

    private fun postWatchNotification(title: String, body: String, taskId: Long) {
        val mgr = applicationContext.getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(DeskForegroundService.CHANNEL_ID) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(
                    DeskForegroundService.CHANNEL_ID,
                    "Mimore Desk Background Runs",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
        }
        val pi = PendingIntent.getActivity(
            applicationContext,
            (taskId % 10_000).toInt() + 500,
            Intent(applicationContext, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(DeskForegroundService.EXTRA_OPEN_DESK, true)
                putExtra(DeskForegroundService.EXTRA_DESK_TASK_ID, taskId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(applicationContext, DeskForegroundService.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        mgr.notify((taskId % 10_000).toInt() + 6000, n)
    }

    companion object {
        const val KEY_OWNER_UID = "desk_watch_owner_uid"
        const val KEY_TASK_ID = "desk_watch_task_id"

        internal fun stripHtmlToVisibleText(html: String): String {
            if (html.isBlank()) return ""
            return html
                .replace(Regex("""<script[\s\S]*?</script>""", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("""<style[\s\S]*?</style>""", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("""<noscript[\s\S]*?</noscript>""", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("""<[^>]+>"""), " ")
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&nbsp;", " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        fun schedulePeriodic(context: Context, task: DeskTaskEntity) {
            val intervalMin = task.intervalMinutes.coerceAtLeast(15).toLong()
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<DeskWatchWorker>(intervalMin, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .addTag(DeskRepository.watchTagForUid(task.ownerUid))
                .setInputData(
                    workDataOf(
                        KEY_OWNER_UID to task.ownerUid,
                        KEY_TASK_ID to task.id,
                    ),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                DeskRepository.watchWorkName(task.ownerUid, task.id),
                ExistingPeriodicWorkPolicy.UPDATE,
                req,
            )
        }

        fun checkNow(context: Context, task: DeskTaskEntity) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = OneTimeWorkRequestBuilder<DeskWatchWorker>()
                .setConstraints(constraints)
                .addTag(DeskRepository.watchTagForUid(task.ownerUid))
                .setInputData(
                    workDataOf(
                        KEY_OWNER_UID to task.ownerUid,
                        KEY_TASK_ID to task.id,
                    ),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "${DeskRepository.watchWorkName(task.ownerUid, task.id)}_now",
                ExistingWorkPolicy.REPLACE,
                req,
            )
        }

        fun cancel(context: Context, ownerUid: String, taskId: Long) {
            WorkManager.getInstance(context).cancelUniqueWork(DeskRepository.watchWorkName(ownerUid, taskId))
        }
    }
}
