package com.deskvr.core

import com.deskvr.core.head.PositionFusion
import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * With position tracking the view uses ARCore's camera orientation turned by PositionFusion's heading
 * offset. That only lines up with the rotation sensor's world if ARCore's heading (from the camera's z
 * axis) and DeskVR's Quat.yaw() measure the same angle the same way.
 */
class CameraSyncedHeadTest {
    @Test fun arHeadingMatchesDeskVrYaw() {
        for (yaw in listOf(-2.5f, -1f, 0f, 0.3f, 1.2f, 2.9f)) for (pitch in listOf(-0.4f, 0f, 0.5f)) {
            val q = Quat.fromYaw(yaw) * Quat.fromAxisAngle(Vec3.RIGHT, pitch)
            val z = q.rotate(Vec3(0f, 0f, 1f))
            val arYaw = PositionFusion.yawFromZAxis(floatArrayOf(z.x, z.y, z.z))
            assertEquals("yaw $yaw pitch $pitch", PositionFusion.wrap(q.yaw()), PositionFusion.wrap(arYaw), 1e-3f)
        }
    }

    @Test fun headingOffsetMapsArOrientationOntoTheSensorWorld() {
        val f = PositionFusion()
        val sensorYaw = 0.8f
        val arQ = Quat.fromYaw(-0.4f) * Quat.fromAxisAngle(Vec3.RIGHT, 0.2f) // same head, ARCore's own heading
        val z = arQ.rotate(Vec3(0f, 0f, 1f))
        f.update(Vec3.ZERO, PositionFusion.yawFromZAxis(floatArrayOf(z.x, z.y, z.z)), sensorYaw, 0.016f)
        val mapped = (Quat.fromYaw(f.headingOffset) * arQ).normalized()
        assertEquals(sensorYaw, mapped.yaw(), 1e-3f)
        assertEquals(arQ.pitch(), mapped.pitch(), 1e-3f)
    }

    @Test fun theRoomDoesNotTurnWhileYouTurnYourHead() {
        val f = PositionFusion()
        f.update(Vec3.ZERO, 0f, 0f, 0.016f)
        val start = f.headingOffset
        // Turning at 1.5 rad/s with the sensor 80 ms ahead of the camera: the difference reads 0.12 rad.
        var yaw = 0f
        repeat(40) { yaw += 1.5f * 0.016f; f.update(Vec3.ZERO, yaw - 0.12f, yaw, 0.016f) }
        assertEquals(start, f.headingOffset, 1e-4f)
        // Still again: for the first second the two settle (a 0.02 rad difference is absorbed)...
        repeat(100) { f.update(Vec3.ZERO, yaw, yaw + 0.02f, 0.016f) }
        assertEquals(0.02f, f.headingOffset, 0.005f)
    }

    @Test fun screensStayPutWhileTheSensorDrifts() {
        // Dylan, 11 Dec: "monitors move once I've already dropped them". After settling, the heading offset
        // is locked, so the rotation sensor drifting 5 degrees while you sit still doesn't turn the room.
        val f = PositionFusion()
        repeat(100) { f.update(Vec3.ZERO, 0f, 0f, 0.016f) }
        val locked = f.headingOffset
        var drift = 0f
        repeat(1000) { drift += 0.0001f; f.update(Vec3.ZERO, 0f, drift, 0.016f) }
        assertEquals(locked, f.headingOffset, 1e-5f)
        // Recenter settles afresh.
        f.recenter()
        repeat(100) { f.update(Vec3.ZERO, 0f, 0.3f, 0.016f) }
        assertEquals(0.3f, f.headingOffset, 1e-3f)
    }
}
