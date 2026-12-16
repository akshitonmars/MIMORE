package com.mimore.app.voice.wake

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.mimore.app.MainActivity
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.data.prefs.WakeWordMode
import com.mimore.app.voice.LockScreenHandoffController
import com.mimore.app.voice.MimoreAssistActivity
import com.mimore.app.voice.VoiceOverlayState
import com.mimore.app.voice.audio.PcmWavUtil
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * Battery-conscious 100% on-device "Hey Mimore" wake-word & personal voice-match service.
 * Runs a 3-stage pipeline: Silero VAD gate -> KWS spotter -> Local WeSpeaker/spectral Voice Match.
 */
@AndroidEntryPoint
class MimoreWakeWordService : LifecycleService() {

    @Inject lateinit var configSource: BackendConfigSource
    @Inject lateinit var wakeGuardMonitor: WakeGuardMonitor
    @Inject lateinit var vadGate: VadGate
    @Inject lateinit var wakeWordDetector: WakeWordDetector
    @Inject lateinit var speakerVerifier: SpeakerVerifier
    @Inject lateinit var handoffController: LockScreenHandoffController

    private val ringBuffer = RollingPcmRingBuffer(PcmWavUtil.SAMPLE_RATE_HZ * 2)
    private var captureJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        startForegroundMicCompat(buildQuietNotification("Starting wake guard…"))
        wakeGuardMonitor.startMonitoring()

        lifecycleScope.launch {
            wakeGuardMonitor.guardState.collectLatest { guard ->
                updateNotification(guard.statusText)
                if (guard.shouldListen && hasRecordAudioPermission()) {
                    startAudioLoopIfNeeded()
                } else {
                    stopAudioLoop()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP || configSource.currentConfig().wakeWordMode == WakeWordMode.OFF) {
            stopAudioLoop()
            stopSelf()
            return START_NOT_STICKY
        }
        wakeGuardMonitor.recompute()
        return START_STICKY
    }

    override fun onDestroy() {
        stopAudioLoop()
        wakeGuardMonitor.stopMonitoring()
        vadGate.close()
        super.onDestroy()
    }

    private fun startAudioLoopIfNeeded() {
        if (captureJob?.isActive == true) return
        captureJob = lifecycleScope.launch(Dispatchers.Default) {
            runWakePipelineLoop()
        }
    }

    private fun stopAudioLoop() {
        captureJob?.cancel()
        captureJob = null
    }

    @SuppressLint("MissingPermission")
    private suspend fun runWakePipelineLoop() = withContext(Dispatchers.IO) {
        val sampleRate = PcmWavUtil.SAMPLE_RATE_HZ
        val frameSize = 512 // 32ms frame optimal for Silero VAD
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(frameSize * 8)

        while (isActive && wakeGuardMonitor.guardState.value.shouldListen) {
            if (!hasRecordAudioPermission()) {
                delay(2_000L)
                continue
            }

            // Do not open wake AudioRecord while Assist Sheet / Capture already owns microphone.
            if (handoffController.overlayState.value != VoiceOverlayState.Hidden) {
                handoffController.overlayState.first { it == VoiceOverlayState.Hidden }
                delay(400L)
                continue
            }

            val record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2,
            )
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { record.release() }
                delay(1_500L)
                continue
            }

            val frame = ShortArray(frameSize)
            var activeSpeechFrames = 0
            var triggeredWake = false

            try {
                ringBuffer.clear()
                vadGate.resetState()
                record.startRecording()

                while (isActive && wakeGuardMonitor.guardState.value.shouldListen) {
                    if (handoffController.overlayState.value != VoiceOverlayState.Hidden) {
                        break
                    }
                    val read = record.read(frame, 0, frameSize)
                    if (read <= 0) break

                    ringBuffer.append(frame, read)
                    val cfg = configSource.currentConfig()

                    val speech = vadGate.isSpeechActive(frame, read, cfg.wakeSensitivity)
                    if (speech) {
                        activeSpeechFrames++
                    } else {
                        // Evaluate keyword window right as phrase settles or periodically mid-utterance
                        if (activeSpeechFrames >= 8) {
                            activeSpeechFrames = 0
                            val wake = wakeWordDetector.evaluateRollingWindow(ringBuffer, cfg.wakeSensitivity)
                            if (wake.detected) {
                                val verified = if (cfg.voiceMatchEnabled && cfg.hasVoiceprint) {
                                    speakerVerifier.verifySpeaker(wake.utteranceSlice, cfg.voiceMatchStrictness).matched
                                } else {
                                    true
                                }
                                if (verified) {
                                    triggeredWake = true
                                    break
                                }
                            }
                        } else {
                            activeSpeechFrames = 0
                        }
                    }

                    // Also trigger check at ~1.1s of continuous speech so user can keep speaking command in one breath
                    if (activeSpeechFrames >= 34) {
                        activeSpeechFrames = 14
                        val wake = wakeWordDetector.evaluateRollingWindow(ringBuffer, cfg.wakeSensitivity)
                        if (wake.detected) {
                            val verified = if (cfg.voiceMatchEnabled && cfg.hasVoiceprint) {
                                speakerVerifier.verifySpeaker(wake.utteranceSlice, cfg.voiceMatchStrictness).matched
                            } else {
                                true
                            }
                            if (verified) {
                                triggeredWake = true
                                break
                            }
                        }
                    }
                }
            } finally {
                runCatching {
                    if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        record.stop()
                    }
                }
                runCatching { record.release() }
            }

            if (triggeredWake && isActive) {
                launchAssistOverlayFromWake()
                // Wait cleanly for assist overlay session to close (capped at 25s safety)
                withTimeoutOrNull(25_000L) {
                    handoffController.overlayState.first { it == VoiceOverlayState.Hidden }
                }
                delay(500L)
            }
        }
    }

    private fun launchAssistOverlayFromWake() {
        val intent = Intent(this, MimoreAssistActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP,
            )
            putExtra(MimoreAssistActivity.EXTRA_TRIGGER_SOURCE, MimoreAssistActivity.TRIGGER_WAKE_WORD)
        }
        runCatching { startActivity(intent) }
    }

    private fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun startForegroundMicCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        mgr.notify(NOTIFICATION_ID, buildQuietNotification(text))
    }

    private fun buildQuietNotification(statusText: String): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Mimore Wake Word")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .build()
    }

    private fun ensureChannel() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Mimore Wake Word",
                NotificationManager.IMPORTANCE_MIN,
            ).apply {
                description = "Low-priority quiet indicator when \"Hey Mimore\" wake word is active"
                setShowBadge(false)
            }
            mgr.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "mimore_wake_word_channel"
        private const val NOTIFICATION_ID = 1002
        const val ACTION_STOP = "com.mimore.app.action.STOP_WAKE_WORD"

        fun syncWithPreferences(context: Context, mode: WakeWordMode) {
            val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            if (mode == WakeWordMode.OFF || !hasMic) {
                stop(context)
                return
            }
            val intent = Intent(context, MimoreWakeWordService::class.java)
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, MimoreWakeWordService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.stopService(intent) }
        }
    }
}
