package com.mimore.app.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.ui.theme.MimoreTheme
import com.mimore.app.ui.theme.ThemeMode
import com.mimore.app.voice.ui.VoiceAssistantSheet
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Floating bottom-sheet Activity invoked via System Assistant shortcut,
 * Power-button / corner swipe, Bluetooth assist, or "Hey Mimore" wake word.
 * Supports displaying directly over the lock screen cleanly without PIN bypass.
 * Always follows Mimore's in-app theme preference (Light / Dark / System).
 */
@AndroidEntryPoint
class MimoreAssistActivity : ComponentActivity() {

    @Inject
    lateinit var handoffController: LockScreenHandoffController

    @Inject
    lateinit var configSource: BackendConfigSource

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT,
            ),
        )

        handoffController.attachHostActivity(this)
        handleIncomingIntent(intent)

        setContent {
            val prefs by configSource.configFlow.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val resolvedDark = when (prefs.themeMode) {
                ThemeMode.WARM_DARK -> true
                ThemeMode.WARM_LIGHT -> false
                ThemeMode.SYSTEM -> systemDark
            }

            SideEffect {
                WindowInsetsControllerCompat(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !resolvedDark
                    isAppearanceLightNavigationBars = !resolvedDark
                }
            }

            MimoreTheme(themeMode = prefs.themeMode) {
                val state by handoffController.overlayState.collectAsStateWithLifecycle()

                LaunchedEffect(state) {
                    when (state) {
                        VoiceOverlayState.Hidden -> finish()
                        is VoiceOverlayState.RunningTask -> {
                            if ((state as VoiceOverlayState.RunningTask).collapseToHud) {
                                finish()
                            }
                        }
                        else -> Unit
                    }
                }

                VoiceAssistantSheet(
                    state = state,
                    voiceProfile = prefs.voiceProfile,
                    onSubmitText = handoffController::submitTypedCommand,
                    onRestartVoice = {
                        handoffController.startSession(
                            triggerSource = TRIGGER_APP_SHORTCUT,
                            activity = this@MimoreAssistActivity,
                        )
                    },
                    onSwitchKeyboard = handoffController::switchToKeyboard,
                    onMuteSpeak = handoffController::stopSpeakingOnly,
                    onCancel = {
                        handoffController.cancelSession()
                        finish()
                    },
                    onDismissScrim = {
                        handoffController.cancelSession()
                        finish()
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handoffController.attachHostActivity(this)
        handleIncomingIntent(intent)
    }

    override fun onStop() {
        releaseWakeLock()
        super.onStop()
    }

    override fun onDestroy() {
        releaseWakeLock()
        if (isFinishing && handoffController.overlayState.value !is VoiceOverlayState.RunningTask) {
            handoffController.cancelSession(playEarcon = false)
        }
        handoffController.detachHostActivity(this)
        super.onDestroy()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        val source = intent?.getStringExtra(EXTRA_TRIGGER_SOURCE) ?: TRIGGER_SYSTEM_ASSIST
        val initialTranscript = intent?.getStringExtra(EXTRA_INITIAL_TRANSCRIPT)
        val postWakePcm = intent?.getByteArrayExtra(EXTRA_POST_WAKE_PCM)

        if (source == TRIGGER_WAKE_WORD || handoffController.isDeviceLocked()) {
            acquireShortWakeLock()
        }

        handoffController.startSession(
            triggerSource = source,
            activity = this,
            initialTranscript = initialTranscript,
            postWakePcm = postWakePcm,
        )
    }

    @Suppress("DEPRECATION")
    private fun acquireShortWakeLock() {
        releaseWakeLock()
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "mimore:assist_wake",
        ).apply {
            setReferenceCounted(false)
            acquire(20_000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    companion object {
        const val EXTRA_TRIGGER_SOURCE = "extra_trigger_source"
        const val EXTRA_INITIAL_TRANSCRIPT = "extra_initial_transcript"
        const val EXTRA_POST_WAKE_PCM = "extra_post_wake_pcm"

        const val TRIGGER_SYSTEM_ASSIST = "system_assist"
        const val TRIGGER_WAKE_WORD = "wake_word"
        const val TRIGGER_APP_SHORTCUT = "app_shortcut"
    }
}
