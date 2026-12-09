package com.deskvr.core

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.hand.HandGeometry
import com.deskvr.core.hand.PinchDetector
import com.deskvr.core.hand.PinchEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinchDetectorTest {
    private val cfg = GestureConfig(pinchCloseRatio = 0.25f, pinchOpenRatio = 0.40f, pinchCloseDebounceMs = 30, pinchOpenDebounceMs = 50)

    @Test fun closesOnlyBelowCloseThresholdAfterDebounce() {
        val p = PinchDetector(cfg)
        assertEquals(PinchEvent.NONE, p.update(0.2f, 0))
        assertEquals(PinchEvent.NONE, p.update(0.2f, 20))
        assertEquals(PinchEvent.PRESSED, p.update(0.2f, 30))
        assertTrue(p.isPinched)
    }

    @Test fun hysteresisBandKeepsState() {
        val p = PinchDetector(cfg)
        p.update(0.1f, 0); p.update(0.1f, 40)
        assertTrue(p.isPinched)
        // 0.3 is between close (0.25) and open (0.40): stays pinched.
        for (t in 50L..500L step 10) assertEquals(PinchEvent.NONE, p.update(0.3f, t))
        assertTrue(p.isPinched)
        // From open, 0.3 must NOT close it either.
        val q = PinchDetector(cfg)
        for (t in 0L..500L step 10) q.update(0.3f, t)
        assertFalse(q.isPinched)
    }

    @Test fun shortSpikesAreDebounced() {
        val p = PinchDetector(cfg)
        p.update(0.1f, 0)
        p.update(0.5f, 10) // flicker resets the timer
        p.update(0.1f, 20)
        assertEquals(PinchEvent.NONE, p.update(0.1f, 40))
        assertEquals(PinchEvent.PRESSED, p.update(0.1f, 50))
    }

    @Test fun releasesAboveOpenThreshold() {
        val p = PinchDetector(cfg)
        p.update(0.1f, 0); p.update(0.1f, 30)
        assertEquals(PinchEvent.NONE, p.update(0.45f, 100))
        assertEquals(PinchEvent.RELEASED, p.update(0.45f, 150))
        assertFalse(p.isPinched)
    }

    @Test fun handLostReleases() {
        val p = PinchDetector(cfg)
        p.update(0.1f, 0); p.update(0.1f, 30)
        assertEquals(PinchEvent.RELEASED, p.handLost())
    }

    @Test fun pinchRatioFromFixtures() {
        assertTrue(HandGeometry.pinchRatio(HandFixtures.pinch()) < 0.25f)
        assertTrue(HandGeometry.pinchRatio(HandFixtures.openPalm()) > 0.4f)
    }
}
