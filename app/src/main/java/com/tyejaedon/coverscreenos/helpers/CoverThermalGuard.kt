package com.tyejaedon.coverscreenos.helpers

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Monitors device thermal status and battery temperature to throttle GPU-heavy cover effects
 * (Haze blur, animated GIF/video wallpapers) when the device runs hot.
 */
object CoverThermalGuard {
    const val DEFAULT_THERMAL_THRESHOLD_CELSIUS = 41.0f

    private val _isThrottled = MutableStateFlow(false)
    val isThrottled: StateFlow<Boolean> = _isThrottled.asStateFlow()

    internal fun shouldThrottleEffects(
        thermalStatus: Int,
        batteryTempTenthsC: Int,
        thresholdCelsius: Float = DEFAULT_THERMAL_THRESHOLD_CELSIUS,
    ): Boolean {
        if (thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE) return true
        if (batteryTempTenthsC > 0 && (batteryTempTenthsC / 10f) >= thresholdCelsius) return true
        return false
    }

    fun evaluate(
        context: Context,
        thresholdCelsius: Float = DEFAULT_THERMAL_THRESHOLD_CELSIUS,
    ): Boolean {
        val appContext = context.applicationContext
        val powerManager = appContext.getSystemService(PowerManager::class.java)
        val thermalStatus = runCatching { powerManager?.currentThermalStatus }.getOrNull()
            ?: PowerManager.THERMAL_STATUS_NONE
        val batteryIntent = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val tempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val throttled = shouldThrottleEffects(thermalStatus, tempTenths, thresholdCelsius)
        _isThrottled.value = throttled
        return throttled
    }
}
