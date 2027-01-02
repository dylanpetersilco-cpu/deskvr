package com.deskvr.env

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.deskvr.core.env.DoubleTapDetector
import kotlin.math.sqrt

/**
 * Listens for a double-tap on the goggles (core.env.DoubleTapDetector) on its own sensor thread, at the
 * accelerometer's fastest rate (a tap lasts ~20-40 ms). [onDoubleTap] is called on that thread.
 * Every single tap is logged with its size ("Tap: 7.4 m/s2") so the threshold can be tuned on the real goggles.
 */
class TapSensor(context: Context, private val onDoubleTap: () -> Unit) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    val detector = DoubleTapDetector().apply {
        onTap = { peak, _ -> Log.i(TAG, String.format(java.util.Locale.US, "Tap: %.1f m/s2", peak)) }
    }
    private var thread: HandlerThread? = null

    fun start() {
        if (accel == null || thread != null) return
        val t = HandlerThread("deskvr-taps").also { it.start() }
        thread = t
        val h = Handler(t.looper)
        detector.reset()
        sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_FASTEST, h)
        gyro?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, h) }
    }

    fun stop() {
        sm.unregisterListener(this)
        thread?.quitSafely()
        thread = null
    }

    override fun onSensorChanged(e: SensorEvent) {
        val tMs = e.timestamp / 1_000_000L
        when (e.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> detector.onTurnRate(sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]), tMs)
            Sensor.TYPE_ACCELEROMETER -> if (detector.onAccel(e.values[0], e.values[1], e.values[2], tMs)) {
                Log.i(TAG, "Double tap on the headset")
                onDoubleTap()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object { private const val TAG = "DeskVR-Taps" }
}
