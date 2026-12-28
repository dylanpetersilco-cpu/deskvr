package com.deskvr.core

import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import com.deskvr.core.render.FrameGate
import com.deskvr.core.render.FrameSignature
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue

class FrameGateTest {
    private val turn = FrameGate.quarterPixelRad(95f, 1755)
    private fun FrameGate.at(ms: Long, rot: Quat = Quat.IDENTITY, pos: Vec3 = Vec3.ZERO, scene: Long = 1, content: Long = 1, always: Boolean = false) =
        shouldDraw(ms * 1_000_000L, rot, pos, scene, content, turn, always)

    @Test fun samePictureIsDrawnOnce() {
        val g = FrameGate()
        assertTrue(g.at(1000))
        for (ms in 1008L..2000L step 8) assertFalse("at $ms ms", g.at(ms))
    }

    @Test fun anyVisibleChangeDrawsAtOnce() {
        val g = FrameGate(); g.at(1000)
        assertTrue(g.at(1001, scene = 2))
        assertTrue(g.at(1002, scene = 2, pos = Vec3(0.001f, 0f, 0f)))
        assertTrue(g.at(1003, scene = 2, pos = Vec3(0.001f, 0f, 0f), rot = Quat.fromYaw(0.001f)))
        assertFalse(g.at(1004, scene = 2, pos = Vec3(0.001f, 0f, 0f), rot = Quat.fromYaw(0.001f)))
        assertTrue(g.at(1005, scene = 2, pos = Vec3(0.001f, 0f, 0f), rot = Quat.fromYaw(0.001f), always = true))
        g.invalidate()
        assertTrue(g.at(1006, scene = 2, pos = Vec3(0.001f, 0f, 0f), rot = Quat.fromYaw(0.001f)))
    }

    /** Too-small movements are measured from the last DRAWN pose, so a slow turn can't creep by unseen. */
    @Test fun slowTurnNeverFallsBehind() {
        val g = FrameGate()
        var drawnYaw = 0f; var draws = 0
        for (i in 0..1000) {
            val yaw = i * 0.00005f
            if (g.at(1000L + i * 8, rot = Quat.fromYaw(yaw))) { drawnYaw = yaw; draws++ }
            assertTrue("behind by ${yaw - drawnYaw}", yaw - drawnYaw <= turn * 1.05f)
        }
        assertTrue("$draws draws", draws in 100..500)
    }

    @Test fun oneCameraPictureIsDrawnOncePerCameraFrame() {
        val g = FrameGate()
        var draws = 0
        // One second at 120 Hz while the head turns, the pose arriving with the 30 Hz camera picture.
        for (i in 0 until 120) if (g.at(1000L + i * 1000 / 120, rot = Quat.fromYaw(i / 4 * 0.02f), scene = i / 4L)) draws++
        assertEquals(30, draws)
    }

    @Test fun sixtyFpsVideoKeepsEveryPicture() {
        val g = FrameGate()
        val shown = HashSet<Long>()
        for (i in 0 until 240) {
            val video = i / 2L
            if (g.at(1000L + i * 1000 / 120, content = video)) shown += video
        }
        assertEquals(120, shown.size)
    }

    @Test fun manyVideosDrawNoMoreThanOneVideoNeeds() {
        val g = FrameGate()
        val draws = (0 until 120).count { g.at(1000L + it * 1000 / 120, content = it.toLong()) }
        assertTrue("$draws draws", draws in 55..62)
    }

    @Test fun signatureSeesSmallChangesButNotNoise() {
        fun sig(x: Float, on: Boolean = true) = FrameSignature().add(3).add(floatArrayOf(1f, x)).add(on).value
        assertEquals(sig(0.5f), sig(0.50001f))
        assertNotEquals(sig(0.5f), sig(0.501f))
        assertNotEquals(sig(0.5f), sig(0.5f, on = false))
        assertNotEquals(FrameSignature().add(1).add(2).value, FrameSignature().add(2).add(1).value)
        assertEquals(sig(Float.NaN), sig(Float.NaN))
    }
}
