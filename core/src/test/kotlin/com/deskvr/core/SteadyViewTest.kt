package com.deskvr.core

import com.deskvr.core.head.NeckModel
import com.deskvr.core.head.YawDriftCorrector
import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class SteadyViewTest {
    private fun deg(r: Float) = Math.toDegrees(r.toDouble()).toFloat()

    /** The sensor drifts 3 degrees a minute; with the corrector the view stays on the room (camera) heading. */
    @Test fun sensorDriftIsRemovedWhileStill() {
        val c = YawDriftCorrector()
        val dt = 1f / 120f
        var worst = 0f
        for (i in 0 until 120 * 300) {            // 5 minutes
            val t = i * dt
            val trueYaw = if ((t % 20f) < 2f) 0.6f * sin((t % 20f) / 2f * PI.toFloat()) else 0f   // a look round every 20 s
            val drift = Math.toRadians(3.0 * t / 60.0).toFloat()
            val sensor = Quat.fromYaw(trueYaw + drift)
            val camera = Quat.fromYaw(trueYaw)        // late, but while still it's right
            val view = c.apply(sensor, camera, dt)
            if (t > 30f && (t % 20f) > 4f) worst = maxOf(worst, abs(deg(view.yaw() - trueYaw)))
        }
        println("SteadyView: 15 degrees of sensor drift over 5 min, view heading off by at most %.2f deg while still".format(worst))
        assertTrue("view stays on the room heading, was $worst", worst < 0.5f)
    }

    /** Turning 150 deg/s with a 70 ms late camera position: near things (0.6 m) no longer swim. */
    @Test fun turningDoesNotSwingTheHeadPositionLate() {
        var oldMax = 0f; var newMax = 0f
        val lagS = 0.07f
        var t = 0f
        while (t < 4f) {
            val yaw = { s: Float -> (0.5 * sin(2 * PI * 0.8 * s)).toFloat() }
            val now = Quat.fromYaw(yaw(t)); val late = Quat.fromYaw(yaw(t - lagS))
            val trueEye = now.rotate(NeckModel.NECK)
            val lateCam = late.rotate(NeckModel.NECK)          // what ARCore reports now
            val oldErr = (lateCam - trueEye).length()
            val newErr = (NeckModel.headPosition(lateCam, late, now) - trueEye).length()
            oldMax = maxOf(oldMax, oldErr); newMax = maxOf(newMax, newErr)
            t += 1f / 120f
        }
        val atDock = { e: Float -> deg(kotlin.math.atan(e / 0.6f)) }
        println("NeckModel: eye position late by up to %.1f cm (%.2f deg at 0.6 m) before, %.2f cm after".format(oldMax * 100, atDock(oldMax), newMax * 100))
        assertTrue(oldMax > 0.01f)
        assertTrue(newMax < 0.0005f)
    }

    @Test fun stillHeadKeepsPosition() {
        val q = Quat.fromYaw(0.3f)
        val p = Vec3(0.1f, 0f, -0.05f)
        assertTrue((NeckModel.headPosition(p, q, q) - p).length() < 1e-6f)
    }
}
