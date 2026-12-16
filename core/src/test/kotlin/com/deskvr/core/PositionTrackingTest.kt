package com.deskvr.core

import com.deskvr.core.head.PositionFusion
import com.deskvr.core.hand.Yuv
import com.deskvr.core.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class PositionTrackingTest {
    private fun near(e: Vec3, a: Vec3, tol: Float = 1e-3f) {
        assertEquals("x", e.x, a.x, tol); assertEquals("y", e.y, a.y, tol); assertEquals("z", e.z, a.z, tol)
    }
    // dt = 1 s: no easing lag, so each call shows the target directly.
    private fun noEase() = PositionFusion(smoothS = 0f)

    @Test fun firstSampleIsTheOrigin() {
        val f = noEase()
        near(Vec3.ZERO, f.update(Vec3(3f, 1.2f, -7f), 0f, 0f, 1f))
        assertTrue(f.tracking)
    }

    @Test fun movementWithAlignedHeadingsPassesThrough() {
        val f = noEase()
        f.update(Vec3(1f, 0f, 1f), 0f, 0f, 1f)
        near(Vec3(0.1f, -0.05f, -0.2f), f.update(Vec3(1.1f, -0.05f, 0.8f), 0f, 0f, 1f))
    }

    @Test fun movementIsTurnedByTheHeadingDifference() {
        // DeskVR heading is 90° left of ARCore's: ARCore's -Z (its forward) is DeskVR's -X.
        val f = noEase()
        val half = (PI / 2).toFloat()
        f.update(Vec3.ZERO, 0f, half, 1f)
        near(Vec3(-0.2f, 0f, 0f), f.update(Vec3(0f, 0f, -0.2f), 0f, half, 1f))
    }

    @Test fun lostTrackingHoldsAndResumesWithoutAJump() {
        val f = noEase()
        f.update(Vec3.ZERO, 0f, 0f, 1f)
        val p = f.update(Vec3(0.1f, 0f, 0f), 0f, 0f, 1f)
        near(p, f.update(null, 0f, 0f, 1f))
        assertFalse(f.tracking)
        // ARCore comes back with its world shifted by 2 m: the head continues from where it was.
        near(p, f.update(Vec3(2.1f, 0f, 0f), 0f, 0f, 1f))
        near(Vec3(0.15f, 0f, 0f), f.update(Vec3(2.15f, 0f, 0f), 0f, 0f, 1f))
    }

    @Test fun relocalisationJumpIsIgnored() {
        val f = noEase()
        f.update(Vec3.ZERO, 0f, 0f, 1f)
        val p = f.update(Vec3(0.05f, 0f, 0f), 0f, 0f, 1f)
        near(p, f.update(Vec3(5f, 0f, 0f), 0f, 0f, 1f))
    }

    @Test fun recenterMakesHereZeroAndRadiusIsClamped() {
        val f = noEase()
        f.update(Vec3.ZERO, 0f, 0f, 1f)
        // Walking across a room (3 m) is followed; only past 8 m is it clamped.
        for (i in 1..10) f.update(Vec3(0.3f * i, 0f, 0f), 0f, 0f, 1f)
        assertEquals(3f, f.position.length(), 1e-3f)
        for (i in 11..40) f.update(Vec3(0.3f * i, 0f, 0f), 0f, 0f, 1f)
        assertEquals(8f, f.position.length(), 1e-3f)
        f.recenter()
        near(Vec3.ZERO, f.update(Vec3(3f, 0f, 0f), 0f, 0f, 1f))
    }

    @Test fun easingSmoothsTheThirtyHertzSteps() {
        val f = PositionFusion(smoothS = 0.033f)
        f.update(Vec3.ZERO, 0f, 0f, 0.008f)
        val p = f.update(Vec3(0.1f, 0f, 0f), 0f, 0f, 0.008f)
        assertTrue(p.x > 0f && p.x < 0.05f)
        var q = p
        repeat(30) { q = f.update(Vec3(0.1f, 0f, 0f), 0f, 0f, 0.008f) }
        assertEquals(0.1f, q.x, 1e-3f)
    }

    @Test fun headingFromArCoreZAxis() {
        assertEquals(0f, PositionFusion.yawFromZAxis(floatArrayOf(0f, 0f, 1f)), 1e-5f)
        // Turned left 90°: the camera's backward axis points to +X.
        assertEquals((PI / 2).toFloat(), PositionFusion.yawFromZAxis(floatArrayOf(1f, 0f, 0f)), 1e-5f)
    }

    @Test fun yuvGreyAndColours() {
        val w = 2; val h = 2
        val grey = Yuv.toArgb(ByteArray(4) { 126.toByte() }, byteArrayOf(128.toByte()), byteArrayOf(128.toByte()), w, h, 2, 1, 1)
        val c = grey[0]
        assertEquals((c shr 16) and 0xff, c and 0xff)
        assertEquals(0xff, c ushr 24)
        // Strong V (red-difference) makes red the largest channel.
        val red = Yuv.toArgb(ByteArray(4) { 81 }, byteArrayOf(90), byteArrayOf(240.toByte()), w, h, 2, 1, 1)[3]
        assertTrue(((red shr 16) and 0xff) > 200 && (red and 0xff) < 60)
    }
}
