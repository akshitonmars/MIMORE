package com.mimore.app.desk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.mimore.app.MainActivity
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.web.MimoreWebViewController
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID
import javax.inject.Inject

/**
 * Compliant Android 14+ ForegroundService (`dataSync`) for one-shot background
 * Mimore Desk web research/comparison tasks using an off-screen WebView + mimore_dom_bridge.js.
 */
@AndroidEntryPoint
class DeskForegroundService : LifecycleService() {

    @Inject
    lateinit var sessionManager: SessionManager

    @Inject
    lateinit var deskRepository: DeskRepository

    @Inject
    lateinit var deskApiClient: DeskApiClient

    private var activeJob: Job? = null
    private var activeTaskId: Long = -1L
    private var activeOwnerUid: String = ""
    private var headlessWebView: MimoreWebViewController? = null

    override fun onCreate() {
        super.onCreate()
        sessionManager.initializeOnce()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                stopActiveRun()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START_TASK -> {
                val taskId = intent.getLongExtra(EXTRA_TASK_ID, -1L)
                val ownerUid = intent.getStringExtra(EXTRA_OWNER_UID).orEmpty().ifBlank {
                    sessionManager.currentUid.orEmpty()
                }
                if (taskId <= 0L || ownerUid.isBlank()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundCompat(buildOngoingNotification("Starting task…", taskId))
                runBackgroundTask(ownerUid, taskId)
            }
        }
        return START_NOT_STICKY
    }

    private fun runBackgroundTask(ownerUid: String, taskId: Long) {
        activeJob?.cancel()
        activeTaskId = taskId
        activeOwnerUid = ownerUid
        activeJob = lifecycleScope.launch(Dispatchers.Main.immediate) {
            val task = deskRepository.getTask(ownerUid, taskId) ?: run {
                stopSelf()
                return@launch
            }
            val runId = UUID.randomUUID().toString()
            val wv = headlessWebView ?: MimoreWebViewController(applicationContext).also { headlessWebView = it }
            wv.blockExternalSchemes = true
            wv.adBlockEnabled = true
            val historySteps = mutableListOf<String>()
            val startUrl = task.targetUrl.ifBlank { DeskUrlHelper.normalizeUrl(task.goal) }

            try {
                updateProgress(ownerUid, taskId, "Opening page…")
                wv.loadUrlAndSettle(startUrl)

                val maxSteps = 8
                for (step in 1..maxSteps) {
                    if (!sessionManager.isCurrentRequestUid(ownerUid)) {
                        throw CancellationException("Account switched")
                    }
                    val domNodes = wv.extractDomState()
                    val visibleText = wv.extractVisibleText(3500)
                    val curUrl = wv.state.value.url.ifBlank { startUrl }
                    val curTitle = wv.state.value.title

                    val res = deskApiClient.act(
                        runId = runId,
                        goal = task.goal,
                        url = curUrl,
                        title = curTitle,
                        domNodes = domNodes,
                        visibleText = visibleText,
                        historySteps = historySteps,
                    )

                    val act = res.getOrElse { err ->
                        val msg = err.message ?: "Unable to reach Mimore Desk backend."
                        deskRepository.updateTaskResult(
                            taskId = taskId,
                            ownerUid = ownerUid,
                            status = DeskTaskStatus.FAILED,
                            statusLine = "Stopped",
                            resultCard = DeskResultCard(title = "Desk run stopped", summary = msg),
                        )
                        postCompletionNotification("Mimore Desk stopped", msg, taskId, openTab = false)
                        stopSelf()
                        return@launch
                    }

                    val stepLabel = act.statusLine.ifBlank { "Working · step $step/$maxSteps" }
                    updateProgress(ownerUid, taskId, stepLabel)
                    historySteps.add("${act.action}: $stepLabel")

                    when (act.action.lowercase()) {
                        "pause_for_user" -> {
                            val reason = act.pauseReason ?: "Needs your tap — login or CAPTCHA."
                            deskRepository.updateTaskResult(
                                taskId = taskId,
                                ownerUid = ownerUid,
                                status = DeskTaskStatus.NEEDS_USER,
                                statusLine = "Needs your tap",
                                pauseReason = reason,
                            )
                            postCompletionNotification("Mimore Desk needs your tap", reason, taskId, openTab = true)
                            stopSelf()
                            return@launch
                        }
                        "done", "compare" -> {
                            val card = act.resultCard ?: DeskResultCard(
                                title = task.goal.take(60),
                                summary = "Completed background task.",
                                sources = listOf(DeskSourceLink(DeskUrlHelper.extractDomain(curUrl), curUrl)),
                            )
                            deskRepository.updateTaskResult(
                                taskId = taskId,
                                ownerUid = ownerUid,
                                status = DeskTaskStatus.DONE,
                                statusLine = "Done",
                                resultCard = card,
                            )
                            postCompletionNotification(
                                card.title.ifBlank { "Mimore Desk finished" },
                                card.summary.take(120).ifBlank { "Tap to view Result Card." },
                                taskId,
                                openTab = false,
                            )
                            stopSelf()
                            return@launch
                        }
                        "open_url" -> {
                            val nextUrl = act.url?.takeIf { it.startsWith("http") } ?: curUrl
                            wv.loadUrlAndSettle(nextUrl)
                        }
                        "scroll" -> {
                            wv.executeDomAction(JSONObject().put("action", "scroll").put("direction", "down"))
                            delay(550L)
                        }
                        "click" -> {
                            val id = act.targetId?.trimStart('#')
                            if (!id.isNullOrBlank()) {
                                wv.executeDomAction(JSONObject().put("action", "tap").put("node_id", id))
                                delay(900L)
                            }
                        }
                        "type" -> {
                            val id = act.targetId?.trimStart('#')
                            if (!id.isNullOrBlank() && !act.text.isNullOrBlank()) {
                                wv.executeDomAction(
                                    JSONObject()
                                        .put("action", "type")
                                        .put("node_id", id)
                                        .put("text", act.text)
                                        .put("submit", true),
                                )
                                delay(1000L)
                            }
                        }
                    }
                }

                // Graceful summary fallback when step cap is reached.
                val finalUrl = wv.state.value.url.ifBlank { startUrl }
                val card = DeskResultCard(
                    title = task.goal.take(60),
                    summary = "Finished checking pages. Open the tab to explore further.",
                    sources = listOf(DeskSourceLink(DeskUrlHelper.extractDomain(finalUrl), finalUrl)),
                )
                deskRepository.updateTaskResult(taskId, ownerUid, DeskTaskStatus.DONE, "Done", resultCard = card)
                postCompletionNotification("Mimore Desk finished", card.summary, taskId, openTab = false)
                stopSelf()
            } catch (_: CancellationException) {
                if (ownerUid.isNotBlank() && taskId > 0L) {
                    deskRepository.updateTaskResult(taskId, ownerUid, DeskTaskStatus.PAUSED, "Stopped")
                }
                stopSelf()
            } catch (e: Exception) {
                val msg = e.message ?: "Background run failed."
                deskRepository.updateTaskResult(
                    taskId = taskId,
                    ownerUid = ownerUid,
                    status = DeskTaskStatus.FAILED,
                    statusLine = "Failed",
                    resultCard = DeskResultCard(title = "Desk run failed", summary = msg),
                )
                postCompletionNotification("Mimore Desk stopped", msg, taskId, openTab = false)
                stopSelf()
            }
        }
    }

