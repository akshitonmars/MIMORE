package com.mimore.app.tier0

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NotificationHelper @Inject constructor(
    @ApplicationContext private val context: Context,
    private val intentExecutor: IntentExecutor,
) {
    fun postFoundPdfNotification(
        sender: String,
        pdfDisplayName: String,
        pdfUri: Uri,
        targetPackage: String = "com.whatsapp",
    ) {
        ensureVipChannel()
        val shareIntent = intentExecutor.buildSharePdfIntent(
            pdfUri = pdfUri,
            targetPackage = targetPackage,
            caption = null,
        )
        val chooserIntent = Intent.createChooser(shareIntent, "Send $pdfDisplayName to $sender").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            pdfUri.hashCode(),
            chooserIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, VIP_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_send)
            .setContentTitle("Found $pdfDisplayName for $sender — Tap to Send")
            .setContentText("Ready to share over WhatsApp")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        mgr.notify(NOTIFICATION_ID_BASE + (sender.hashCode() and 0xFF), notification)
    }

    fun postUnlockRetryNotification(goal: String) {
        ensureVipChannel()
        val launchIntent = Intent(context, com.mimore.app.MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_RUN_VOICE_GOAL, goal)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            goal.hashCode(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, VIP_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Tap to run: ${goal.take(64)}")
            .setContentText("Unlock device and tap to let Mimore finish this task.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        mgr.notify(NOTIFICATION_ID_UNLOCK_BASE + (goal.hashCode() and 0xFF), notification)
    }

    private fun ensureVipChannel() {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(VIP_CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                VIP_CHANNEL_ID,
                "Mimore VIP Shortcuts",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Tap-to-send alerts when Mimore finds requested local files"
            }
            mgr.createNotificationChannel(channel)
        }
    }

    companion object {
        const val EXTRA_RUN_VOICE_GOAL = "extra_run_voice_goal"
        private const val VIP_CHANNEL_ID = "mimore_vip_shortcuts"
        private const val NOTIFICATION_ID_BASE = 2100
        private const val NOTIFICATION_ID_UNLOCK_BASE = 2400
    }
}
