package com.deskvr.core

import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.config.HandLook
import com.deskvr.core.hand.HandMesh
import com.deskvr.core.hand.LM
import com.deskvr.core.math.Vec3
import com.deskvr.core.render.RenderLayer
import com.deskvr.core.render.RenderPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The animated hand look (DECISIONS 123): never camera pixels in an environment, and a sane mesh. */
class AnimatedHandTest {
    /** A flat open right hand, palm toward you, 45 cm in front, roughly adult-sized. */
    private fun openHand(z: Float = -0.45f): Array<Vec3> {
        val p = arrayOfNulls<Vec3>(LM.COUNT)
        p[LM.WRIST] = Vec3(0f, -0.09f, z)
        p[LM.THUMB_CMC] = Vec3(-0.03f, -0.07f, z); p[LM.THUMB_MCP] = Vec3(-0.05f, -0.045f, z)
        p[LM.THUMB_IP] = Vec3(-0.065f, -0.025f, z); p[LM.THUMB_TIP] = Vec3(-0.08f, -0.005f, z)
        val xs = floatArrayOf(-0.03f, -0.01f, 0.01f, 0.03f)
        val lens = floatArrayOf(0.07f, 0.08f, 0.075f, 0.06f)
        for (f in 0 until 4) {
            val base = LM.INDEX_MCP + f * 4
            for (k in 0 until 4) p[base + k] = Vec3(xs[f], lens[f] * k / 3f, z)
        }
        return p.requireNoNulls()
    }

    @Test fun meshFollowsTheJointsAndStaysHandSized() {
        val mesh = HandMesh()
        val joints = openHand()
        assertTrue(mesh.build(joints))
        assertEquals(1f, mesh.scale, 0.2f)
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in 0 until mesh.vertexCount) {
            val o = i * HandMesh.FLOATS_PER_VERTEX
            val x = mesh.vertices[o]; val y = mesh.vertices[o + 1]; val z = mesh.vertices[o + 2]
            assertTrue(x.isFinite() && y.isFinite() && z.isFinite())
            minX = minOf(minX, x); maxX = maxOf(maxX, x); maxY = maxOf(maxY, y)
            minZ = minOf(minZ, z); maxZ = maxOf(maxZ, z)
            val n = Vec3(mesh.vertices[o + 3], mesh.vertices[o + 4], mesh.vertices[o + 5])
            assertEquals(1f, n.length(), 0.02f)
        }
        // Spans thumb tip to pinky, ends at (not past) the middle fingertip, and is a few cm thick at most.
        assertTrue(minX < -0.075f && maxX > 0.035f)
        assertTrue(maxY <= joints[LM.MIDDLE_TIP].y + 0.003f)
        assertTrue(maxZ - minZ < 0.05f)
        for (idx in mesh.indices) assertTrue(idx.toInt() and 0xFFFF < mesh.vertexCount)
    }

    @Test fun collapsedJointsAreRejected() {
        val mesh = HandMesh()
        assertFalse(mesh.build(Array(LM.COUNT) { Vec3(0f, 0f, -0.4f) }))
    }

    @Test fun environmentsNeverShowCameraPixelsAroundTheHand() {
        for (look in listOf(HandLook.GHOST, HandLook.REAL, HandLook.BOTH, HandLook.ANIMATED)) {
            val l = RenderPlan.layers(DeskVrSettings(handLook = look), inEnvironment = true)
            assertTrue("$look", RenderLayer.ANIMATED_HANDS in l)
            assertFalse("$look", RenderLayer.GHOST_HANDS in l || RenderLayer.REAL_HANDS_CUTOUT in l)
        }
        // In your room the real-hand choices still work as before.
        assertTrue(RenderLayer.REAL_HANDS_CUTOUT in RenderPlan.layers(DeskVrSettings(handLook = HandLook.REAL)))
        // Skeleton and Off are left alone everywhere.
        assertFalse(RenderLayer.ANIMATED_HANDS in RenderPlan.layers(DeskVrSettings(handLook = HandLook.VIRTUAL), inEnvironment = true))
        assertFalse(RenderLayer.ANIMATED_HANDS in RenderPlan.layers(DeskVrSettings(handLook = HandLook.OFF), inEnvironment = true))
    }
}
