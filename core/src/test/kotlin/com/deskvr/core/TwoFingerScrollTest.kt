package com.deskvr.core

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.hand.GestureClassifier
import com.deskvr.core.hand.HandGesture
import com.deskvr.core.hand.HandShape
import com.deskvr.core.interact.TouchEvent
import com.deskvr.core.interact.TwoFingerScroll
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TwoFingerScrollTest {
    private fun shape(i: Float, m: Float, r: Float, p: Float, gap: Float, pinch: Float = 1.2f, thumbOut: Boolean = false) =
        HandShape(floatArrayOf(i, m, r, p), pinch, thumbOut, false, gap)

    private fun settle(c: GestureClassifier, s: HandShape, fromMs: Long = 0L, ms: Long = 300L): HandGesture {
        var t = fromMs; var g = HandGesture.NONE
        while (t <= fromMs + ms) { g = c.update(s, t); t += 33 }
        return g
    }

    @Test fun twoFingersTogetherIsScroll() {
        assertEquals(HandGesture.SCROLL, settle(GestureClassifier(), shape(1.1f, 1.15f, 0.35f, 0.4f, gap = 0.25f)))
    }

    @Test fun vSignIsNotScroll() {
        assertNotEquals(HandGesture.SCROLL, settle(GestureClassifier(), shape(1.1f, 1.15f, 0.35f, 0.4f, gap = 0.7f)))
    }

    @Test fun openHandIsNotScroll() {
        assertEquals(HandGesture.OPEN, settle(GestureClassifier(), shape(1.1f, 1.15f, 1.1f, 1.0f, gap = 0.25f)))
    }

    @Test fun pinchStillWinsOverScroll() {
        // Thumb on the index tip with the middle out too: still a pinch (clicking is unchanged).
        assertEquals(HandGesture.PINCH, settle(GestureClassifier(), shape(1.0f, 1.1f, 0.35f, 0.4f, gap = 0.25f, pinch = 0.2f)))
    }

    @Test fun fistStillAFist() {
        assertEquals(HandGesture.FIST, settle(GestureClassifier(), shape(0.4f, 0.3f, 0.3f, 0.4f, gap = 0.2f)))
    }

    @Test fun webPoseUnchanged() {
        assertEquals(HandGesture.WEB, settle(GestureClassifier(), shape(1.1f, 0.4f, 0.4f, 1.0f, gap = 0.9f, thumbOut = true)))
    }

    @Test fun scrollHoldsThroughSmallParting() {
        val c = GestureClassifier()
        assertEquals(HandGesture.SCROLL, settle(c, shape(1.1f, 1.15f, 0.35f, 0.4f, gap = 0.3f)))
        // Fingers wobble apart a little (under the release gap): still scrolling.
        assertEquals(HandGesture.SCROLL, settle(c, shape(1.1f, 1.15f, 0.35f, 0.4f, gap = 0.5f), fromMs = 400))
        // Spread into a V: scroll ends.
        assertNotEquals(HandGesture.SCROLL, settle(c, shape(1.1f, 1.15f, 0.35f, 0.4f, gap = 0.8f), fromMs = 800))
    }

    @Test fun briefPassingShapeDoesNotScroll() {
        val c = GestureClassifier(GestureConfig())
        settle(c, shape(1.1f, 1.15f, 1.1f, 1.0f, gap = 0.25f))
        // One result in the two-finger shape, then back open: never reported.
        assertNotEquals(HandGesture.SCROLL, c.update(shape(1.1f, 1.15f, 0.35f, 0.4f, gap = 0.25f), 400))
        assertNotEquals(HandGesture.SCROLL, c.update(shape(1.1f, 1.15f, 1.1f, 1.0f, gap = 0.25f), 433))
    }

    @Test fun fingersUpScrollsDownLikeTheContentFollowing() {
        val s = TwoFingerScroll(gain = 1f)
        s.begin(0.5f, 0.5f)
        assertTrue("inside the slop nothing moves", s.move(0.5f, 0.505f).isEmpty())
        val ev = s.move(0.5f, 0.4f) // fingers up
        val start = ev[0] as TouchEvent.DragStart
        val mv = ev[1] as TouchEvent.DragMove
        assertEquals(0.5f, start.from.v, 1e-6f)
        // The virtual finger moves up with the hand: the content goes up, so you see further DOWN the page.
        assertTrue(mv.at.v < 0.5f)
        val end = s.end() as TouchEvent.DragEnd
        assertEquals(mv.at, end.at)
    }

    @Test fun sidewaysToo() {
        val s = TwoFingerScroll(gain = 1f)
        s.begin(0.5f, 0.5f)
        val mv = s.move(0.6f, 0.5f).last() as TouchEvent.DragMove
        assertEquals(0.6f, mv.at.u, 1e-5f)
    }

    @Test fun reversedFlipsBothAxes() {
        val s = TwoFingerScroll(gain = 1f, reversed = true)
        s.begin(0.5f, 0.5f)
        val mv = s.move(0.6f, 0.4f).last() as TouchEvent.DragMove
        assertEquals(0.4f, mv.at.u, 1e-5f)
        assertEquals(0.6f, mv.at.v, 1e-5f)
    }

    @Test fun neverClicks() {
        val s = TwoFingerScroll()
        s.begin(0.5f, 0.5f)
        assertNull("two fingers held still and let go: nothing at all, no click", s.end())
        s.begin(0.5f, 0.5f)
        s.move(0.5f, 0.3f)
        assertEquals(TouchEvent.Cancel, s.cancel())
    }
}
