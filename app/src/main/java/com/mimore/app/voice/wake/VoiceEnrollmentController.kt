package com.mimore.app.voice.wake

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.voice.audio.PcmWavUtil
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class EnrollmentUiState(
    val collectedCount: Int = 0,
    val isRecording: Boolean = false,
    val isTestingWakeWord: Boolean = false,
    val amplitudeNorm: Float = 0.04f,
    val ambientFeedback: String = "Tap Record and say \"Hey Mimore\" 4 times.",
    val enrollmentComplete: Boolean = false,
    val testResultMessage: String = "",
)

/**
 * Guides interactive 4-sample "Hey Mimore" recording on device, reports ambient noise,
 * computes/stores the encrypted local voiceprint, and provides a live wake-word test.
 */
@Singleton
class VoiceEnrollmentController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val configSource: BackendConfigSource,
    private val wakeGuardMonitor: WakeGuardMonitor,
    private val wakeWordDetector: WakeWordDetector,
    private val speakerVerifier: SpeakerVerifier,
) {
    private val capturedSamples = mutableListOf<ShortArray>()

    private val _state = MutableStateFlow(
        EnrollmentUiState(
            enrollmentComplete = configSource.currentConfig().hasVoiceprint,
        ),
    )
    val state: StateFlow<EnrollmentUiState> = _state.asStateFlow()

    fun refreshInitialState() {
        val hasVp = configSource.currentConfig().hasVoiceprint
        _state.value = _state.value.copy(
            collectedCount = if (hasVp && capturedSamples.isEmpty()) 4 else capturedSamples.size,
            enrollmentComplete = hasVp,
        )
    }

    fun resetSamples() {
        capturedSamples.clear()
        _state.value = EnrollmentUiState(
            collectedCount = 0,
            ambientFeedback = "Tap Record and say \"Hey Mimore\" 4 times.",
            enrollmentComplete = false,
            testResultMessage = "",
        )
    }

    suspend fun recordNextSample() {
        if (_state.value.isRecording || _state.value.isTestingWakeWord) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            _state.value = _state.value.copy(ambientFeedback = "Microphone permission required first.")
            return
        }

        if (capturedSamples.size >= 4) {
            capturedSamples.clear()
        }

        _state.value = _state.value.copy(
            isRecording = true,
            ambientFeedback = "Listening… say \"Hey Mimore\"",
            testResultMessage = "",
        )

        val pcm = captureFixedDuration(durationMs = 1_850L)
        if (pcm.isEmpty()) {
            _state.value = _state.value.copy(
                isRecording = false,
                amplitudeNorm = 0.04f,
                ambientFeedback = "Mic unavailable — try again.",
            )
            return
        }

        val noise = speakerVerifier.checkAmbientNoise(pcm)
        val peak = PcmWavUtil.peakAbs(pcm)
        if (peak < 750) {
            _state.value = _state.value.copy(
                isRecording = false,
                amplitudeNorm = 0.04f,
                ambientFeedback = "Sample was too quiet — speak a bit closer.",
            )
            return
        }

        capturedSamples += pcm
        val count = capturedSamples.size
        if (count < 4) {
            _state.value = _state.value.copy(
                isRecording = false,
                amplitudeNorm = 0.04f,
                collectedCount = count,
                ambientFeedback = "${noise.label} ($count/4 captured)",
            )
        } else {
            val res = speakerVerifier.enrollFromSamples(capturedSamples)
            _state.value = _state.value.copy(
                isRecording = false,
                amplitudeNorm = 0.04f,
                collectedCount = if (res.success) 4 else 0,
                enrollmentComplete = res.success,
                ambientFeedback = res.message,
            )
            if (!res.success) capturedSamples.clear()
        }
    }

    suspend fun testWakeWordLive() {
        if (_state.value.isRecording || _state.value.isTestingWakeWord) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            _state.value = _state.value.copy(testResultMessage = "Grant Microphone permission first.")
            return
        }

        _state.value = _state.value.copy(
            isTestingWakeWord = true,
            testResultMessage = "Say \"Hey Mimore\" now…",
        )

        val pcm = captureFixedDuration(durationMs = 2_000L)
        if (pcm.isEmpty()) {
            _state.value = _state.value.copy(
                isTestingWakeWord = false,
                amplitudeNorm = 0.04f,
                testResultMessage = "Could not open microphone.",
            )
            return
        }

        val ring = RollingPcmRingBuffer(pcm.size.coerceAtLeast(16_000))
        ring.append(pcm)
        wakeWordDetector.resetCooldown()
        val cfg = configSource.currentConfig()
        val wake = wakeWordDetector.evaluateRollingWindow(ring, cfg.wakeSensitivity)
        val speaker = speakerVerifier.verifySpeaker(pcm, cfg.voiceMatchStrictness)

        val message = when {
            wake.detected && speaker.matched ->
                "Matched! \"Hey Mimore\" recognized (${(speaker.similarity * 100).toInt()}% voice match, ${speaker.latencyMs}ms)."
            !wake.detected ->
                "Phrase cadence didn't trigger yet — try speaking clearly: \"Hey Mimore\"."
            else ->
                "Wake word heard, but voice match (${(speaker.similarity * 100).toInt()}%) fell below ${(speaker.threshold * 100).toInt()}%."
        }

        _state.value = _state.value.copy(
            isTestingWakeWord = false,
            amplitudeNorm = 0.04f,
            testResultMessage = message,
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun captureFixedDuration(durationMs: Long): ShortArray = withContext(Dispatchers.IO) {
        wakeGuardMonitor.setEnrollmentPaused(true)
        val sampleRate = PcmWavUtil.SAMPLE_RATE_HZ
        val totalSamples = ((sampleRate * durationMs) / 1000L).toInt()
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(sampleRate / 2)

        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2,
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            wakeGuardMonitor.setEnrollmentPaused(false)
            return@withContext ShortArray(0)
        }

        val out = ShortArray(totalSamples)
        val chunk = ShortArray(512)
        var written = 0
        try {
            record.startRecording()
            while (coroutineContext.isActive && written < totalSamples) {
                val need = (totalSamples - written).coerceAtMost(chunk.size)
                val read = record.read(chunk, 0, need)
                if (read <= 0) break
                chunk.copyInto(out, written, 0, read)
                written += read
                val (_, norm) = PcmWavUtil.computeRmsAndNorm(chunk, read)
                _state.value = _state.value.copy(amplitudeNorm = norm)
            }
        } finally {
            runCatching {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    record.stop()
                }
            }
            runCatching { record.release() }
            wakeGuardMonitor.setEnrollmentPaused(false)
        }
        if (written < totalSamples / 2) ShortArray(0) else out.copyOf(written)
    }
}
