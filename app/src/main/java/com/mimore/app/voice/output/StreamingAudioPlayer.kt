package com.mimore.app.voice.output

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import com.mimore.app.voice.audio.PcmWavUtil
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/**
 * Low-latency streaming PCM16 mono AudioTrack engine supporting instant hardware
 * barge-in cancellation, AudioFocus ducking, and live waveform amplitude reporting.
 */
@Singleton
class StreamingAudioPlayer @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val lock = Any()
    private val audioManager: AudioManager?
        get() = context.getSystemService(AudioManager::class.java)

    @Volatile
    private var audioTrack: AudioTrack? = null

    @Volatile
    private var activeSampleRateHz: Int = 0

    @Volatile
    private var totalFramesWritten: Long = 0L

    @Volatile
    private var stopped: Boolean = false

    @Volatile
    private var focusRequest: AudioFocusRequest? = null

    @Volatile
    var isPlayingAudio: Boolean = false
        private set

    @Volatile
    var currentPlaybackRms: Float = 0f
        private set

    private var onAmplitudeListener: ((Float) -> Unit)? = null
    private var onFocusLostListener: (() -> Unit)? = null

    fun startSession(
        sampleRateHz: Int = 24_000,
        onAmplitude: (Float) -> Unit = {},
        onAudioFocusLost: () -> Unit = {},
    ): Boolean = synchronized(lock) {
        stopped = false
        onAmplitudeListener = onAmplitude
        onFocusLostListener = onAudioFocusLost

        val existing = audioTrack
        if (existing != null && activeSampleRateHz == sampleRateHz && existing.state == AudioTrack.STATE_INITIALIZED) {
            if (existing.playState != AudioTrack.PLAYSTATE_PLAYING) {
                runCatching { existing.play() }
            }
            isPlayingAudio = true
            return true
        }

        releaseTrackLocked()
        requestFocusLocked()

        val minBuf = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(sampleRateHz / 5 * 2) // >= 200ms buffer
        val bufSize = (minBuf * 2).coerceAtLeast(16_384)

        val track = AudioTrack.Builder()
            .setAudioAttributes(assistantAudioAttributes())
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRateHz)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(bufSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track.release() }
            abandonFocusLocked()
            return false
        }

        audioTrack = track
        activeSampleRateHz = sampleRateHz
        totalFramesWritten = 0L
        runCatching { track.play() }
        isPlayingAudio = true
        return true
    }

    fun writePcm(pcmBytes: ByteArray): Boolean {
        if (stopped || pcmBytes.isEmpty()) return false
        val alignedLen = pcmBytes.size and 1.inv()
        if (alignedLen <= 0) return true

        val (rms, norm) = computePcm16RmsAndNorm(pcmBytes, alignedLen)
        currentPlaybackRms = rms
        onAmplitudeListener?.invoke(norm)

        val track = synchronized(lock) {
            if (stopped) return false
            audioTrack
        } ?: return false

        var offset = 0
        while (offset < alignedLen && !stopped) {
            val written = runCatching {
                track.write(pcmBytes, offset, alignedLen - offset, AudioTrack.WRITE_BLOCKING)
            }.getOrDefault(-1)
            if (written <= 0) return false
            offset += written
            totalFramesWritten += (written / 2).toLong()
        }
        return !stopped
    }

    suspend fun waitForDrain(maxWaitMs: Long = 15_000L) {
        val targetFrames = totalFramesWritten
        val sr = activeSampleRateHz.coerceAtLeast(16_000)
        if (stopped || targetFrames <= 0L) {
            currentPlaybackRms = 0f
            isPlayingAudio = false
            return
        }

        val startMs = System.currentTimeMillis()
        var lastHead = -1L
        var stalledSinceMs = startMs

        while (!stopped && System.currentTimeMillis() - startMs < maxWaitMs) {
            val track = audioTrack ?: break
            val head = runCatching { track.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(targetFrames)
            if (head >= targetFrames) break
            if (head != lastHead) {
                lastHead = head
                stalledSinceMs = System.currentTimeMillis()
            } else if (System.currentTimeMillis() - stalledSinceMs > 1_200L) {
                break
            }
            val remainingMs = ((targetFrames - head) * 1000L / sr).coerceIn(20L, 60L)
            delay(remainingMs)
        }
        currentPlaybackRms = 0f
        isPlayingAudio = false
        onAmplitudeListener?.invoke(0.04f)
    }

    fun flushForTurnReset() = synchronized(lock) {
        currentPlaybackRms = 0f
        isPlayingAudio = false
        totalFramesWritten = 0L
        audioTrack?.let { track ->
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                }
                track.flush()
                if (!stopped) {
                    track.play()
                }
            }
        }
        onAmplitudeListener?.invoke(0.04f)
    }

    fun stopImmediate() = synchronized(lock) {
        stopped = true
        currentPlaybackRms = 0f
        isPlayingAudio = false
        totalFramesWritten = 0L
        releaseTrackLocked()
        abandonFocusLocked()
        onAmplitudeListener?.invoke(0.04f)
    }

    fun releaseSession() = synchronized(lock) {
        stopped = true
        currentPlaybackRms = 0f
        isPlayingAudio = false
        totalFramesWritten = 0L
        releaseTrackLocked()
        abandonFocusLocked()
        onAmplitudeListener = null
        onFocusLostListener = null
    }

    private fun releaseTrackLocked() {
        audioTrack?.let { track ->
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                }
                track.flush()
                track.stop()
            }
            runCatching { track.release() }
        }
        audioTrack = null
        activeSampleRateHz = 0
    }

    private fun requestFocusLocked() {
        if (focusRequest != null) return
        val am = audioManager ?: return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(assistantAudioAttributes())
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    onFocusLostListener?.invoke()
                }
            }
            .build()
        focusRequest = req
        runCatching { am.requestAudioFocus(req) }
    }

    private fun abandonFocusLocked() {
        val am = audioManager ?: return
        val req = focusRequest ?: return
        focusRequest = null
        runCatching { am.abandonAudioFocusRequest(req) }
    }

    companion object {
        fun assistantAudioAttributes(): AudioAttributes {
            return AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        }

        internal fun computePcm16RmsAndNorm(pcmBytes: ByteArray, lengthBytes: Int = pcmBytes.size): Pair<Float, Float> {
            val sampleCount = lengthBytes / 2
            if (sampleCount <= 0) return 0f to 0f
            val bb = ByteBuffer.wrap(pcmBytes, 0, sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN)
            var sumSq = 0.0
            for (i in 0 until sampleCount) {
                val s = bb.short.toDouble()
                sumSq += s * s
            }
            val rms = sqrt(sumSq / sampleCount).toFloat()
            val norm = ((rms - 180f) / 3800f).coerceIn(0f, 1f)
            return rms to norm
        }

        fun alignEvenPcmChunk(
            incoming: ByteArray,
            length: Int,
            pendingByte: Byte?,
        ): Pair<ByteArray, Byte?> {
            if (length <= 0) return ByteArray(0) to pendingByte
            val total = length + if (pendingByte != null) 1 else 0
            val hasResidual = (total and 1) == 1
            val usableTotal = total - if (hasResidual) 1 else 0
            val out = ByteArray(usableTotal)
            var writeIdx = 0
            if (pendingByte != null && usableTotal > 0) {
                out[0] = pendingByte
                writeIdx = 1
            }
            val copyFromIncoming = usableTotal - writeIdx
            if (copyFromIncoming > 0) {
                System.arraycopy(incoming, 0, out, writeIdx, copyFromIncoming)
            }
            val nextResidual = if (hasResidual) incoming[length - 1] else null
            return out to nextResidual
        }
    }
}
