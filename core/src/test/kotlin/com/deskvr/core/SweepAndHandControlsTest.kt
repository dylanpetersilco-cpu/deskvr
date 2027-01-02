package com.deskvr.core

import com.deskvr.core.hand.HoldTimer
import com.deskvr.core.hand.TwoPalmRecenter
import com.deskvr.core.interact.KineticScroll
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 16 Dec sweep: fling scrolling, two-palm recenter. */
class SweepAndHandControlsTest {

    // ---------------------------------------------------------------- fling scrolling (KineticScroll)

    /** A drag at [speed] panel heights per second, one sample per 33 ms (hand results at ~30/s). */
    private fun drag(k: KineticScroll, speed: Float, frames: Int, startMs: Long = 0L): Long {
        var t = startMs
        k.begin(0.5f, 0.2f, t)
        for (i in 1..frames) { t += 33; k.add(0.5f, 0.2f + speed * (t - startMs) / 1000f, t) }
        return t
    }

    @Test fun quickFlickKeepsScrollingAndSlowsDown() {
        val k = KineticScroll()
        val end = drag(k, 2.5f, 6)
        assertTrue(k.release(end))
        assertEquals(2.5f, k.velV, 0.2f)
        var total = 0f
        var t = end
        var last = Float.MAX_VALUE
        while (k.flinging && t < end + 5000) {
            t += 16
            val (_, dv) = k.step(t)
            assertTrue("each step moves less than the one before", dv <= last + 1e-6f)
            last = dv; total += dv
        }
        assertFalse("the glide ends by itself", k.flinging)
        // Travels about speed x time constant (exponential decay), in the drag's direction.
        assertEquals(2.5f * k.timeConstantS, total, 0.15f)
    }

    @Test fun slowDragOrStopBeforeLettingGoDoesNotFling() {
        val k = KineticScroll()
        assertFalse("a slow, careful drag stops where you leave it", k.release(drag(k, 0.2f, 6)))
        val k2 = KineticScroll()
        val end = drag(k2, 3f, 6)
        // The hand stopped 200 ms before the pinch opened: no fling.
        assertFalse(k2.release(end + 200))
    }

    @Test fun flingIsCappedAndStopsOnDemand() {
        val k = KineticScroll()
        assertTrue(k.release(drag(k, 40f, 6)))
        assertTrue(abs(k.velV) <= k.maxSpeed + 1e-3f)
        k.stop()
        assertFalse(k.flinging)
        assertEquals(0f, k.step(10_000).second, 0f)
    }

    @Test fun upwardFlickScrollsTheOtherWay() {
        val k = KineticScroll()
        assertTrue(k.release(drag(k, -2f, 6)))
        assertTrue(k.velV < 0f)
    }

    @Test fun tooFewSamplesNeverFling() {
        val k = KineticScroll()
        k.begin(0.5f, 0.5f, 0)
        k.add(0.5f, 0.6f, 33)
        assertFalse(k.release(40))
    }

    // ---------------------------------------------------------------- two-palm recenter

    @Test fun bothPalmsHalfASecondRecentersOnce() {
        val r = TwoPalmRecenter()
        var fired = 0
        var t = 0L
        while (t <= 1500) { if (r.update(true, true, t)) fired++; t += 33 }
        assertEquals(1, fired)
    }

    @Test fun onePalmAloneNeverTriggersTheQuickRecenter() {
        val r = TwoPalmRecenter()
        var t = 0L
        while (t <= 3000) { assertFalse(r.update(true, false, t)); assertFalse(r.update(false, true, t)); t += 33 }
    }

    @Test fun aFlickeringReadingPausesInsteadOfRestarting() {
        val r = TwoPalmRecenter()
        var firedAt = -1L
        var t = 0L
        while (t <= 1500 && firedAt < 0) {
            // Every fourth result misreads one hand for a frame.
            val ok = (t / 33) % 4 != 3L
            if (r.update(true, ok, t)) firedAt = t
            t += 33
        }
        assertTrue("still completes", firedAt in 400L..900L)
    }

    @Test fun suppressedHoldDoesNotFireAgain() {
        val h = HoldTimer(1500)
        var t = 0L
        h.update(true, t)
        h.suppressUntilRelease()
        var fired = false
        while (t <= 2000) { t += 33; if (h.consumeFired(h.update(true, t))) fired = true }
        assertFalse(fired)
        // After letting go, the next hold works normally.
        t += 1000; h.update(false, t)
        var again = false
        val start = t
        while (t <= start + 2000) { t += 33; if (h.consumeFired(h.update(true, t))) again = true }
        assertTrue(again)
    }
}
