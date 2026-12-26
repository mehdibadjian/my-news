package dev.signalengine.core.aiedge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

data class DeviceHealthSnapshot(
    val thermalStatus: Int,
    val isThermalThrottled: Boolean,
    val thermalLabel: String,
    val batteryPercent: Int,
    val isCharging: Boolean,
    val lowBatteryWarning: Boolean,
)

class ThermalGovernor(private val context: Context) {

    private val appContext: Context = context.applicationContext
    private val powerManager: PowerManager? =
        appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val batteryManager: BatteryManager? =
        appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

    private val released = AtomicBoolean(false)

    private val _state = MutableStateFlow(readSnapshot())
    val state: StateFlow<DeviceHealthSnapshot> = _state.asStateFlow()

    private val thermalListener = PowerManager.OnThermalStatusChangedListener { status ->
        if (!released.get()) {
            _state.value = readSnapshot(overrideThermalStatus = status)
        }
    }

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!released.get()) {
                _state.value = readSnapshot(batteryIntent = intent)
            }
        }
    }

    init {
        try {
            powerManager?.addThermalStatusListener(thermalListener)
        } catch (_: Throwable) {
            // Safe fallback if PowerManager thermal service is unavailable in test environments.
        }
        try {
            ContextCompat.registerReceiver(
                appContext,
                batteryReceiver,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } catch (_: Throwable) {
            // Safe fallback if receiver registration is unavailable.
        }
    }

    fun currentSnapshot(): DeviceHealthSnapshot {
        val snapshot = readSnapshot()
        _state.value = snapshot
        return snapshot
    }

    suspend fun awaitCoolDownIfNeeded(
        thermalSafeMode: Boolean,
        maxWaitMs: Long = 15_000L,
    ): Boolean {
        if (!thermalSafeMode) return true
        val initial = currentSnapshot()
        if (!initial.isThermalThrottled) return true
        if (maxWaitMs <= 0L) return false

        val cooled = withTimeoutOrNull(maxWaitMs) {
            var settled = false
            while (!settled) {
                val latest = currentSnapshot()
                if (!latest.isThermalThrottled) {
                    settled = true
                } else {
                    // Wait either for a state update or a 1s poll interval.
                    withTimeoutOrNull(1_000L) {
                        state.first { !it.isThermalThrottled }
                    }
                    if (!currentSnapshot().isThermalThrottled) {
                        settled = true
                    }
                }
            }
            true
        }
        return cooled ?: !currentSnapshot().isThermalThrottled
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        try {
            powerManager?.removeThermalStatusListener(thermalListener)
        } catch (_: Throwable) {
        }
        try {
            appContext.unregisterReceiver(batteryReceiver)
        } catch (_: IllegalArgumentException) {
        } catch (_: Throwable) {
        }
    }

    private fun readSnapshot(
        overrideThermalStatus: Int? = null,
        batteryIntent: Intent? = null,
    ): DeviceHealthSnapshot {
        val thermalStatus = overrideThermalStatus ?: runCatching {
            powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
        }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)

        val isThrottled = thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE
        val thermalLabel = thermalStatusLabel(thermalStatus)

        val stickyIntent = batteryIntent ?: runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val batteryPercent = readBatteryPercent(stickyIntent)
        val isCharging = readIsCharging(stickyIntent)
        val lowBatteryWarning = !isCharging && batteryPercent in 0..LOW_BATTERY_THRESHOLD_PERCENT

        return DeviceHealthSnapshot(
            thermalStatus = thermalStatus,
            isThermalThrottled = isThrottled,
            thermalLabel = thermalLabel,
            batteryPercent = batteryPercent,
            isCharging = isCharging,
            lowBatteryWarning = lowBatteryWarning,
        )
    }

    private fun readBatteryPercent(intent: Intent?): Int {
        if (intent != null) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) {
                return ((level * 100f) / scale).toInt().coerceIn(0, 100)
            }
        }
        val prop = runCatching {
            batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        }.getOrDefault(-1)
        return if (prop in 0..100) prop else 100
    }

    private fun readIsCharging(intent: Intent?): Boolean {
        if (intent != null) {
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            if (status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            ) {
                return true
            }
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            if (plugged != 0) return true
        }
        return runCatching { batteryManager?.isCharging == true }.getOrDefault(false)
    }

    private fun thermalStatusLabel(status: Int): String = when (status) {
        PowerManager.THERMAL_STATUS_NONE -> "Nominal"
        PowerManager.THERMAL_STATUS_LIGHT -> "Warm"
        PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
        PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
        PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
        else -> "Unknown"
    }

    private companion object {
        const val LOW_BATTERY_THRESHOLD_PERCENT = 15
    }
}
