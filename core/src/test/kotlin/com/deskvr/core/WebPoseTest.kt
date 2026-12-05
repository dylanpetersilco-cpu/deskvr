package com.deskvr.core

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandGeometry
import com.deskvr.core.hand.WebPoseEvent
import com.deskvr.core.hand.WebPoseTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPoseTest {
    private val cfg = GestureConfig()
    private fun isWeb(h: com.deskvr.core.hand.HandLandmarks) = HandGeometry.isWebPose(HandGeometry.fingers(h, cfg))

    @Test fun classifierAcceptsWebPoseEitherHand() {
        assertTrue(isWeb(HandFixtures.webPose(Hand.RIGHT)))
        assertTrue(isWeb(HandFixtures.webPose(Hand.LEFT)))
    }

    @Test fun classifierAcceptsWebPoseAtDifferentScales() {
        assertTrue(isWeb(HandFixtures.build(true, false, false, true, true, scale = 0.5f)))
        assertTrue(isWeb(HandFixtures.build(true, false, false, true, true, scale = 1.6f, offsetX = -100f)))
    }

    @Test fun classifierRejectsRockOnOpenPalmFistPinch() {
        assertFalse("rock-on (no thumb)", isWeb(HandFixtures.rockOn()))
        assertFalse("open palm", isWeb(HandFixtures.openPalm()))
        assertFalse("fist", isWeb(HandFixtures.fist()))
        assertFalse("pinch", isWeb(HandFixtures.pinch()))
    }

    @Test fun fingerStatesOfFixtures() {
        val s = HandGeometry.fingers(HandFixtures.webPose(), cfg)
        assertTrue(s.index && s.pinky && s.thumb && !s.middle && !s.ring)
        assertTrue(HandGeometry.isRockOn(HandGeometry.fingers(HandFixtures.rockOn(), cfg)))
        assertTrue(HandGeometry.isOpenPalm(HandGeometry.fingers(HandFixtures.openPalm(), cfg)))
        assertTrue(HandGeometry.isFist(HandGeometry.fingers(HandFixtures.fist(), cfg)))
    }

    @Test fun trackerNeedsHoldTime() {
        val t = WebPoseTracker(cfg)
        assertEquals(WebPoseEvent.NONE, t.update(true, false, 0))
        assertEquals(WebPoseEvent.NONE, t.update(true, false, 200))
        assertEquals(WebPoseEvent.TRIGGERED, t.update(true, false, 250))
        assertTrue(t.isActive)
    }

    @Test fun briefMismatchWhileArmingResets() {
        val t = WebPoseTracker(cfg)
        t.update(true, false, 0); t.update(true, false, 200)
        t.update(false, false, 210)
        assertEquals(WebPoseEvent.NONE, t.update(true, false, 260))
        assertEquals(WebPoseEvent.NONE, t.update(true, false, 400))
        assertEquals(WebPoseEvent.TRIGGERED, t.update(true, false, 510))
    }

    @Test fun dropsOnlyAfterSustainedMismatch() {
        val t = WebPoseTracker(cfg)
        t.update(true, false, 0); t.update(true, false, 250)
        assertEquals(WebPoseEvent.NONE, t.update(false, false, 300))
        assertEquals(WebPoseEvent.NONE, t.update(true, false, 400)) // flicker back: still active
        assertEquals(WebPoseEvent.NONE, t.update(false, false, 450))
        assertEquals(WebPoseEvent.RELEASED, t.update(false, false, 600))
        assertFalse(t.isActive)
    }

    @Test fun requiresRearmBeforeTriggeringAgain() {
        val t = WebPoseTracker(cfg)
        t.update(true, false, 0); t.update(true, false, 250)
        t.update(false, false, 300); t.update(false, false, 450) // released, rearm counts from 300
        assertEquals(WebPoseEvent.NONE, t.update(true, false, 500))   // too soon: rearm restarts
        assertEquals(WebPoseEvent.NONE, t.update(true, false, 900))
        t.update(false, false, 950)
        assertEquals(WebPoseEvent.NONE, t.update(false, false, 1300))  // 350 ms released
        assertEquals(WebPoseEvent.NONE, t.update(false, false, 1360))  // 410 ms -> idle
        t.update(true, false, 1400)
        assertEquals(WebPoseEvent.TRIGGERED, t.update(true, false, 1650))
    }

    @Test fun suppressedWhilePinching() {
        val t = WebPoseTracker(cfg)
        for (ms in 0L..1000L step 10) assertEquals(WebPoseEvent.NONE, t.update(true, true, ms))
        assertFalse(t.isActive)
    }
}
