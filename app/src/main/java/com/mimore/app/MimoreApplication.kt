package com.mimore.app

import android.app.Application
import com.mimore.app.brain.AgentOrchestrator
import com.mimore.app.brain.BackendProvider
import com.mimore.app.brain.MimoreAgentForegroundService
import com.mimore.app.brain.RunTelemetryCollector
import com.mimore.app.data.auth.SessionManager
import com.mimore.app.data.usage.UsageManager
import com.mimore.app.debug.TraceRecorder
import com.mimore.app.deeplink.ManifestDeepLinkScanner
import com.mimore.app.overlay.FloatingHudManager
import com.mimore.app.security.LocalSecretVault
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class MimoreApplication : Application() {

    @Inject
    lateinit var manifestDeepLinkScanner: ManifestDeepLinkScanner

    @Inject
    lateinit var sessionManager: SessionManager

    @Inject
    lateinit var orchestrator: AgentOrchestrator

    @Inject
    lateinit var floatingHudManager: FloatingHudManager

    @Inject
    lateinit var traceRecorder: TraceRecorder

    @Inject
    lateinit var runTelemetryCollector: RunTelemetryCollector

    @Inject
    lateinit var localSecretVault: LocalSecretVault

    @Inject
    lateinit var backendProvider: BackendProvider

    @Inject
    lateinit var usageManager: UsageManager

    override fun onCreate() {
        super.onCreate()
        // Wire atomic sign-out & account-switch teardown hooks before initializing the auth listener.
        sessionManager.registerStopWorkHook {
            floatingHudManager.resolveConfirmation(false)
            orchestrator.killSwitch()
            floatingHudManager.hideHud()
            runCatching { MimoreAgentForegroundService.stopAgent(this) }
        }
        sessionManager.registerClearStateHook {
            traceRecorder.clearInMemoryBuffers()
            runTelemetryCollector.clear()
            localSecretVault.clear()
            usageManager.resetInMemory()
        }
        backendProvider.onServerUsageReceived = { uid, snapshot ->
            usageManager.applyServerUsage(uid, snapshot)
        }
        sessionManager.initializeOnce()
        manifestDeepLinkScanner.startBackgroundScanAndWatch()
    }
}
