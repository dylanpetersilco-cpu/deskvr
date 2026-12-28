package com.deskvr.core

import com.deskvr.core.head.HeadPosePredictor
import com.deskvr.core.math.Quat
import com.deskvr.core.render.FrameGate
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * DECISIONS 143: why the world "bent as he moved". A model of a natural look-around (head yaw 30 degrees each way,
 * 0.8 turns a second, up to ~150 deg/s), shown at 120 Hz.
 *
 * Old: the view turned with the camera's orientation: one sample every 33 ms, ready ~60 ms after it was taken
 * (the code's own note says the camera picture runs 50-100 ms behind the sensor). Every world-fixed thing on view
 * (screens, places, the dock) is then off by how far the head moved since that picture: it is dragged along with
 * each turn and catches up after, in 30 Hz steps.
 * New: the view turns with the motion sensor (200 Hz, ~5 ms to arrive) through the app's own HeadPosePredictor.
 */
class ViewLagTest {
    private fun yawAt(tNs: Long): Float = (30.0 * PI / 180.0 * sin(2.0 * PI * 0.8 * tNs / 1e9)).toFloat()
    private fun deg(a: Float) = Math.toDegrees(a.toDouble()).toFloat()

    @Test fun cameraDrivenViewDragsTheWorldSensorDrivenViewDoesNot() {
        val frameNs = 1_000_000_000L / 120
        val sensorStepNs = 5_000_000L
        val sensorDelayNs = 5_000_000L
        val camStepNs = 33_333_333L
        val camDelayNs = 60_000_000L
        val predictor = HeadPosePredictor()
        var nextSensor = 0L
        var oldMax = 0f; var newMax = 0f; var oldMean = 0.0; var newMean = 0.0; var n = 0
        var t = 1_000_000_000L
        while (nextSensor <= t) { predictor.addSample(Quat.fromYaw(yawAt(nextSensor)), nextSensor); nextSensor += sensorStepNs }
        while (t < 6_000_000_000L) {
            // Sensor samples that have arrived by now.
            while (nextSensor + sensorDelayNs <= t) { predictor.addSample(Quat.fromYaw(yawAt(nextSensor)), nextSensor); nextSensor += sensorStepNs }
            val shownAt = t + frameNs
            val truth = Quat.fromYaw(yawAt(shownAt))
            // Newest camera picture already available: taken at a multiple of camStepNs, ready camDelayNs later.
            val camTaken = ((t - camDelayNs) / camStepNs) * camStepNs
            val oldView = Quat.fromYaw(yawAt(camTaken))
            val newView = predictor.predict(shownAt)
            val eOld = deg(FrameGate.angle(truth, oldView)); val eNew = deg(FrameGate.angle(truth, newView))
            oldMax = maxOf(oldMax, eOld); newMax = maxOf(newMax, eNew); oldMean += eOld; newMean += eNew; n++
            t += frameNs
        }
        println("ViewLag model: world slips with each turn, camera-driven view: max %.1f deg, mean %.1f deg; sensor-driven: max %.2f deg, mean %.2f deg"
            .format(oldMax, oldMean / n, newMax, newMean / n))
        assertTrue("old view should drag the world by several degrees, was $oldMax", oldMax > 8f)
        assertTrue("sensor view should hold the world within a degree, was $newMax", newMax < 1f)
    }
}
