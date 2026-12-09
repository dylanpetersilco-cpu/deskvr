package com.deskvr.core

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.hand.HandGate
import com.deskvr.core.hand.PalmPredictor
import com.deskvr.core.hand.PinchDetector
import com.deskvr.core.hand.PinchEvent
import com.deskvr.core.hand.PinchFinger
import com.deskvr.core.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandMotionTest {

    @Test fun predictorLeadsByPalmVelocity() {
        val p = PalmPredictor(gain = 0.8f, maxLeadMs = 150)
        assertEquals(Vec3.ZERO, p.offset(0))
        // Palm moving +x at 1 m/s, results every 33 ms.
        for (i in 0..10) p.onResult(Vec3(i * 0.033f, 0f, -0.4f), i * 33L)
        assertEquals(1f, p.velocity.x, 0.05f)
        // 20 ms after the last result: 0.8 * 1 m/s * 0.02 s = 1.6 cm ahead.
        assertEquals(0.016f, p.offset(330 + 20).x, 0.002f)
        // Never more than 150 ms of lead, however stale the result.
        assertEquals(0.12f, p.offset(330 + 5000).x, 0.01f)
    }

    @Test fun predictorIgnoresGapsAndResets() {
        val p = PalmPredictor()
        p.onResult(Vec3.ZERO, 0); p.onResult(Vec3(0.1f, 0f, 0f), 500) // 500 ms gap: no speed
        assertEquals(Vec3.ZERO, p.velocity)
        p.reset(); assertEquals(Vec3.ZERO, p.offset(1000))
    }

    @Test fun gateNeedsSteadyResultsAndANearHand() {
        val g = HandGate(steadyResults = 2, maxNewDistanceM = 0.8f)
        assertFalse(g.onResult(1.2f)) // stray far "hand"
        assertFalse(g.onResult(1.1f))
        assertFalse(g.onResult(0.4f)) // first near sighting
        assertTrue(g.onResult(0.45f))
        assertTrue(g.onResult(1.0f)) // followed outward past 80 cm: still the user's hand
        g.onLost()
        assertFalse(g.onResult(0.5f))
    }

    @Test fun defaultThresholdsMatchTheMeasuredPinch() {
        // CardboardXR's study: ~0.23 pinched, 1.8-2.1 open. Both must sit clearly either side.
        val d = PinchDetector(GestureConfig(pinchCloseDebounceMs = 0, pinchOpenDebounceMs = 0))
        assertEquals(PinchEvent.PRESSED, d.update(0.23f, 0))
        // A slight opening mid-drag (0.6) must not drop the grab.
        assertEquals(PinchEvent.NONE, d.update(0.6f, 10))
        assertEquals(PinchEvent.RELEASED, d.update(1.8f, 20))
    }

    @Test fun middlePinchUsesItsOwnThresholds() {
        val cfg = GestureConfig(middlePinchCloseRatio = 0.3f, middlePinchOpenRatio = 0.7f, pinchCloseDebounceMs = 0, pinchOpenDebounceMs = 0)
        val d = PinchDetector(cfg, PinchFinger.MIDDLE)
        assertEquals(PinchEvent.NONE, d.update(0.35f, 0))
        assertEquals(PinchEvent.PRESSED, d.update(0.25f, 1))
    }
}
