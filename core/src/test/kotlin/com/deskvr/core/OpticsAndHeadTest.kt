package com.deskvr.core

import com.deskvr.core.head.HeadHistory
import com.deskvr.core.head.HeadMath
import com.deskvr.core.head.HeadPosePredictor
import com.deskvr.core.head.Recenter
import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import com.deskvr.core.render.Distortion
import com.deskvr.core.render.EyeGeometry
import com.deskvr.core.render.Optics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpticsAndHeadTest {
    @Test fun viewFillsTheEyeAtItsHorizontalEdge() {
        // View size 1: the eye viewport's horizontal edge (r = 1) samples exactly the picture's edge.
        val fill = Optics.fill(0.34f, 0.55f, 1f)
        assertEquals(1f, Distortion.factor(1f, 0.34f, 0.55f) * fill, 1e-5f)
        // Smaller view sizes never magnify more, and the old look (no magnification) is the floor.
        assertTrue(Optics.fill(0.34f, 0.55f, 0.75f) > fill)
        assertEquals(1f, Optics.fill(0.34f, 0.55f, 0.5f), 1e-6f)
        // Lenses with no barrel correction need no magnification.
        assertEquals(1f, Optics.fill(0f, 0f, 1f), 1e-6f)
    }

    @Test fun settingsClampTheNewViewOptions() {
        val s = com.deskvr.core.config.DeskVrSettings(viewSize = 3f, cameraTurnDeg = 450).clamped()
        assertEquals(1f, s.viewSize, 0f)
        assertEquals(90, s.cameraTurnDeg)
        assertEquals(270, com.deskvr.core.config.DeskVrSettings(cameraTurnDeg = -90).clamped().cameraTurnDeg)
    }

    @Test fun distortionIsIdentityAtCentreAndGrowsOutward() {
        assertEquals(1f, Distortion.factor(0f, 0.34f, 0.55f), 1e-6f)
        assertEquals(1f + 0.34f + 0.55f, Distortion.factor(1f, 0.34f, 0.55f), 1e-6f)
        val (x, _) = Distortion.distort(0.5f, 0f, 0.34f, 0.55f)
        assertEquals(0.5f * (1f + 0.34f * 0.25f + 0.55f * 0.0625f), x, 1e-6f)
    }

    @Test fun undistortInvertsDistort() {
        for (p in listOf(0.1f to 0.2f, 0.5f to -0.3f, -0.7f to 0.6f)) {
            val (dx, dy) = Distortion.distort(p.first, p.second, 0.34f, 0.55f)
            val (ux, uy) = Distortion.undistort(dx, dy, 0.34f, 0.55f)
            assertEquals(p.first, ux, 1e-4f); assertEquals(p.second, uy, 1e-4f)
        }
    }

    @Test fun lensCentresFollowIpd() {
        // 0.14 m wide screen, 0.07 m IPD: lenses exactly at the centre of each half.
        val (l, r) = EyeGeometry.lensCentersU(0.07f, 0.14f)
        assertEquals(0.5f, l, 1e-6f); assertEquals(0.5f, r, 1e-6f)
        val (l2, r2) = EyeGeometry.lensCentersU(0.063f, 0.14f)
        assertTrue(l2 > 0.5f && r2 < 0.5f) // narrower IPD moves centres toward the middle of the phone
    }

    @Test fun predictionExtrapolatesConstantRotation() {
        val p = HeadPosePredictor()
        val rate = Math.toRadians(90.0).toFloat() // 90 deg/s yaw
        for (i in 0..10) {
            val t = i * 5_000_000L // 200 Hz samples
            p.addSample(Quat.fromYaw(rate * t / 1e9f), t)
        }
        val last = 50_000_000L
        val predicted = p.predict(last + 8_333_333L) // one 120 Hz frame ahead
        val expectedYaw = rate * (last + 8_333_333L) / 1e9f
        assertEquals(expectedYaw, predicted.yaw(), 1e-3f)
    }

    @Test fun predictionIsClampedAndStillWhenNotMoving() {
        val p = HeadPosePredictor(maxPredictNs = 20_000_000L)
        p.addSample(Quat.IDENTITY, 1); p.addSample(Quat.IDENTITY, 5_000_001)
        assertEquals(0f, p.predict(1_000_000_000L).angle(), 1e-5f)
    }

    @Test fun recenterResetsYawOnly() {
        val raw = Quat.fromYaw(1.0f) * Quat.fromAxisAngle(Vec3.RIGHT, 0.3f)
        val rc = Recenter(); rc.recenter(raw)
        val out = rc.apply(raw)
        assertEquals(0f, out.yaw(), 1e-4f)
        assertEquals(0.3f, out.pitch(), 1e-4f)
    }

    @Test fun sensorMatrixUprightLookingNorthIsIdentityHeading() {
        // Screen axes in sensor-world: x right = east, y up = world up (Z), z toward user = south (-Y).
        val r = floatArrayOf(
            1f, 0f, 0f,
            0f, 0f, -1f,
            0f, 1f, 0f,
        )
        val q = HeadMath.sensorScreenMatrixToGlWorld(r)
        val f = q.forward()
        assertEquals(0f, f.x, 1e-5f); assertEquals(0f, f.y, 1e-5f); assertEquals(-1f, f.z, 1e-5f)
    }

    @Test fun historyInterpolates() {
        val h = HeadHistory()
        h.add(Quat.fromYaw(0f), 0); h.add(Quat.fromYaw(1f), 1000)
        assertEquals(0.5f, h.at(500)!!.yaw(), 1e-4f)
        assertEquals(1f, h.at(5000)!!.yaw(), 1e-4f)
    }
}
