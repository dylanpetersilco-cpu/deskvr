package com.deskvr.core

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.hand.GestureClassifier
import com.deskvr.core.hand.HandGesture
import com.deskvr.core.hand.HandShape
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Finger measurements logged on Dylan's Galaxy S23 with hand tracking on the PC (10 Dec 2026). With the
 * first thresholds every one of these was classified FIST, so no grab or menu ever fired.
 */
class RealHandThresholdsTest {
    private fun shape(i: Float, m: Float, r: Float, p: Float, pinch: Float, thumbOut: Boolean, palmToCam: Boolean) =
        HandShape(floatArrayOf(i, m, r, p), pinch, thumbOut, palmToCam)

    private fun classify(s: HandShape) = GestureClassifier(GestureConfig()).classify(s)

    @Test fun realFistsAreFists() {
        for (s in listOf(
            shape(0.50f, 0.24f, 0.20f, 0.33f, 0.34f, false, false),
            shape(0.48f, 0.15f, 0.15f, 0.44f, 0.41f, false, false),
            shape(0.36f, 0.13f, 0.18f, 0.49f, 0.28f, false, true),
            shape(0.32f, 0.20f, 0.15f, 0.25f, 0.75f, true, false),
            shape(0.56f, 0.33f, 0.21f, 0.43f, 0.63f, false, true),
        )) assertEquals(HandGesture.FIST, classify(s))
    }

    @Test fun realOpenHandsAreNotFists() {
        assertEquals(HandGesture.PALM, classify(shape(0.98f, 0.98f, 0.98f, 0.97f, 1.30f, true, true)))
        assertEquals(HandGesture.OPEN, classify(shape(1.28f, 1.35f, 1.23f, 1.10f, 1.07f, true, false)))
        assertEquals(HandGesture.OPEN, classify(shape(0.98f, 0.97f, 0.88f, 0.81f, 0.78f, true, false)))
    }

    @Test fun realSpiderManPoseOpensTheMenu() {
        assertEquals(HandGesture.WEB, classify(shape(0.97f, 0.49f, 0.19f, 0.85f, 1.21f, true, false)))
    }

    @Test fun realPinchIsAPinch() {
        assertEquals(HandGesture.PINCH, classify(shape(1.00f, 0.71f, 0.60f, 0.69f, 0.24f, true, false)))
    }

    // Second session (77a1572, 22:08-22:10 laptop time): pinches were read as fists, menu taps never fired.
    @Test fun pinchesWithCurledFingersArePinches() {
        assertEquals(HandGesture.PINCH, classify(shape(0.69f, 0.63f, 0.64f, 0.73f, 0.19f, true, false)))
        assertEquals(HandGesture.PINCH, classify(shape(0.61f, 0.50f, 0.48f, 0.66f, 0.20f, true, false)))
        assertEquals(HandGesture.PINCH, classify(shape(0.95f, 0.88f, 0.78f, 0.67f, 0.35f, true, false)))
        assertEquals(HandGesture.PINCH, classify(shape(0.71f, 0.56f, 0.42f, 0.44f, 0.14f, false, true)))
    }

    @Test fun fistsWithTheThumbNearTheIndexStayFists() {
        assertEquals(HandGesture.FIST, classify(shape(0.33f, 0.19f, 0.16f, 0.44f, 0.20f, false, false)))
        assertEquals(HandGesture.FIST, classify(shape(0.36f, 0.13f, 0.18f, 0.49f, 0.28f, false, true)))
        assertEquals(HandGesture.FIST, classify(shape(0.53f, 0.32f, 0.23f, 0.41f, 0.58f, false, false)))
        assertEquals(HandGesture.FIST, classify(shape(0.62f, 0.37f, 0.16f, 0.40f, 0.60f, false, false)))
    }

    @Test fun aHeldFistSurvivesHalfOpenFrames() {
        val c = GestureClassifier(GestureConfig())
        var t = 0L
        repeat(5) { c.update(shape(0.50f, 0.24f, 0.20f, 0.33f, 0.40f, false, false), t); t += 33 }
        assertEquals(HandGesture.FIST, c.current)
        // Logged mid-grab: index 0.80-0.95, middle 0.57-0.88 for single frames.
        c.update(shape(0.85f, 0.62f, 0.60f, 0.60f, 0.55f, false, false), t); t += 33
        c.update(shape(0.50f, 0.24f, 0.20f, 0.33f, 0.40f, false, false), t); t += 33
        assertEquals(HandGesture.FIST, c.current)
    }

    // Goggles test (12 Dec): a pinch read 0.36 for one sample, then 0.43-0.5 with the fingers still together,
    // so it never lasted the 35 ms debounce and nothing was clicked.
    @Test fun aPinchThatReadsLooseAfterItsFirstSampleStillPinches() {
        val c = GestureClassifier(GestureConfig())
        var t = 0L
        var g = HandGesture.NONE
        for (p in listOf(1.1f, 0.9f, 0.36f, 0.45f, 0.48f, 0.44f)) {
            g = c.update(shape(1.00f, 0.71f, 0.60f, 0.69f, p, true, false), t); t += 33
        }
        assertEquals(HandGesture.PINCH, g)
        // And it lets go once the fingers clearly part.
        repeat(4) { g = c.update(shape(1.00f, 0.71f, 0.60f, 0.69f, 0.9f, true, false), t); t += 33 }
        assertEquals(false, g == HandGesture.PINCH)
    }
}
