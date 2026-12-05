package com.deskvr.perf

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat

/** PowerManager thermal status + headroom. */
class ThermalMonitor(context: Context) {
    private val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val executor = ContextCompat.getMainExecutor(context)
    @Volatile var status: Int = pm.currentThermalStatus
        private set
    private val listener = PowerManager.OnThermalStatusChangedListener { status = it }

    fun start() = pm.addThermalStatusListener(executor, listener)
    fun stop() = pm.removeThermalStatusListener(listener)

    /** Forecast headroom (1.0 = throttling), or NaN if unsupported. Call at most ~once per second. */
    fun headroom(): Float = if (Build.VERSION.SDK_INT >= 30) pm.getThermalHeadroom(10) else Float.NaN

    val sustainedSupported: Boolean get() = pm.isSustainedPerformanceModeSupported
}
