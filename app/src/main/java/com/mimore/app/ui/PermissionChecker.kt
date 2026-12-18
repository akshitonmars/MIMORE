package com.mimore.app.ui

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.mimore.app.data.prefs.SecurePreferences
import com.mimore.app.perception.AccessibilityBridge
import com.mimore.app.perception.MimoreAccessibilityService
import com.mimore.app.tier0.MimoreNotificationListener
import com.mimore.app.voice.AssistantRoleHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class MimorePermissionsSnapshot(
    val accessibilityEnabled: Boolean = false,
    val accessibilityNeedsRebind: Boolean = false,
    val overlayEnabled: Boolean = false,
    val notificationListenerEnabled: Boolean = false,
    val filesAccessEnabled: Boolean = false,
    val postNotificationsEnabled: Boolean = true,
    val recordAudioEnabled: Boolean = false,
    val defaultAssistantHeld: Boolean = false,
) {
    val coreReady: Boolean
        get() = accessibilityEnabled && overlayEnabled
}

data class OemRestrictedHint(
    val manufacturerLabel: String,
    val steps: String,
)

@Singleton
class PermissionChecker @Inject constructor(
    @ApplicationContext private val context: Context,
    private val accessibilityBridge: AccessibilityBridge,
    private val securePreferences: SecurePreferences,
    private val assistantRoleHelper: AssistantRoleHelper,
) {
    fun snapshot(): MimorePermissionsSnapshot {
        val a11ySetting = isAccessibilitySettingEnabled()
        val a11yBound = accessibilityBridge.isConnected.value
        return MimorePermissionsSnapshot(
            accessibilityEnabled = a11yBound || a11ySetting,
            accessibilityNeedsRebind = a11ySetting && !a11yBound,
            overlayEnabled = Settings.canDrawOverlays(context),
            notificationListenerEnabled = isNotificationListenerEnabled(),
            filesAccessEnabled = isFilesAccessGranted(),
            postNotificationsEnabled = isPostNotificationsGranted(),
            recordAudioEnabled = isRecordAudioGranted(),
            defaultAssistantHeld = assistantRoleHelper.isDefaultAssistantHeld(),
        )
    }

    fun oemRestrictedHint(): OemRestrictedHint {
        val mfg = Build.MANUFACTURER.orEmpty().trim()
        val mfgLower = mfg.lowercase()
        val label = when {
            mfgLower.contains("samsung") -> "Samsung (One UI)"
            mfgLower.contains("xiaomi") || mfgLower.contains("redmi") || mfgLower.contains("poco") -> "Xiaomi / HyperOS"
            mfgLower.contains("oneplus") -> "OnePlus (OxygenOS)"
            mfgLower.contains("oppo") || mfgLower.contains("realme") -> "OPPO / Realme"
            mfgLower.contains("vivo") -> "Vivo (Funtouch)"
            mfgLower.contains("google") -> "Pixel (Android)"
            else -> mfg.replaceFirstChar { it.uppercase() }.ifEmpty { "Android" }
        }
        return OemRestrictedHint(
            manufacturerLabel = label,
            steps = "Tap ⋮ top-right → Allow restricted settings → Return here.",
        )
    }

    fun isAccessibilitySettingEnabled(): Boolean {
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
        return !securePreferences.getSafTreeUri().isNullOrBlank()
    }

    private fun isPostNotificationsGranted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun isRecordAudioGranted(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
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

    fun appInfoSettingsIntent(): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
