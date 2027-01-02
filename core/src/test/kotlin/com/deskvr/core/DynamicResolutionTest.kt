package com.deskvr.core

import com.deskvr.core.render.DynamicResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicResolutionTest {
    private val nan = Float.NaN

    @Test fun startsAtTheUsersScaleAndHoldsWhileFast() {
        val d = DynamicResolution(1.5f)
        var t = 0L
        repeat(30) { t += 1000; assertFalse(d.onSample(t, 120f, 120, nan, 0)) }
        assertEquals(1.5f, d.scale, 1e-4f)
    }

    @Test fun stepsDownAfterTwoSlowSecondsButNotBelowOne() {
        val d = DynamicResolution(1.5f)
        var t = 0L
        t += 1000; assertFalse(d.onSample(t, 90f, 120, nan, 0))
        t += 1000; assertTrue(d.onSample(t, 90f, 120, nan, 0))
        assertEquals(1.4f, d.scale, 1e-4f)
        repeat(40) { t += 1000; d.onSample(t, 60f, 120, nan, 0) }
        assertEquals(1.0f, d.scale, 1e-4f)
    }

    @Test fun busyGpuCountsAsSlowEvenAtFullFrameRate() {
        val d = DynamicResolution(1.5f)
        d.onSample(1000, 120f, 120, 95f, 0)
        assertTrue(d.onSample(2000, 120f, 120, 95f, 0))
        assertEquals(1.4f, d.scale, 1e-4f)
    }

    @Test fun heatCapsTheScale() {
        val d = DynamicResolution(1.5f)
        assertTrue(d.onSample(1000, 120f, 120, nan, 2))
        assertEquals(1.4f, d.scale, 1e-4f)
        assertTrue(d.onSample(2000, 120f, 120, nan, 3))
        assertEquals(1.0f, d.scale, 1e-4f)
    }

    @Test fun climbsBackButNotStraightIntoALevelThatWasTooSlow() {
        val d = DynamicResolution(1.5f)
        var t = 0L
        repeat(2) { t += 1000; d.onSample(t, 80f, 120, nan, 0) }
        assertEquals(1.4f, d.scale, 1e-4f)
        // Fast again for 20 s: 1.5 failed under a minute ago, so it stays at 1.4.
        repeat(20) { t += 1000; d.onSample(t, 120f, 120, nan, 0) }
        assertEquals(1.4f, d.scale, 1e-4f)
        // After the retry window it tries 1.5 again.
        repeat(60) { t += 1000; d.onSample(t, 120f, 120, nan, 0) }
        assertEquals(1.5f, d.scale, 1e-4f)
    }

    @Test fun userScaleBelowOneIsRespected() {
        val d = DynamicResolution(0.8f)
        repeat(10) { d.onSample(1000L * it, 30f, 120, nan, 3) }
        assertEquals(0.8f, d.scale, 1e-4f)
    }
}
