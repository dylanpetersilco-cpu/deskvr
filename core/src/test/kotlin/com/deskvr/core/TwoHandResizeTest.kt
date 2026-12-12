package com.deskvr.core

import com.deskvr.core.interact.GrabMotion
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.ScreenSize
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Test
import org.junit.Assert.assertEquals

/** Two-hand resize: one hand on each side, pull apart sideways = wider, vertically = taller. */
class TwoHandResizeTest {
    /** Direction for yaw/pitch in degrees (forward is -z, same convention as ScreenPose). */
    private fun dir(yawDeg: Float, pitchDeg: Float): Vec3 {
        val y = Math.toRadians(yawDeg.toDouble()).toFloat(); val p = Math.toRadians(pitchDeg.toDouble()).toFloat()
        return Vec3(-sin(y) * cos(p), sin(p), -cos(y) * cos(p))
    }

    private val start = ScreenSize(24f, 13.5f)

    @Test fun pullingApartSidewaysMakesItWiderOnly() {
        val s = GrabMotion.twoHandReshape(start, dir(-10f, -8f), dir(10f, 8f), dir(-15f, -8f), dir(15f, 8f), lockAspect = false)
        assertEquals(36f, s.widthIn, 0.6f)
        assertEquals(13.5f, s.heightIn, 0.3f)
    }

    @Test fun pullingApartVerticallyMakesItTallerOnly() {
        val s = GrabMotion.twoHandReshape(start, dir(-10f, -8f), dir(10f, 8f), dir(-10f, -12f), dir(10f, 12f), lockAspect = false)
        assertEquals(24f, s.widthIn, 0.5f)
        assertEquals(20.25f, s.heightIn, 0.6f)
    }

    @Test fun pushingTogetherShrinks() {
        val s = GrabMotion.twoHandReshape(start, dir(-10f, 0f), dir(10f, 0f), dir(-5f, 0f), dir(5f, 0f), lockAspect = false)
        assertEquals(12f, s.widthIn, 0.4f)
        assertEquals(13.5f, s.heightIn, 0.3f)
    }

    @Test fun shapeLockScalesBothSides() {
        val s = GrabMotion.twoHandReshape(start, dir(-10f, 0f), dir(10f, 0f), dir(-15f, 0f), dir(15f, 0f), lockAspect = true)
        assertEquals(start.widthIn / start.heightIn, s.widthIn / s.heightIn, 0.01f)
        assertEquals(36f, s.widthIn, 0.8f)
    }
}
