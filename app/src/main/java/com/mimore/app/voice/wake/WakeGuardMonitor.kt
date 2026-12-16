package com.mimore.app.voice.wake

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.os.BatteryManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.mimore.app.data.prefs.BackendConfigSource
import com.mimore.app.data.prefs.WakeWordMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

data class WakeGuardSnapshot(
    val shouldListen: Boolean = false,
    val statusText: String = "Shortcut button only",
    val inCall: Boolean = false,
    val inPocket: Boolean = false,
)

/**
 * Monitors battery mode, screen power state, proximity sensor (pocket guard),
 * and active phone calls so the always-on mic yields safely and saves battery.
 */
@Singleton
class WakeGuardMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val configSource: BackendConfigSource,
) : SensorEventListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val powerManager: PowerManager? get() = context.getSystemService(PowerManager::class.java)
    private val audioManager: AudioManager? get() = context.getSystemService(AudioManager::class.java)
    private val sensorManager: SensorManager? get() = context.getSystemService(SensorManager::class.java)
    private var proximitySensor: Sensor? = null

    @Volatile
    private var isMonitoring = false

    @Volatile
    private var isScreenInteractive = true

    @Volatile
    private var isCharging = false

    @Volatile
    private var isNearPocket = false

    @Volatile
    private var isEnrollmentRecording = false

    private val _guardState = MutableStateFlow(WakeGuardSnapshot())
    val guardState: StateFlow<WakeGuardSnapshot> = _guardState.asStateFlow()

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON -> isScreenInteractive = true
                Intent.ACTION_SCREEN_OFF -> isScreenInteractive = false
                Intent.ACTION_BATTERY_CHANGED -> {
                    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
                    isCharging = plugged != 0
                }
            }
            recompute()
        }
    }

    init {
        scope.launch {
            configSource.configFlow.collect { recompute() }
        }
        scope.launch {
            while (isActive) {
                if (isMonitoring) {
                    recompute()
                }
                delay(2_000L)
            }
        }
    }

    fun startMonitoring() {
        if (isMonitoring) {
            recompute()
            return
        }
        isMonitoring = true
        isScreenInteractive = powerManager?.isInteractive ?: true
        isCharging = readInitialChargingState()

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        ContextCompat.registerReceiver(context, systemReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        val sm = sensorManager
        val prox = sm?.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        proximitySensor = prox
        if (prox != null) {
            sm.registerListener(this, prox, SensorManager.SENSOR_DELAY_NORMAL)
        }
        recompute()
    }

    fun stopMonitoring() {
        if (!isMonitoring) return
        isMonitoring = false
        runCatching { context.unregisterReceiver(systemReceiver) }
        runCatching { sensorManager?.unregisterListener(this) }
        isNearPocket = false
        recompute()
    }

    override fun onSensorChanged(event: SensorEvent?) {
        val sensor = proximitySensor ?: return
        if (event?.sensor?.type != Sensor.TYPE_PROXIMITY) return
        val distance = event.values.firstOrNull() ?: return
        isNearPocket = distance < minOf(sensor.maximumRange, 3.0f)
        recompute()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    fun setEnrollmentPaused(paused: Boolean) {
        isEnrollmentRecording = paused
        recompute()
    }

    fun recompute() {
        val cfg = configSource.currentConfig()
        val mode = cfg.wakeWordMode
        val audioMode = audioManager?.mode ?: AudioManager.MODE_NORMAL
        val inCall = audioMode == AudioManager.MODE_IN_CALL ||
            audioMode == AudioManager.MODE_IN_COMMUNICATION ||
            audioMode == AudioManager.MODE_RINGTONE

        val pocketBlocked = cfg.proximityPocketGuard && isNearPocket

        val snapshot = when {
            isEnrollmentRecording -> WakeGuardSnapshot(false, "Paused for voice sample")
            mode == WakeWordMode.OFF -> WakeGuardSnapshot(false, "Wake word off")
            inCall -> WakeGuardSnapshot(false, "Paused during call", inCall = true)
            pocketBlocked -> WakeGuardSnapshot(false, "Paused in pocket", inPocket = true)
            mode == WakeWordMode.SCREEN_ON_ONLY && !isScreenInteractive ->
                WakeGuardSnapshot(false, "Paused while screen is off")
            mode == WakeWordMode.CHARGING_ONLY && !isCharging ->
                WakeGuardSnapshot(false, "Paused — charger disconnected")
            else -> WakeGuardSnapshot(true, "Listening for \"Hey Mimore\"")
        }
        _guardState.value = snapshot
    }

    private fun readInitialChargingState(): Boolean {
        val bm = context.getSystemService(BatteryManager::class.java)
        return bm?.isCharging == true
    }
}
