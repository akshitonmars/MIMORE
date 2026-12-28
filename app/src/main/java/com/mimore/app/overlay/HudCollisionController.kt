package com.mimore.app.overlay

import android.content.Context
import android.graphics.Rect
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

/**
 * Coordinates smart bottom-to-top tap-collision avoidance so Mimore's bottom-anchored
 * Living Capsule never blocks composers, checkout buttons, or bottom nav bars.
 */
@Singleton
class HudCollisionController @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var currentBounds: Rect = Rect()

    @Volatile
    private var onDodgeToTop: (() -> Unit)? = null

    @Volatile
    private var onReturnToBottom: (() -> Unit)? = null

    private var returnTimerJob: Job? = null

    private val _isDodgedToTop = MutableStateFlow(false)
    val isDodgedToTop: StateFlow<Boolean> = _isDodgedToTop.asStateFlow()

    private val bufferPx: Int
        get() = (BUFFER_DP * context.resources.displayMetrics.density).roundToInt()

    fun setDodgeCallbacks(
        dodgeToTop: () -> Unit,
        returnToBottom: () -> Unit,
    ) {
        onDodgeToTop = dodgeToTop
        onReturnToBottom = returnToBottom
    }

    fun clearCallbacks() {
        returnTimerJob?.cancel()
        returnTimerJob = null
        onDodgeToTop = null
        onReturnToBottom = null
        currentBounds = Rect()
        _isDodgedToTop.value = false
    }

    fun updateHudBounds(bounds: Rect) {
        currentBounds = Rect(bounds)
    }

    fun getCurrentHudBounds(): Rect = Rect(currentBounds)

    fun getHudScreenRect(): Rect = Rect(currentBounds)

    /**
     * Checks whether [targetBounds] intersects the HUD's real screen rect (expanded by 20dp).
     * If intersecting while anchored at bottom, moves the collapsed pill to top, waits 150ms,
     * and schedules a debounced 2000ms return to bottom so rapid bottom taps never flicker.
     */
    suspend fun ensureClearForTarget(targetBounds: Rect?) {
        if (targetBounds == null || targetBounds.isEmpty) return
        val hud = currentBounds
        if (hud.isEmpty) return

        val expandedHud = Rect(
            hud.left - bufferPx,
            hud.top - bufferPx,
            hud.right + bufferPx,
            hud.bottom + bufferPx,
        )

        if (Rect.intersects(expandedHud, targetBounds)) {
            if (!_isDodgedToTop.value) {
                _isDodgedToTop.value = true
                onDodgeToTop?.invoke()
                delay(SETTLE_DELAY_MS)
            }
            scheduleDebouncedReturn()
        } else if (_isDodgedToTop.value) {
            scheduleDebouncedReturn()
        }
    }

    fun returnToBottomNow() {
        returnTimerJob?.cancel()
        returnTimerJob = null
        if (_isDodgedToTop.value) {
            _isDodgedToTop.value = false
            onReturnToBottom?.invoke()
        }
    }

    private fun scheduleDebouncedReturn() {
        returnTimerJob?.cancel()
        returnTimerJob = scope.launch {
            delay(RETURN_IDLE_MS)
            if (_isDodgedToTop.value) {
                _isDodgedToTop.value = false
                onReturnToBottom?.invoke()
            }
        }
    }

    companion object {
        const val BUFFER_DP = 20f
        const val SETTLE_DELAY_MS = 150L
        const val RETURN_IDLE_MS = 2000L
    }
}
