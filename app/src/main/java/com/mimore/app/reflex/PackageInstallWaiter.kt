package com.mimore.app.reflex

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import com.mimore.app.perception.AccessibilityBridge
import com.mimore.app.perception.PerceptionState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

data class InstallWaitResult(
    val installed: Boolean,
    val launched: Boolean,
    val detail: String,
)

/**
 * Zero-LLM Play Store install watcher.
 * Pauses the LLM loop while Google Play downloads/installs [targetPackage], listening for
 * ACTION_PACKAGE_ADDED and checking locally every 3s for an "Open" button (120s cap).
 * Launches the target app the millisecond installation finishes.
 */
@Singleton
class PackageInstallWaiter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val accessibilityBridge: AccessibilityBridge,
) {
    suspend fun waitAndLaunch(
        targetPackage: String?,
        appDisplayName: String,
        timeoutMs: Long = MAX_INSTALL_WAIT_MS,
        onStatus: (String) -> Unit = {},
    ): InstallWaitResult {
        val cleanPkg = targetPackage?.trim()?.takeIf { it.contains('.') && it != "com.android.vending" }
        val label = appDisplayName.ifBlank { cleanPkg?.substringAfterLast('.') ?: "app" }
        onStatus("Installing $label...")

        // Already installed? Launch immediately.
        if (cleanPkg != null && context.packageManager.getLaunchIntentForPackage(cleanPkg) != null) {
            val launched = launchApp(cleanPkg)
            return InstallWaitResult(true, launched, if (launched) "Launched $label" else "$label installed")
        }

        val packageAdded = CompletableDeferred<String>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != Intent.ACTION_PACKAGE_ADDED) return
                val addedPkg = intent.data?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return
                if (cleanPkg == null || addedPkg.equals(cleanPkg, ignoreCase = true)) {
                    packageAdded.complete(addedPkg)
                }
            }
        }

        val filter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply {
            addDataScheme("package")
        }
        val registered = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(receiver, filter)
            }
            true
        }.getOrDefault(false)

        try {
            val startedAt = System.currentTimeMillis()
            while (System.currentTimeMillis() - startedAt < timeoutMs) {
                val broadcastPkg = withTimeoutOrNull(LOCAL_POLL_INTERVAL_MS) {
                    packageAdded.await()
                }
                if (broadcastPkg != null) {
                    val launched = launchApp(broadcastPkg)
                    return InstallWaitResult(
                        installed = true,
                        launched = launched,
                        detail = if (launched) "[REFLEX] $label installed and launched" else "[REFLEX] $label installed",
                    )
                }

                // Periodic local XML check for Play Store "Open" button (0 LLM calls).
                if (cleanPkg != null && context.packageManager.getLaunchIntentForPackage(cleanPkg) != null) {
                    val launched = launchApp(cleanPkg)
                    return InstallWaitResult(
                        installed = true,
                        launched = launched,
                        detail = if (launched) "[REFLEX] $label installed and launched" else "[REFLEX] $label installed",
                    )
                }
                val screen = (accessibilityBridge.captureScreen() as? PerceptionState.Ready)?.screen
                if (screen?.packageName == "com.android.vending") {
                    val openNode = screen.nodes.firstOrNull { node ->
                        node.clickable && node.enabled &&
                            (node.text?.trim().equals("Open", ignoreCase = true) ||
                                node.desc?.trim().equals("Open", ignoreCase = true))
                    }
                    if (openNode != null) {
                        val launched = cleanPkg?.let(::launchApp) ?: false
                        return InstallWaitResult(
                            installed = true,
                            launched = launched,
                            detail = "[REFLEX] $label ready to open on Play Store",
                        )
                    }
                }
                delay(250L)
            }
            return InstallWaitResult(
                installed = false,
                launched = false,
                detail = "Timed out waiting for $label installation after ${timeoutMs / 1000}s",
            )
        } finally {
            if (registered) {
                runCatching { context.unregisterReceiver(receiver) }
            }
        }
    }

    private fun launchApp(pkg: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        } ?: return false
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    companion object {
        const val MAX_INSTALL_WAIT_MS = 120_000L
        private const val LOCAL_POLL_INTERVAL_MS = 3_000L
    }
}
