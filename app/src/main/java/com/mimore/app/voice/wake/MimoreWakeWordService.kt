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
import android.util.Log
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
    @Inject lateinit var micCoordinator: MicSessionCoordinator

    private val ringBuffer = RollingPcmRingBuffer(PcmWavUtil.SAMPLE_RATE_HZ * 2)
    private var captureJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        if (!hasRecordAudioPermission()) {
            Log.w(TAG, "RECORD_AUDIO not granted; stopping wake word service cleanly.")
            stopSelf()
            return
        }
        val started = startForegroundMicCompat(buildQuietNotification("Starting wake guard…"))
        if (!started) {
            stopSelf()
            return
        }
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

        var backoffMs = INITIAL_BACKOFF_MS

        while (isActive && wakeGuardMonitor.guardState.value.shouldListen) {
            if (!hasRecordAudioPermission()) {
                delay(2_000L)
                continue
            }

            // Do not open wake AudioRecord while Assist Sheet / Command capture owns the mic.
            if (handoffController.overlayState.value != VoiceOverlayState.Hidden ||
                micCoordinator.isCommandCaptureRequested()
            ) {
                handoffController.overlayState.first { it == VoiceOverlayState.Hidden }
                delay(MicSessionCoordinator.WAKE_REARM_DELAY_MS)
                continue
            }

            if (!micCoordinator.acquireWakeMic()) {
                delay(150L)
                continue
            }

            val record = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2,
                )
            }.getOrNull()

            if (record == null || record.state != AudioRecord.STATE_INITIALIZED) {
                runCatching { record?.release() }
                micCoordinator.releaseWakeMic()
                Log.w(TAG, "AudioRecord init failed; retrying in ${backoffMs}ms")
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
                continue
            }

            val frame = ShortArray(frameSize)
            var activeSpeechFrames = 0
            var triggeredWake = false
            var preRollBytes: ByteArray? = null
            var readError = false
            val streamStartedAt = System.currentTimeMillis()

            try {
                ringBuffer.clear()
                vadGate.resetState()
                record.startRecording()

                while (isActive && wakeGuardMonitor.guardState.value.shouldListen) {
                    if (handoffController.overlayState.value != VoiceOverlayState.Hidden ||
                        micCoordinator.isCommandCaptureRequested()
                    ) {
                        break
                    }
                    val read = record.read(frame, 0, frameSize)
                    if (read < 0) {
                        Log.w(TAG, "AudioRecord read error=$read; backing off")
                        readError = true
                        break
                    }
                    if (read == 0) {
                        delay(15L)
                        continue
                    }

                    // Reset exponential backoff once stream runs cleanly for 3s.
                    if (backoffMs > INITIAL_BACKOFF_MS && System.currentTimeMillis() - streamStartedAt > 3_000L) {
                        backoffMs = INITIAL_BACKOFF_MS
                    }

                    ringBuffer.append(frame, read)
                    val (_, norm) = PcmWavUtil.computeRmsAndNorm(frame, read)
                    micCoordinator.updateLiveRms(norm)
                    val cfg = configSource.currentConfig()

                    val speech = vadGate.isSpeechActive(frame, read, cfg.wakeSensitivity)
                    if (speech) {
                        activeSpeechFrames++
                    } else {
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
                                    val preRollSamples = ringBuffer.snapshotTailSamples(PRE_ROLL_SAMPLES)
                                    preRollBytes = PcmWavUtil.shortsToLittleEndianBytes(preRollSamples, preRollSamples.size)
                                    break
                                }
                            }
                        } else {
                            activeSpeechFrames = 0
                        }
                    }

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
                                val preRollSamples = ringBuffer.snapshotTailSamples(PRE_ROLL_SAMPLES)
                                preRollBytes = PcmWavUtil.shortsToLittleEndianBytes(preRollSamples, preRollSamples.size)
                                break
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Wake pipeline error: ${t.message}")
                readError = true
            } finally {
                // Always fully stop & release AudioRecord before notifying coordinator.
                runCatching {
                    if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        record.stop()
                    }
                }
                runCatching { record.release() }
                micCoordinator.releaseWakeMic()
            }

            if (triggeredWake && isActive) {
                // Wait 100ms for AudioFlinger release before launching active command capture.
                delay(MicSessionCoordinator.AUDIOFLINGER_RELEASE_MS)
                launchAssistOverlayFromWake(preRollBytes)
                withTimeoutOrNull(25_000L) {
                    handoffController.overlayState.first { it == VoiceOverlayState.Hidden }
                }
                delay(MicSessionCoordinator.WAKE_REARM_DELAY_MS)
                backoffMs = INITIAL_BACKOFF_MS
            } else if (readError && isActive) {
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
            }
        }
    }

    private fun launchAssistOverlayFromWake(postWakePcm: ByteArray? = null) {
        val intent = Intent(this, MimoreAssistActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP,
            )
            putExtra(MimoreAssistActivity.EXTRA_TRIGGER_SOURCE, MimoreAssistActivity.TRIGGER_WAKE_WORD)
            if (postWakePcm != null && postWakePcm.isNotEmpty()) {
                putExtra(MimoreAssistActivity.EXTRA_POST_WAKE_PCM, postWakePcm)
            }
        }
        runCatching { startActivity(intent) }
    }

    private fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun startForegroundMicCompat(notification: Notification): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        }.onFailure { err ->
            Log.w(TAG, "Unable to start microphone foreground service: ${err.message}")
        }.getOrDefault(false)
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
        private const val TAG = "MimoreWakeWordService"
        private const val CHANNEL_ID = "mimore_wake_word_channel"
        private const val NOTIFICATION_ID = 1002
        private const val INITIAL_BACKOFF_MS = 500L
        private const val MAX_BACKOFF_MS = 8_000L
        private const val PRE_ROLL_SAMPLES = (PcmWavUtil.SAMPLE_RATE_HZ * 0.4).toInt()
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
