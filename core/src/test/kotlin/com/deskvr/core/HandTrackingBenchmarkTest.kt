package com.deskvr.core

import com.deskvr.core.HandTrackingBenchmark.New
import com.deskvr.core.HandTrackingBenchmark.Old
import com.deskvr.core.filter.HandSmoother
import com.deskvr.core.interact.PrePinchAim
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Before/after numbers for the 18 Dec hand smoothing and click-aim change (DECISIONS 129-130), on a simulated
 * hand stream (HandTrackingBenchmark). The real hand on the S23 still has to confirm them.
 */
class HandTrackingBenchmarkTest {
    @Test fun newSmoothingIsSnappierWithoutMoreJitterOrFalsePinches() {
        val old = HandTrackingBenchmark.run { Old() }
        val new = HandTrackingBenchmark.run { New() }
        println("BENCH old=$old")
        println("BENCH new=$new")
        assertTrue("still jitter must not grow: $old -> $new", new.stillJitterDeg <= old.stillJitterDeg)
        assertTrue("moving hand must trail much less: $old -> $new", new.moveLagDeg < old.moveLagDeg * 0.25f)
        assertTrue("prediction must land closer: $old -> $new", new.predictedErrDeg < old.predictedErrDeg * 0.5f)
        assertTrue("pinch must be seen sooner: $old -> $new", new.pinchDelayMs < old.pinchDelayMs - 80f)
        assertTrue("slow pinch must be seen sooner: $old -> $new", new.slowPinchDelayMs < old.slowPinchDelayMs - 80f)
        assertTrue("no more false pinches: $old -> $new", new.falsePinches < old.falsePinches)
        assertTrue("light quick taps caught more often: $old -> $new", new.missedLightQuickPinches < old.missedLightQuickPinches / 2)
        assertEquals("no missed pinches", 0, new.missedPinches)
    }

    @Test fun clickLandsWherePointedBeforeTheFingersClosed() {
        val rewind = PrePinchAim<Int>().rewindMs
        for (close in listOf(90.0, 150.0, 250.0)) {
            HandTrackingBenchmark.rewindMs = 120L
            HandTrackingBenchmark.pinchDelay({ Old() }, closeMs = close)
            val before = HandTrackingBenchmark.lastRewoundSlipDeg
            HandTrackingBenchmark.rewindMs = rewind
            HandTrackingBenchmark.pinchDelay({ New() }, closeMs = close)
            val after = HandTrackingBenchmark.lastRewoundSlipDeg
            println("BENCH click slip, %.0f ms pinch: %.2f deg -> %.2f deg".format(close, before, after))
            assertTrue("close $close: $before -> $after", after < 0.3f && after < before / 5f)
        }
    }

    @Test fun oneMissedResultKeepsTheSmoothing() {
        val s = HandSmoother()
        val a = HandTrackingBenchmark.pose(0f)
        s.filter(a.copyOf(), 0.0, HandFixtures.W, HandFixtures.H)
        s.missing(0.033)
        val b = HandTrackingBenchmark.pose(0f, dx = 4f)
        val out = b.copyOf(); s.filter(out, 0.066, HandFixtures.W, HandFixtures.H)
        assertTrue("kept state, so a 4 px jump is softened", out[0] < b[0])
        s.missing(0.5) // a real gap: forget
        val c = b.copyOf(); s.filter(c, 0.5, HandFixtures.W, HandFixtures.H)
        assertEquals(b[0], c[0], 1e-6f)
    }
}
