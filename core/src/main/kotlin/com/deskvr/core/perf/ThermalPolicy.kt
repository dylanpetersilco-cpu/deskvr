package com.deskvr.core.perf

/** Mirrors android.os.PowerManager THERMAL_STATUS_* values. */
object ThermalStatus {
    const val NONE = 0; const val LIGHT = 1; const val MODERATE = 2; const val SEVERE = 3
    const val CRITICAL = 4; const val EMERGENCY = 5; const val SHUTDOWN = 6

    fun name(s: Int) = when (s) {
        NONE -> "OK"; LIGHT -> "Warm"; MODERATE -> "Hot"; SEVERE -> "Very hot"
        CRITICAL -> "Critical"; EMERGENCY -> "Emergency"; SHUTDOWN -> "Shutdown"; else -> "Unknown"
    }
}

enum class ThermalAction { NONE, SHOW_WARNING, OFFER_LOW_POWER, FORCE_LOW_POWER }

object ThermalPolicy {
    fun actionFor(status: Int, lowPowerOn: Boolean): ThermalAction = when {
        status >= ThermalStatus.CRITICAL -> if (lowPowerOn) ThermalAction.SHOW_WARNING else ThermalAction.FORCE_LOW_POWER
        status >= ThermalStatus.MODERATE -> if (lowPowerOn) ThermalAction.SHOW_WARNING else ThermalAction.OFFER_LOW_POWER
        status >= ThermalStatus.LIGHT -> ThermalAction.SHOW_WARNING
        else -> ThermalAction.NONE
    }
}

/** Decides whether an off-view screen may update this frame (~10 fps when out of view). */
class UpdateThrottle(private val offViewIntervalMs: Long = 100) {
    private var lastMs = Long.MIN_VALUE / 2
    fun shouldUpdate(inView: Boolean, nowMs: Long): Boolean {
        if (inView || nowMs - lastMs >= offViewIntervalMs) { lastMs = nowMs; return true }
        return false
    }
}

/** Rolling FPS counter. */
class FpsCounter(private val windowMs: Long = 1000) {
    private var count = 0
    private var windowStart = -1L
    var fps = 0f
        private set

    fun frame(nowMs: Long) {
        if (windowStart < 0) windowStart = nowMs
        count++
        val el = nowMs - windowStart
        if (el >= windowMs) { fps = count * 1000f / el; count = 0; windowStart = nowMs }
    }
}
