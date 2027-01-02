package com.deskvr.head

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.deskvr.core.head.HeadHistory
import com.deskvr.core.head.HeadMath
import com.deskvr.core.head.HeadPosePredictor
import com.deskvr.core.head.Recenter
import com.deskvr.core.math.Quat

/**
 * Head ROTATION tracking from TYPE_GAME_ROTATION_VECTOR (gyro + accelerometer, no magnetometer,
 * so no compass jumps) at SENSOR_DELAY_FASTEST on its own thread. Provides a predicted pose
 * about one frame ahead, a short history for hand tracking, and recentering.
 */
class HeadTracker(context: Context, private val displayRotation: () -> Int) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private var thread: HandlerThread? = null

    private val predictor = HeadPosePredictor()
    val history = HeadHistory()
    private val recenter = Recenter()

    private val rot = FloatArray(9)
    private val remapped = FloatArray(9)

    @Volatile var sampleRateHz = 0f
    /** Timestamp of the newest rotation sample (elapsedRealtime clock), for the performance report. */
    @Volatile var lastSampleNs = 0L
        private set
    @Volatile var lastRaw: Quat = Quat.IDENTITY
        private set
    private var sampleCount = 0
    private var rateWindowStart = 0L
    @Volatile private var recenterRequested = true

    val available: Boolean get() = sensor != null
    val sensorName: String get() = sensor?.name ?: "none"

    fun start() {
        if (sensor == null) { Log.e(TAG, "No rotation vector sensor"); return }
        val t = HandlerThread("deskvr-head").also { it.start() }
        thread = t
        sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_FASTEST, Handler(t.looper))
    }

    fun stop() {
        sm.unregisterListener(this)
        thread?.quitSafely(); thread = null
    }

    /** Makes the current head direction "forward" (yaw only). */
    fun requestRecenter() { recenterRequested = true }

    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rot, e.values)
        when (displayRotation()) {
            Surface.ROTATION_90 -> SensorManager.remapCoordinateSystem(rot, SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X, remapped)
            Surface.ROTATION_180 -> SensorManager.remapCoordinateSystem(rot, SensorManager.AXIS_MINUS_X, SensorManager.AXIS_MINUS_Y, remapped)
            Surface.ROTATION_270 -> SensorManager.remapCoordinateSystem(rot, SensorManager.AXIS_MINUS_Y, SensorManager.AXIS_X, remapped)
            else -> System.arraycopy(rot, 0, remapped, 0, 9)
        }
        val raw = HeadMath.sensorScreenMatrixToGlWorld(remapped)
        lastRaw = raw
        if (recenterRequested) { synchronized(recenter) { recenter.recenter(raw) }; recenterRequested = false }
        val q = synchronized(recenter) { recenter.apply(raw) }
        synchronized(predictor) { predictor.addSample(q, e.timestamp) }
        history.add(q, e.timestamp)
        lastSampleNs = e.timestamp

        sampleCount++
        if (rateWindowStart == 0L) rateWindowStart = e.timestamp
        val el = e.timestamp - rateWindowStart
        if (el > 1_000_000_000L) { sampleRateHz = sampleCount * 1e9f / el; sampleCount = 0; rateWindowStart = e.timestamp }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    /** Head orientation predicted [aheadNs] from now (elapsedRealtime clock, like sensor timestamps). */
    fun predicted(aheadNs: Long): Quat = synchronized(predictor) {
        predictor.predict(SystemClock.elapsedRealtimeNanos() + aheadNs)
    }

    fun current(): Quat = synchronized(predictor) { predictor.latest }

    companion object { private const val TAG = "DeskVR-Head" }
}
