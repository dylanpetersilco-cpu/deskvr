package com.deskvr.core

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.hand.GestureClassifier
import com.deskvr.core.hand.HandGesture
import com.deskvr.core.hand.HandShape
import com.deskvr.core.interact.PinchTouch
import com.deskvr.core.interact.TouchEvent
import com.deskvr.core.interact.TouchPoint
import com.deskvr.core.screens.ScreenPose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the whole path from Dylan's logged hands to a click, frame by frame at the camera's 30 fps,
 * so the regressions found on 10 Dec 2026 (pinches read as fists, fists breaking mid-grab, real
 * pinches too slow to count as clicks) fail a test instead of failing silently on his phone.
 */
class GestureRegressionTest {
    private fun shape(i: Float, m: Float, r: Float, p: Float, pinch: Float, thumbOut: Boolean = false, palmToCam: Boolean = false) =
        HandShape(floatArrayOf(i, m, r, p), pinch, thumbOut, palmToCam)

    private val open = shape(1.28f, 1.35f, 1.23f, 1.10f, 1.07f, thumbOut = true)
    private val fists = listOf(
        shape(0.50f, 0.24f, 0.20f, 0.33f, 0.34f), shape(0.48f, 0.15f, 0.15f, 0.44f, 0.41f),
        shape(0.36f, 0.13f, 0.18f, 0.49f, 0.28f, palmToCam = true), shape(0.32f, 0.20f, 0.15f, 0.25f, 0.75f, thumbOut = true),
        shape(0.33f, 0.19f, 0.16f, 0.44f, 0.20f), shape(0.62f, 0.37f, 0.16f, 0.40f, 0.60f),
    )
    private val pinches = listOf(
        shape(1.00f, 0.71f, 0.60f, 0.69f, 0.24f, thumbOut = true), shape(0.69f, 0.63f, 0.64f, 0.73f, 0.19f, thumbOut = true),
        shape(0.61f, 0.50f, 0.48f, 0.66f, 0.20f, thumbOut = true), shape(0.95f, 0.88f, 0.78f, 0.67f, 0.35f, thumbOut = true),
        shape(0.71f, 0.56f, 0.42f, 0.44f, 0.14f, palmToCam = true),
    )
    private val frameMs = 33L

    /** Feeds [frames] copies of [s] and returns the time after them. */
    private fun GestureClassifier.hold(s: HandShape, frames: Int, from: Long): Long {
        var t = from
        repeat(frames) { update(s, t); t += frameMs }
        return t
    }

    @Test fun defaultsAreUnchangedBySettingsClamp() {
        // Saved settings go through clamped(): a clamp that moved a tuned default would undo the tuning.
        assertEquals(GestureConfig(), GestureConfig().clamped())
    }

    @Test fun clickWindowLeavesRoomBeforeLongPress() {
        val g = GestureConfig()
        assertTrue(g.longPressMs - g.clickMaxMs >= 150)
        // A natural pinch lasts 300-450 ms at 30 fps: it must fit inside the click window.
        assertTrue(g.clickMaxMs >= 450)
    }

    @Test fun everyLoggedPinchBecomesAPinchAfterDebounce() {
        for (p in pinches) {
            val c = GestureClassifier(GestureConfig())
            var t = c.hold(open, 5, 0)
            c.hold(p, 4, t)
            assertEquals("pinch $p", HandGesture.PINCH, c.current)
        }
    }

    @Test fun everyLoggedFistBecomesAFistAndNeverAPinch() {
        for (f in fists) {
            val c = GestureClassifier(GestureConfig())
            var t = c.hold(open, 5, 0)
            t = c.hold(f, 2, t)
            assertNotEquals("fist $f", HandGesture.PINCH, c.current)
            c.hold(f, 4, t)
            assertEquals("fist $f", HandGesture.FIST, c.current)
        }
    }

    @Test fun aGrabSurvivesOneStrayPinchFrame() {
        val c = GestureClassifier(GestureConfig())
        var t = c.hold(fists[0], 6, 0)
        assertEquals(HandGesture.FIST, c.current)
        t = c.hold(pinches[0], 1, t)
        t = c.hold(fists[0], 3, t)
        assertEquals(HandGesture.FIST, c.current)
    }