    private suspend fun updateProgress(ownerUid: String, taskId: Long, statusLine: String) {
        deskRepository.updateTaskResult(taskId, ownerUid, DeskTaskStatus.RUNNING, statusLine)
        getSystemService(NotificationManager::class.java)
            ?.notify(ONGOING_NOTIFICATION_ID, buildOngoingNotification(statusLine, taskId))
    }

    private fun stopActiveRun() {
        activeJob?.cancel()
        activeJob = null
        activeTaskId = -1L
        activeOwnerUid = ""
        headlessWebView?.destroy()
        headlessWebView = null
    }

    override fun onDestroy() {
        stopActiveRun()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                ONGOING_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(ONGOING_NOTIFICATION_ID, notification)
        }
    }

    private fun buildOngoingNotification(statusText: String, taskId: Long): Notification {
        val viewIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_OPEN_DESK, true)
                putExtra(EXTRA_DESK_TASK_ID, taskId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, DeskForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Mimore Desk")
            .setContentText("Mimore Desk · $statusText")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(viewIntent)
            .addAction(0, "View", viewIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    private fun postCompletionNotification(title: String, body: String, taskId: Long, openTab: Boolean) {
        val intent = PendingIntent.getActivity(
            this,
            (taskId % 10_000).toInt() + 200,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(EXTRA_OPEN_DESK, true)
                putExtra(EXTRA_DESK_TASK_ID, taskId)
                putExtra(EXTRA_OPEN_LIVE_TAB, openTab)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setContentIntent(intent)
            .build()
        getSystemService(NotificationManager::class.java)
            ?.notify((taskId % 10_000).toInt() + 3000, notification)
    }

    private fun ensureChannel() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Mimore Desk Background Runs",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Shows progress and results for Mimore Desk web tasks and watchers"
                },
            )
        }
    }

    companion object {
        const val CHANNEL_ID = "mimore_desk_channel"
        private const val ONGOING_NOTIFICATION_ID = 2001
        const val ACTION_START_TASK = "com.mimore.app.desk.START_TASK"
        const val ACTION_STOP = "com.mimore.app.desk.STOP"
        const val EXTRA_TASK_ID = "desk_task_id"
        const val EXTRA_OWNER_UID = "desk_owner_uid"
        const val EXTRA_OPEN_DESK = "extra_open_desk"
        const val EXTRA_DESK_TASK_ID = "extra_desk_task_id"
        const val EXTRA_OPEN_LIVE_TAB = "extra_open_live_tab"

        fun startTask(context: Context, ownerUid: String, taskId: Long) {
            val intent = Intent(context, DeskForegroundService::class.java).apply {
                action = ACTION_START_TASK
                putExtra(EXTRA_OWNER_UID, ownerUid)
                putExtra(EXTRA_TASK_ID, taskId)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopAll(context: Context) {
            runCatching {
                context.startService(Intent(context, DeskForegroundService::class.java).setAction(ACTION_STOP))
            }
        }
    }
}
