package com.mimore.app.perception

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import com.mimore.app.brain.DeviceContextGateway
import com.mimore.app.brain.DeviceContextSnapshot
import com.mimore.app.brain.InstalledAppHint
import com.mimore.app.data.prefs.BackendConfigSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DeviceContextCollector @Inject constructor(
    @ApplicationContext private val context: Context,
    private val accessibilityBridge: AccessibilityBridge,
    private val configSource: BackendConfigSource,
) : DeviceContextGateway {
    @Volatile
    private var cachedApps: List<InstalledAppHint> = emptyList()

    @Volatile
    private var cachedAtMs: Long = 0L

    override fun collect(foregroundPackage: String): DeviceContextSnapshot {
        val apps = getInstalledAppsCached()
        val fgLabel = apps.firstOrNull { it.packageName == foregroundPackage }?.name
            ?: resolveAppName(foregroundPackage)

        val batteryManager = context.getSystemService(BatteryManager::class.java)
        val battery = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1

        val online = runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val network = cm?.activeNetwork
            val caps = if (network != null) cm.getNetworkCapabilities(network) else null
            caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }.getOrDefault(true)

        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val locked = keyguard?.isKeyguardLocked == true

        val prefs = configSource.currentConfig()

        return DeviceContextSnapshot(
            foregroundPackage = foregroundPackage,
            foregroundAppName = fgLabel,
            installedApps = apps,
            batteryPercent = battery,
            isNetworkConnected = online,
            isDeviceLocked = locked,
            isImeVisible = accessibilityBridge.isImeVisible(),
            libraryCaptureAllowed = prefs.allowLibraryCapture,
        )
    }

    private fun getInstalledAppsCached(): List<InstalledAppHint> {
        val now = System.currentTimeMillis()
        if (cachedApps.isNotEmpty() && (now - cachedAtMs) < APP_CACHE_TTL_MS) {
            return cachedApps
        }
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching { pm.queryIntentActivities(mainIntent, 0) }.getOrDefault(emptyList())
        val hints = resolved
            .asSequence()
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
                if (label.isEmpty()) return@mapNotNull null
                InstalledAppHint(name = label, packageName = pkg)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.name.lowercase() }
            .take(40)
            .toList()

        cachedApps = hints
        cachedAtMs = now
        return hints
    }

    private fun resolveAppName(pkg: String): String {
        if (pkg.isBlank()) return ""
        return runCatching {
            val info = context.packageManager.getApplicationInfo(pkg, 0)
            context.packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(pkg.substringAfterLast('.'))
    }

    companion object {
        private const val APP_CACHE_TTL_MS = 60_000L
    }
}
