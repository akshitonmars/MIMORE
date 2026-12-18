package com.mimore.app.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

data class VoiceTelemetrySnapshot(
    val activeProvider: String = "",
    val lastTtfaMs: Long = 0L,
    val lastConnectMs: Long = 0L,
    val totalTurns: Int = 0,
    val interruptionCount: Int = 0,
    val fallbackCount: Int = 0,
    val lastFailureReason: String = "",
    val lastUpdatedAtMs: Long = 0L,
)

@Singleton
class VoiceTelemetryTracker @Inject constructor() {
    private val _snapshot = MutableStateFlow(VoiceTelemetrySnapshot())
    val snapshot: StateFlow<VoiceTelemetrySnapshot> = _snapshot.asStateFlow()

    fun recordTtfa(provider: String, ttfaMs: Long) {
        _snapshot.value = _snapshot.value.copy(
            activeProvider = provider,
            lastTtfaMs = ttfaMs.coerceAtLeast(0L),
            totalTurns = _snapshot.value.totalTurns + 1,
            lastUpdatedAtMs = System.currentTimeMillis(),
        )
    }

    fun recordLiveConnect(provider: String, connectMs: Long) {
        _snapshot.value = _snapshot.value.copy(
            activeProvider = provider,
            lastConnectMs = connectMs.coerceAtLeast(0L),
            lastUpdatedAtMs = System.currentTimeMillis(),
        )
    }

    fun recordInterruption() {
        _snapshot.value = _snapshot.value.copy(
            interruptionCount = _snapshot.value.interruptionCount + 1,
            lastUpdatedAtMs = System.currentTimeMillis(),
        )
    }

    fun recordFallback(fallbackProvider: String, reason: String) {
        _snapshot.value = _snapshot.value.copy(
            activeProvider = fallbackProvider,
            fallbackCount = _snapshot.value.fallbackCount + 1,
            lastFailureReason = reason.take(180),
            lastUpdatedAtMs = System.currentTimeMillis(),
        )
    }

    fun recordError(reason: String) {
        _snapshot.value = _snapshot.value.copy(
            lastFailureReason = reason.take(180),
            lastUpdatedAtMs = System.currentTimeMillis(),
        )
    }
}
