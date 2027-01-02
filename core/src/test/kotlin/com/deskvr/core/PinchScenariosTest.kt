package com.deskvr.core

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.hand.GestureClassifier
import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandGesture
import com.deskvr.core.hand.HandShape
import com.deskvr.core.interact.GrabTarget
import com.deskvr.core.interact.HandInput
import com.deskvr.core.interact.PinchLifecycle
import com.deskvr.core.interact.PinchTouch
import com.deskvr.core.interact.TouchEvent
import com.deskvr.core.interact.TouchPoint
import com.deskvr.core.interact.WindowAccess
import com.deskvr.core.interact.WindowGrabController
import com.deskvr.core.interact.WindowPart
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pinch scenarios end to end through the same code the headset runs: hand measurements -> GestureClassifier
 * -> PinchLifecycle -> PinchTouch (head-relative direction) -> touch events, at the 30 results a second the
 * phone delivers. Finger measurements are the ones logged on Dylan's S23 (10-12 Dec). What this cannot prove:
 * the camera/tracker itself, and what a web page, PC or phone app does with the event (that needs the phone).
 */
class PinchScenariosTest {
    private val cfg = GestureConfig()
    private fun shape(i: Float, m: Float, r: Float, p: Float, pinch: Float, thumbOut: Boolean = true) =
        HandShape(floatArrayOf(i, m, r, p), pinch, thumbOut, false)
    private fun pinchShape(p: Float) = shape(1.00f, 0.71f, 0.60f, 0.69f, p)
    private val open = shape(1.10f, 1.10f, 1.05f, 0.95f, 1.0f)
    private val fist = shape(0.33f, 0.19f, 0.16f, 0.44f, 0.20f, thumbOut = false)

    private fun dir(yawDeg: Float): Vec3 { val r = Math.toRadians(yawDeg.toDouble()); return Vec3(-sin(r).toFloat(), 0f, -cos(r).toFloat()) }

    /** One frame of the hand: its measurements and where it points (head-relative degrees). */
    data class F(val s: HandShape, val yaw: Float = 0f)

    private class Run(cfg: GestureConfig) {
        val cls = GestureClassifier(cfg); val life = PinchLifecycle(); val touch = PinchTouch(cfg)
        val events = ArrayList<TouchEvent>(); val gestures = ArrayList<HandGesture>()
    }

    private fun run(frames: List<F>): Run {
        val r = Run(cfg)
        var t = 0L
        for (f in frames) {
            val g = r.cls.update(f.s, t); r.gestures += g
            when (r.life.onGesture(g, t)) {
                PinchLifecycle.Action.BEGIN -> r.events += r.touch.press(TouchPoint(0.5f, 0.5f), dir(f.yaw), t)
                PinchLifecycle.Action.END -> r.events += r.touch.release(TouchPoint(0.5f, 0.5f), t)
                PinchLifecycle.Action.CANCEL -> r.touch.cancel()?.let { r.events += it }
                PinchLifecycle.Action.NONE -> if (r.touch.active) r.touch.move(TouchPoint(0.5f, 0.5f), dir(f.yaw), t)?.let { r.events += it }
            }
            t += 33
        }
        return r
    }

    private fun frames(n: Int, f: (Int) -> F) = List(n) { f(it) }
    private fun clicks(r: Run) = r.events.count { it is TouchEvent.Click }

    @Test fun quickPinch() {
        val r = run(frames(5) { F(open) } + frames(9) { F(pinchShape(0.22f)) } + frames(10) { F(open) })
        assertEquals(r.events.toString(), 1, clicks(r))
    }

    @Test fun pinchHeldEightSecondsWithAShakyHand() {
        val r = run(frames(5) { F(open) } + frames(240) { F(pinchShape(0.25f), if (it % 2 == 0) 1.5f else -1.5f) } + frames(10) { F(open) })
        assertEquals(r.events.toString(), 1, clicks(r))
        assertTrue(r.events.none { it is TouchEvent.DragStart })
    }

    @Test fun pinchThatReadsLooseAfterItsFirstSample() {
        val loose = listOf(0.36f, 0.45f, 0.48f, 0.44f, 0.50f, 0.47f, 0.46f, 0.49f)
        val r = run(frames(5) { F(open) } + loose.map { F(pinchShape(it)) } + frames(10) { F(open) })
        assertEquals(r.events.toString(), 1, clicks(r))
    }

    @Test fun pinchThatCurlsIntoAFistStillClicksAndDoesNotGrab() {
        // 0.6 s pinch, then the hand tightens into a fist and stays one.
        val r = run(frames(5) { F(open) } + frames(18) { F(pinchShape(0.2f)) } + frames(30) { F(fist) })
        assertEquals(r.events.toString(), 1, clicks(r))
        // The window under the hand is not grabbed by that fist (the headset passes NONE while blocked).
        val grabs = WindowGrabController(cfg)
        val w = OneWindow()
        var t = 0L
        val endT = 5 * 33L + 18 * 33L
        while (t < endT + 30 * 33L) {
            val g = r.gestures[(t / 33).toInt()]
            val blocked = t >= endT && r.life.blocksGrab(t, touchActive = false, holdingWindow = false) ||
                (t < endT && g == HandGesture.PINCH)
            val over = if (t < 5 * 33L) GrabTarget(1, WindowPart.Body) else null
            grabs.update(mapOf(Hand.RIGHT to HandInput(true, if (blocked) HandGesture.NONE else g, if (blocked) null else over, dir(0f), 0.5f)), w, 0.033f, t)
            assertEquals("no grab at $t", null, grabs.held(Hand.RIGHT))
            t += 33
        }
    }

    @Test fun aFistFormingIsNeverAClick() {
        // Thumb passes the index for two samples on the way to a fist.
        val r = run(frames(5) { F(open) } + frames(2) { F(pinchShape(0.25f)) } + frames(20) { F(fist) })
        assertEquals(r.events.toString(), 0, clicks(r))
    }

    @Test fun aQuickSwipeScrollsInsteadOfClicking() {
        val r = run(frames(5) { F(open) } + frames(15) { F(pinchShape(0.22f), it * 1.5f) } + frames(10) { F(open) })
        assertEquals(0, clicks(r))
        assertTrue(r.events.toString(), r.events.any { it is TouchEvent.DragStart } && r.events.any { it is TouchEvent.DragEnd })
    }

    @Test fun twoClicksInARow() {
        val one = frames(8) { F(pinchShape(0.22f)) } + frames(8) { F(open) }
        val r = run(frames(5) { F(open) } + one + one)
        assertEquals(r.events.toString(), 2, clicks(r))
    }

    private class OneWindow : WindowAccess {
        var s = ScreenState(1, ScreenKind.PC_MONITOR, ScreenPose(0f, 0f, 1.2f), ScreenSize.fromDiagonal(27f, 16f / 9f))
        override fun state(id: Int) = if (id == 1) s else null
        override fun setPose(id: Int, pose: ScreenPose) { s = s.copy(pose = pose) }
        override fun setSize(id: Int, size: ScreenSize) { s = s.copy(size = size) }
    }
}
