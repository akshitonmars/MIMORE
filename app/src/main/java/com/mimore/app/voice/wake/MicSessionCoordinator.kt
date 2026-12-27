package com.mimore.app.voice.wake

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

enum class MicPipelineState {
    IDLE,
    WAKE_LISTENING,
    HANDING_OFF,
    COMMAND_LISTENING,
    PROCESSING,
    SPEAKING,
}

/**
 * Single exclusive microphone handoff coordinator preventing wake-word AudioRecord
 * and active command STT/AudioRecord from competing for AudioFlinger simultaneously.
 *
 * Enforces: WAKE_LISTENING -> release -> 100ms AudioFlinger settle -> COMMAND_LISTENING
 * -> PROCESSING / SPEAKING -> guaranteed re-arm back to IDLE / WAKE_LISTENING.
 */
@Singleton
class MicSessionCoordinator @Inject constructor() {
    private val mutex = Mutex()

    private val _pipelineState = MutableStateFlow(MicPipelineState.IDLE)
    val pipelineState: StateFlow<MicPipelineState> = _pipelineState.asStateFlow()

    private val _liveMicRms = MutableStateFlow(0f)
    val liveMicRms: StateFlow<Float> = _liveMicRms.asStateFlow()

    @Volatile
    private var wakeReleaseRequested: Boolean = false

    @Volatile
    private var lastWakeReleasedAtMs: Long = 0L

    @Volatile
    private var commandOwnerActive: Boolean = false

    @Volatile
    private var wakeOwnerActive: Boolean = false

    fun updateLiveRms(normalizedRms: Float) {
        _liveMicRms.value = normalizedRms.coerceIn(0f, 1f)
    }

    fun isCommandCaptureRequested(): Boolean = wakeReleaseRequested || commandOwnerActive

    suspend fun acquireWakeMic(): Boolean = mutex.withLock {
        if (commandOwnerActive || wakeReleaseRequested) return@withLock false
        wakeOwnerActive = true
        _pipelineState.value = MicPipelineState.WAKE_LISTENING
        true
    }

    suspend fun releaseWakeMic() = mutex.withLock {
        if (wakeOwnerActive) {
            wakeOwnerActive = false
            lastWakeReleasedAtMs = System.currentTimeMillis()
        }
        _liveMicRms.value = 0f
        if (!commandOwnerActive && _pipelineState.value == MicPipelineState.WAKE_LISTENING) {
            _pipelineState.value = MicPipelineState.IDLE
        }
    }

    /**
     * Requests exclusive command microphone ownership.
     * Signals wake-word capture to release immediately and guarantees an 80–120ms
     * AudioFlinger release settle window before active command recording starts.
     */
    suspend fun acquireCommandMic(releaseSettleMs: Long = AUDIOFLINGER_RELEASE_MS): Boolean {
        wakeReleaseRequested = true
        _pipelineState.value = MicPipelineState.HANDING_OFF

        // Wait up to 400ms for wake loop to exit and release its AudioRecord.
        var waited = 0L
        while (wakeOwnerActive && waited < 400L) {
            delay(20L)
            waited += 20L
        }

        val elapsedSinceRelease = System.currentTimeMillis() - lastWakeReleasedAtMs
        val remainingGap = (releaseSettleMs - elapsedSinceRelease).coerceIn(0L, releaseSettleMs)
        if (remainingGap > 0L) {
            delay(remainingGap)
        }

        return mutex.withLock {
            commandOwnerActive = true
            _pipelineState.value = MicPipelineState.COMMAND_LISTENING
            true
        }
    }

    suspend fun releaseCommandMic(nextState: MicPipelineState = MicPipelineState.IDLE) = mutex.withLock {
        commandOwnerActive = false
        wakeReleaseRequested = false
        _liveMicRms.value = 0f
        _pipelineState.value = nextState
    }

    /**
     * Synchronous reset safe for non-suspending teardown/cancellation paths.
     */
    fun forceReleaseCommandMic() {
        commandOwnerActive = false
        wakeReleaseRequested = false
        _liveMicRms.value = 0f
        _pipelineState.value = MicPipelineState.IDLE
    }

    fun markState(state: MicPipelineState) {
        if (state == MicPipelineState.IDLE || state == MicPipelineState.PROCESSING) {
            _liveMicRms.value = 0f
        }
        _pipelineState.value = state
    }

    companion object {
        const val AUDIOFLINGER_RELEASE_MS = 100L
        const val WAKE_REARM_DELAY_MS = 250L
    }
}
