package com.mimore.app.voice.live

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import com.mimore.app.voice.audio.PcmWavUtil
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Full-duplex microphone capture engine for real-time voice conversations.
 * Uses VOICE_COMMUNICATION + hardware AcousticEchoCanceler & NoiseSuppressor
 * so Mimore can listen continuously and support instant barge-in while speaking.
 */
@Singleton
class DuplexAudioEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var captureJob: Job? = null

    @Volatile
    private var activeStopFlag: Boolean = false

    fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun startStreaming(
        sampleRateHz: Int = 16_000,
        postWakePcm: ByteArray? = null,
        onFrame: (pcmBytes: ByteArray, rms: Float, amplitudeNorm: Float, hasHardwareAec: Boolean) -> Unit,
        onError: (String) -> Unit = {},
    ) {
        stopStreaming()
        if (!hasMicPermission()) {
            onError("Microphone permission is needed for voice.")
            return
        }

        activeStopFlag = false
        captureJob = scope.launch {
            val frameSamples = ((sampleRateHz * 32) / 1000).coerceAtLeast(320) // 32ms frames
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRateHz,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(frameSamples * 6)

            val record = openBestAudioRecord(sampleRateHz, minBuf * 2)
            if (record == null) {
                onError("Unable to initialize microphone for real-time voice.")
                return@launch
            }

            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            val hasAec = runCatching {
                if (AcousticEchoCanceler.isAvailable()) {
                    aec = AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
                    aec?.enabled == true
                } else {
                    false
                }
            }.getOrDefault(false)

            runCatching {
                if (NoiseSuppressor.isAvailable()) {
                    ns = NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true }
                }
            }

            if (postWakePcm != null && postWakePcm.isNotEmpty() && sampleRateHz == 16_000) {
                onFrame(postWakePcm, 900f, 0.25f, hasAec)
            }

            val shortBuf = ShortArray(frameSamples)
            try {
                record.startRecording()
                while (isActive && !activeStopFlag) {
                    val read = record.read(shortBuf, 0, frameSamples)
                    if (read <= 0) break
                    val (rms, norm) = PcmWavUtil.computeRmsAndNorm(shortBuf, read)
                    val bytes = PcmWavUtil.shortsToLittleEndianBytes(shortBuf, read)
                    onFrame(bytes, rms, norm, hasAec)
                }
            } catch (t: Throwable) {
                if (!activeStopFlag) {
                    onError(t.message ?: "Microphone capture stopped unexpectedly")
                }
            } finally {
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching {
                    if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        record.stop()
                    }
                }
                runCatching { record.release() }
            }
        }
    }

    fun stopStreaming() {
        activeStopFlag = true
        captureJob?.cancel()
        captureJob = null
    }

    @SuppressLint("MissingPermission")
    private fun openBestAudioRecord(sampleRateHz: Int, bufferBytes: Int): AudioRecord? {
        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )
        for (src in sources) {
            val candidate = runCatching {
                AudioRecord(
                    src,
                    sampleRateHz,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes,
                )
            }.getOrNull()
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                return candidate
            }
            runCatching { candidate?.release() }
        }
        return null
    }
}
