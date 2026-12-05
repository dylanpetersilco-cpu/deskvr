package com.deskvr.core

import com.deskvr.core.filter.LandmarkFilter
import com.deskvr.core.filter.OneEuroFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class OneEuroFilterTest {
    @Test fun firstSampleIsPassedThrough() {
        val f = OneEuroFilter()
        assertEquals(5.0, f.filter(5.0, 0.0), 1e-9)
    }

    @Test fun constantSignalStaysConstant() {
        val f = OneEuroFilter()
        var y = 0.0
        for (i in 0 until 100) y = f.filter(2.5, i / 30.0)
        assertEquals(2.5, y, 1e-9)
    }

    @Test fun noiseIsReducedWhenStill() {
        val f = OneEuroFilter(minCutoff = 1.0, beta = 0.0)
        val rnd = Random(42)
        var rawVar = 0.0; var outVar = 0.0
        for (i in 0 until 300) {
            val raw = rnd.nextDouble(-1.0, 1.0)
            val out = f.filter(raw, i / 30.0)
            if (i > 30) { rawVar += raw * raw; outVar += out * out }
        }
        assertTrue("filtered variance $outVar should be well below raw $rawVar", outVar < rawVar * 0.3)
    }

    @Test fun higherBetaReducesLagOnFastMotion() {
        fun lagWith(beta: Double): Double {
            val f = OneEuroFilter(minCutoff = 1.0, beta = beta)
            var lag = 0.0
            for (i in 0 until 60) {
                val t = i / 60.0
                val x = t * 10.0 // fast ramp
                lag = abs(x - f.filter(x, t))
            }
            return lag
        }
        assertTrue(lagWith(1.0) < lagWith(0.0))
    }

    @Test fun landmarkFilterFiltersInPlace() {
        val lf = LandmarkFilter(1.0, 0.0, 1.0)
        val a = FloatArray(63) { 1f }
        lf.filter(a, 0.0)
        val b = FloatArray(63) { 2f }
        lf.filter(b, 1.0 / 30)
        assertTrue(b[0] > 1f && b[0] < 2f)
    }
}
