package com.mimore.app.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.mimore.app.data.prefs.SecurePreferences
import com.mimore.app.perception.AccessibilityBridge
import com.mimore.app.perception.MimoreAccessibilityService
import com.mimore.app.tier0.MimoreNotificationListener
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class MimorePermissionsSnapshot(
    val accessibilityEnabled: Boolean = false,
    val overlayEnabled: Boolean = false,
    val notificationListenerEnabled: Boolean = false,
    val filesAccessEnabled: Boolean = false,
    val postNotificationsEnabled: Boolean = true,
) {
    val coreReady: Boolean
        get() = accessibilityEnabled && overlayEnabled

    val allReady: Boolean
        get() = accessibilityEnabled &&
            overlayEnabled &&
            notificationListenerEnabled &&
            filesAccessEnabled &&
            postNotificationsEnabled
}

@Singleton
class PermissionChecker @Inject constructor(
    @ApplicationContext private val context: Context,
    private val accessibilityBridge: AccessibilityBridge,
    private val securePreferences: SecurePreferences,
) {
    fun snapshot(): MimorePermissionsSnapshot {
        return MimorePermissionsSnapshot(
            accessibilityEnabled = isAccessibilityEnabled(),
            overlayEnabled = Settings.canDrawOverlays(context),
            notificationListenerEnabled = isNotificationListenerEnabled(),
            filesAccessEnabled = isFilesAccessGranted(),
            postNotificationsEnabled = isPostNotificationsGranted(),
        )
    }

    private fun isAccessibilityEnabled(): Boolean {
        if (accessibilityBridge.isConnected.value) return true
        val expected = ComponentName(context, MimoreAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun isNotificationListenerEnabled(): Boolean {
        if (MimoreNotificationListener.isConnected.value) return true
        return NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }

    private fun isFilesAccessGranted(): Boolean {
        if (Environment.isExternalStorageManager()) return true
        if (!securePreferences.getSafTreeUri().isNullOrBlank()) return true
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        }
        return false
    }

    private fun isPostNotificationsGranted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun accessibilitySettingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun overlaySettingsIntent(): Intent =
        Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun notificationListenerSettingsIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun allFilesSettingsIntent(): Intent {
        val packageIntent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (packageIntent.resolveActivity(context.packageManager) != null) {
            packageIntent
        } else {
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
