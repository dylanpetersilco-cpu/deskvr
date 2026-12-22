package com.deskvr.core

import com.deskvr.core.render.LensCheck
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class LensCheckTest {
    @Test fun genericPresetIsOnTheSliderLine() {
        val c = LensCheck.corrections(0.34f)
        assertEquals(0.34f, c.k1, 1e-6f)
        assertEquals(0.55f, c.k2, 1e-5f)
        assertEquals(0.34f, LensCheck.shapeOf(c.k1), 1e-6f)
    }

    @Test fun shapeIsClampedAndZeroMeansNoCorrection() {
        assertEquals(LensCheck.MAX, LensCheck.corrections(5f).k1, 0f)
        val z = LensCheck.corrections(0f)
        assertEquals(0f, z.k1, 0f); assertEquals(0f, z.k2, 0f)
    }

    @Test fun gridIsSymmetricWithOneCentreLineEachWay() {
        val lines = LensCheck.lines()
        assertEquals(2L, lines.count { it.weight == 2 }.toLong())
        for (v in listOf(true, false)) {
            val offs = lines.filter { it.vertical == v }.map { it.offset }
            assertEquals(offs.size.toLong(), offs.map { -it }.filter { o -> offs.any { kotlin.math.abs(it - o) < 1e-5f } }.size.toLong())
            assertTrue(offs.max() >= LensCheck.EXTENT_M - LensCheck.SPACING_M)
        }
    }
}
