package com.mimore.app.brain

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
import com.mimore.app.data.auth.AuthState
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.usage.UsageManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MimoreAgentForegroundService : LifecycleService() {

    @Inject
    lateinit var orchestrator: AgentOrchestrator

    @Inject
    lateinit var sessionManager: SessionManager

    @Inject
    lateinit var usageManager: UsageManager

    private var lastObservedSteps: Int = 0

    override fun onCreate() {
        super.onCreate()
        sessionManager.initializeOnce()
        ensureChannel()
        startForegroundCompat(buildNotification("Mimore ready"))
        observeRuntimeState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_KILL -> {
                orchestrator.killSwitch()
                stopSelf()
            }
            ACTION_PAUSE -> {
                orchestrator.pauseTask()
            }
            ACTION_RESUME -> {
                orchestrator.resumePausedTask()
            }
            ACTION_STEER -> {
                val hint = intent.getStringExtra(EXTRA_STEER_TEXT).orEmpty().trim()
                if (hint.isNotBlank()) {
                    orchestrator.steerTask(hint)
                }
            }
            ACTION_RUN_GOAL -> {
                // Refuse task execution outside an authenticated session.
                if (sessionManager.authState.value !is AuthState.SignedIn) {
                    orchestrator.killSwitch()
                    stopSelf()
                    return START_NOT_STICKY
                }
                val goal = intent.getStringExtra(EXTRA_GOAL).orEmpty()
                val vipAuto = intent.getBooleanExtra(EXTRA_VIP_AUTO, false)
                val inputMode = intent.getStringExtra(EXTRA_INPUT_MODE) ?: "text"
                val maxSteps = intent.getIntExtra(EXTRA_MAX_STEPS, 0).takeIf { it > 0 }
                if (goal.isNotBlank()) {
                    orchestrator.startTask(goal, vipAutoApproved = vipAuto, maxSteps = maxSteps, inputMode = inputMode)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun observeRuntimeState() {
        lifecycleScope.launch {
            orchestrator.state.collectLatest { state ->
                val text = when (state) {
                    AgentRuntimeState.Idle -> "Mimore standing by"
                    is AgentRuntimeState.Running -> "STEP ${state.step}/${state.maxSteps} · ${state.statusLabel}"
                    is AgentRuntimeState.WaitingConfirmation -> "Waiting for your confirmation"
                    is AgentRuntimeState.PausedBlocked -> state.message
                    is AgentRuntimeState.Completed -> "Done: ${state.summary}"
                    is AgentRuntimeState.Cancelled -> state.message
                    is AgentRuntimeState.Failed -> "Stopped: ${state.message}"
                }
                when (state) {
                    is AgentRuntimeState.Running -> lastObservedSteps = state.step
                    is AgentRuntimeState.Completed -> {
                        val steps = lastObservedSteps.coerceAtLeast(1)
                        lastObservedSteps = 0
                        launch { usageManager.recordActiveTaskOutcome("completed", steps) }
                    }
                    is AgentRuntimeState.Failed -> {
                        val steps = lastObservedSteps.coerceAtLeast(0)
                        lastObservedSteps = 0
                        launch { usageManager.recordActiveTaskOutcome("failed", steps) }
                    }
                    is AgentRuntimeState.Cancelled -> {
                        val steps = lastObservedSteps.coerceAtLeast(0)
                        lastObservedSteps = 0
                        launch { usageManager.recordActiveTaskOutcome("cancelled", steps) }
                    }
                    else -> Unit
                }
                val mgr = getSystemService(NotificationManager::class.java)
                mgr?.notify(NOTIFICATION_ID, buildNotification(text))
            }
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val killIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, MimoreAgentForegroundService::class.java).setAction(ACTION_KILL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Mimore Operator")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "Kill Switch", killIntent)
            .build()
    }

    private fun ensureChannel() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val existing = mgr.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Mimore Live Agent",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Shows active Mimore task status and one-tap kill switch"
            }
            mgr.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "mimore_agent_channel"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_RUN_GOAL = "com.mimore.app.action.RUN_GOAL"
        const val ACTION_KILL = "com.mimore.app.action.KILL"
        const val ACTION_PAUSE = "com.mimore.app.action.PAUSE"
        const val ACTION_RESUME = "com.mimore.app.action.RESUME"
        const val ACTION_STEER = "com.mimore.app.action.STEER"
        const val EXTRA_GOAL = "extra_goal"
        const val EXTRA_STEER_TEXT = "extra_steer_text"
        const val EXTRA_VIP_AUTO = "extra_vip_auto"
        const val EXTRA_INPUT_MODE = "extra_input_mode"
        const val EXTRA_MAX_STEPS = "extra_max_steps"

        fun startGoal(
            context: Context,
            goal: String,
            vipAutoApproved: Boolean = false,
            inputMode: String = "text",
            maxSteps: Int? = null,
        ) {
            val intent = Intent(context, MimoreAgentForegroundService::class.java).apply {
                action = ACTION_RUN_GOAL
                putExtra(EXTRA_GOAL, goal)
                putExtra(EXTRA_VIP_AUTO, vipAutoApproved)
                putExtra(EXTRA_INPUT_MODE, inputMode)
                maxSteps?.let { putExtra(EXTRA_MAX_STEPS, it.coerceIn(1, 30)) }
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopAgent(context: Context) {
            val intent = Intent(context, MimoreAgentForegroundService::class.java).apply {
                action = ACTION_KILL
            }
            context.startService(intent)
        }

        fun pauseAgent(context: Context) {
            val intent = Intent(context, MimoreAgentForegroundService::class.java).apply {
                action = ACTION_PAUSE
            }
            context.startService(intent)
        }

        fun resumeAgent(context: Context) {
            val intent = Intent(context, MimoreAgentForegroundService::class.java).apply {
                action = ACTION_RESUME
            }
            context.startService(intent)
        }

        fun steerAgent(context: Context, instruction: String) {
            val intent = Intent(context, MimoreAgentForegroundService::class.java).apply {
                action = ACTION_STEER
                putExtra(EXTRA_STEER_TEXT, instruction)
            }
            context.startService(intent)
        }
    }
}