    @Test fun anOrdinaryPinchOnAScreenClicks() {
        // 12 frames (about 400 ms) of pinch with 2 degrees of wobble from a hand-held phone: one click.
        val cfg = GestureConfig()
        val c = GestureClassifier(cfg)
        val touch = PinchTouch(cfg)
        var t = c.hold(open, 5, 0)
        var pressedAt = -1L
        var result: TouchEvent? = null
        val wobble = floatArrayOf(0f, 0.8f, 1.6f, 2.0f, 1.2f, 0.4f)
        for (k in 0 until 12 + 6) {
            val s = if (k < 12) pinches[k % pinches.size] else open
            val g = c.update(s, t)
            val dir = ScreenPose(Math.toRadians(wobble[k % wobble.size].toDouble()).toFloat(), 0f, 1f).direction
            if (g == HandGesture.PINCH && !touch.active) { touch.press(TouchPoint(0.5f, 0.5f), dir, t); pressedAt = t }
            else if (g == HandGesture.PINCH) assertTrue(touch.move(TouchPoint(0.5f, 0.5f), dir, t) !is TouchEvent.DragStart)
            else if (touch.active) result = touch.release(TouchPoint(0.5f, 0.5f), t)
            t += frameMs
        }
        assertTrue("the pinch was never seen", pressedAt >= 0)
        assertEquals(TouchEvent.Click(TouchPoint(0.5f, 0.5f)), result)
    }

    @Test fun aRealDragStillScrolls() {
        val cfg = GestureConfig()
        val touch = PinchTouch(cfg)
        touch.press(TouchPoint(0.5f, 0.5f), ScreenPose(0f, 0f, 1f).direction, 0)
        val far = ScreenPose(Math.toRadians(6.0).toFloat(), 0f, 1f).direction
        // In the pinch's first 200 ms the fingertip settling (6 degrees) is not a drag, so a click stays a click ...
        assertTrue(touch.move(TouchPoint(0.6f, 0.5f), far, 100) == null)
        // ... the drag is then measured from where the ray settled, and a deliberate move past the 6 degree slop scrolls.
        assertTrue(touch.move(TouchPoint(0.6f, 0.5f), far, 210) == null)
        val further = ScreenPose(Math.toRadians(14.0).toFloat(), 0f, 1f).direction
        assertTrue(touch.move(TouchPoint(0.6f, 0.5f), further, 260) is TouchEvent.DragStart)
    }

    /** 12 Dec goggles log: the ray moved 6-12 degrees while the fingers closed, so 19 of 23 pinches became drags
     *  the moment the 200 ms settle window ended, and none clicked. */
    @Test fun rayMovingWhileTheFingersCloseStillClicks() {
        val touch = PinchTouch(GestureConfig())
        touch.press(TouchPoint(0.5f, 0.5f), ScreenPose(0f, 0f, 1f).direction, 0)
        for ((t, deg) in listOf(30L to 3.0, 60L to 6.0, 100L to 9.0, 150L to 11.0, 190L to 11.5, 230L to 11.8, 400L to 12.5, 1500L to 13.5, 4000L to 15.0)) {
            val ev = touch.move(TouchPoint(0.5f, 0.5f), ScreenPose(Math.toRadians(deg).toFloat(), 0f, 1f).direction, t)
            assertTrue("no drag at $t ms ($deg deg): $ev", ev !is TouchEvent.DragStart)
        }
        assertTrue(touch.release(TouchPoint(0.5f, 0.5f), 4100) is TouchEvent.Click)
    }

    @Test fun aWobblyPinchStillClicks() {
        val touch = PinchTouch(GestureConfig())
        touch.press(TouchPoint(0.5f, 0.5f), ScreenPose(0f, 0f, 1f).direction, 0)
        assertTrue(touch.move(TouchPoint(0.52f, 0.5f), ScreenPose(Math.toRadians(5.0).toFloat(), 0f, 1f).direction, 120) == null)
        assertTrue(touch.move(TouchPoint(0.52f, 0.5f), ScreenPose(Math.toRadians(3.5).toFloat(), 0f, 1f).direction, 260) == null)
        assertTrue(touch.release(TouchPoint(0.52f, 0.5f), 320) is TouchEvent.Click)
    }
}
