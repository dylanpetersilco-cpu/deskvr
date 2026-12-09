package com.deskvr.core

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.hand.HandGate
import com.deskvr.core.hand.HandGeometry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandMotionTest {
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

    @Test fun defaultThresholdsSitBetweenTheMeasuredPinchAndOpenHand() {
        // CardboardXR's study: about 0.23 pinched, 1.8-2.1 open. Both defaults must sit clearly between.
        val c = GestureConfig()
        assertTrue(c.pinchCloseRatio > 0.23f && c.pinchOpenRatio < 1.8f && c.pinchCloseRatio < c.pinchOpenRatio)
        assertTrue(c.clamped() == c)
    }

    @Test fun pinchRatioFromFixtures() {
        assertTrue(HandGeometry.pinchRatio(HandFixtures.pinch()) < 0.25f)
        assertTrue(HandGeometry.pinchRatio(HandFixtures.openPalm()) > 0.4f)
    }
}
