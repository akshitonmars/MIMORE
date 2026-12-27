package com.mimore.app.tier0

import android.app.KeyguardManager
import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.mimore.app.brain.MimoreAgentForegroundService
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.db.TaskLogEntity
import com.mimore.app.data.db.TaskLogDao
import com.mimore.app.data.db.VipRuleDao
import com.mimore.app.perception.AccessibilityBridge
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

@AndroidEntryPoint
class MimoreNotificationListener : NotificationListenerService() {

    @Inject
    lateinit var vipRuleDao: VipRuleDao

    @Inject
    lateinit var taskLogDao: TaskLogDao

    @Inject
    lateinit var vipRuleMatcher: VipRuleMatcher

    @Inject
    lateinit var localFileFinder: LocalFileFinder

    @Inject
    lateinit var intentExecutor: IntentExecutor

    @Inject
    lateinit var notificationHelper: NotificationHelper

    @Inject
    lateinit var accessibilityBridge: AccessibilityBridge

    @Inject
    lateinit var tier0Router: Tier0Router

    @Inject
    lateinit var sessionManager: SessionManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val recentHandled = ConcurrentHashMap<String, Long>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isConnected.value = true
    }

    override fun onListenerDisconnected() {
        _isConnected.value = false
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        _isConnected.value = false
        scope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        val extras = notification.extras ?: Bundle.EMPTY
        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val message = (
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString()?.trim().orEmpty()

        if (sender.isEmpty() || message.isEmpty()) return

        val dedupeKey = "${sbn.key}:${message.hashCode()}"
        val now = System.currentTimeMillis()
        val prev = recentHandled[dedupeKey]
        if (prev != null && (now - prev) < DEDUPE_WINDOW_MS) {
            return
        }
        recentHandled[dedupeKey] = now

        scope.launch {
            handleIncomingNotification(pkg, sender, message, notification)
        }
    }

    private suspend fun handleIncomingNotification(
        pkg: String,
        sender: String,
        message: String,
        notification: Notification,
    ) {
        // Refuse background VIP execution when no user is signed in.
        val ownerUid = sessionManager.currentUid ?: return
        val rules = vipRuleDao.getAllEnabled(ownerUid)
        val match = vipRuleMatcher.findMatch(rules, pkg, sender, message) ?: return
        tier0Router.registerVipReplyAction(sender, pkg, notification)

        val taskId = System.currentTimeMillis()
        val replySent = sendSilentRemoteReply(notification, match.rule.quickReplyTemplate)

        taskLogDao.insert(
            TaskLogEntity(
                ownerUid = ownerUid,
                taskId = taskId,
                goal = "VIP Notification from $sender",
                step = 1,
                packageName = pkg,
                thought = "Matched VIP rule '${match.rule.senderPattern}' (${match.rule.triggerKeyword})",
                action = "remote_reply",
                result = if (replySent) "Replied silently: ${match.rule.quickReplyTemplate}" else "No RemoteInput action",
                provider = "Tier0-VIP",
                status = "STEP",
            ),
        )

        val pdf = localFileFinder.findBestPdf(match.extractedFileKeyword)
        if (pdf == null) {
            taskLogDao.insert(
                TaskLogEntity(
                    ownerUid = ownerUid,
                    taskId = taskId,
                    goal = "VIP Notification from $sender",
                    step = 2,
                    packageName = pkg,
                    thought = "Searched local PDFs for '${match.extractedFileKeyword}'",
                    action = "find_pdf",
                    result = "No matching PDF found",
                    provider = "Tier0-Files",
                    status = "FAILED",
                ),
            )
            return
        }

        taskLogDao.insert(
            TaskLogEntity(
                ownerUid = ownerUid,
                taskId = taskId,
                goal = "VIP Notification from $sender",
                step = 2,
                packageName = pkg,
                thought = "Located local PDF ${pdf.displayName}",
                action = "find_pdf",
                result = pdf.displayName,
                provider = "Tier0-Files",
                status = "STEP",
            ),
        )

        val keyguardManager = getSystemService(KeyguardManager::class.java)
        val isDeviceLocked = keyguardManager?.isKeyguardLocked == true
        val activeForegroundPkg = accessibilityBridge.activePackage.value
        val userInOtherApp = activeForegroundPkg.isNotBlank() &&
            activeForegroundPkg != packageName &&
            activeForegroundPkg != pkg &&
            !isLikelyLauncher(activeForegroundPkg)

        if (isDeviceLocked || userInOtherApp) {
            notificationHelper.postFoundPdfNotification(
                sender = sender,
                pdfDisplayName = pdf.displayName,
                pdfUri = pdf.uri,
                targetPackage = if (pkg == "com.whatsapp") "com.whatsapp" else pkg,
            )
            taskLogDao.insert(
                TaskLogEntity(
                    ownerUid = ownerUid,
                    taskId = taskId,
                    goal = "VIP Notification from $sender",
                    step = 3,
                    packageName = packageName,
                    thought = "Posted tap-to-send notification because device is locked or user is busy",
                    action = "post_notification",
                    result = "Found ${pdf.displayName} for $sender — Tap to Send",
                    provider = "Tier0-VIP",
                    status = "COMPLETED",
                ),
            )
        } else {
            val shared = intentExecutor.launchSharePdf(
                pdfUri = pdf.uri,
                targetPackage = if (pkg == "com.whatsapp") "com.whatsapp" else null,
            )
            if (shared && accessibilityBridge.isConnected.value) {
                MimoreAgentForegroundService.startGoal(
                    context = applicationContext,
                    goal = "Select $sender in the share sheet and send ${pdf.displayName}",
                    vipAutoApproved = match.rule.autoSendWhenUnlocked,
                )
            }
            taskLogDao.insert(
                TaskLogEntity(
                    ownerUid = ownerUid,
                    taskId = taskId,
                    goal = "VIP Notification from $sender",
                    step = 3,
                    packageName = pkg,
                    thought = if (match.rule.autoSendWhenUnlocked) {
                        "VIP Auto-Act sharing ${pdf.displayName} to $sender"
                    } else {
                        "Opened share sheet for ${pdf.displayName}; waiting at Level 3 confirm"
                    },
                    action = "share_file",
                    result = if (shared) "Share intent launched" else "Failed to launch share intent",
                    provider = "Tier0-Intent",
                    status = "COMPLETED",
                ),
            )
        }
    }

    private fun sendSilentRemoteReply(notification: Notification, replyText: String): Boolean {
        val actions = notification.actions ?: return false
        for (action in actions) {
            val remoteInputs = action.remoteInputs
            if (remoteInputs.isNullOrEmpty() || action.actionIntent == null) continue

            val replyIntent = Intent()
            val resultsBundle = Bundle()
            for (remoteInput in remoteInputs) {
                resultsBundle.putCharSequence(remoteInput.resultKey, replyText)
            }
            RemoteInput.addResultsToIntent(remoteInputs, replyIntent, resultsBundle)

            return runCatching {
                action.actionIntent.send(this, 0, replyIntent)
                true
            }.getOrDefault(false)
        }
        return false
    }

    private fun isLikelyLauncher(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return lower.contains("launcher") || lower == "com.android.systemui"
    }

    companion object {
        private const val DEDUPE_WINDOW_MS = 10_000L

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()
    }
}
