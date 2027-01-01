package com.mimore.app.fcm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.mimore.app.MainActivity
import com.mimore.app.R
import com.mimore.app.muse.MuseApiClient
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Handles Firebase Cloud Messaging push notifications for Mimore Muse:
 * - Run completed while backgrounded
 * - Take control needed (login / CAPTCHA)
 * - Approval needed (tool write action)
 * - Monitor alert
 * Tapping any notification opens `mimore://thread/<thread_id>` directly inside Desk.
 */
@AndroidEntryPoint
class MimoreMessagingService : FirebaseMessagingService() {

    @Inject
    lateinit var museApiClient: MuseApiClient

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        if (token.isNotBlank()) {
            scope.launch {
                runCatching { museApiClient.registerFcmToken(token) }
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val title = message.notification?.title
            ?: message.data["title"]
            ?: "Mimore"
        val body = message.notification?.body
            ?: message.data["body"]
            ?: "Tap to open Mimore"
        val threadId = message.data["thread_id"].orEmpty().trim()
        val deepLink = message.data["deep_link"].orEmpty().ifBlank {
            if (threadId.isNotBlank()) "mimore://thread/$threadId" else "mimore://home"
        }

        ensureNotificationChannel(this)
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse(deepLink)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            (System.currentTimeMillis() and 0xFFFF).toInt(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mimore_mark)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify((System.currentTimeMillis() and 0x7FFFFFFF).toInt(), notification)
    }

    companion object {
        const val CHANNEL_ID = "mimore_updates"

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Mimore Updates",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Alerts for completed research, Take Control requests, approvals, and Monitors"
                }
                nm.createNotificationChannel(channel)
            }
        }

        fun syncCurrentToken(museApiClient: MuseApiClient) {
            runCatching {
                FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                    if (!token.isNullOrBlank()) {
                        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                            runCatching { museApiClient.registerFcmToken(token) }
                        }
                    }
                }
            }
        }
    }
}
