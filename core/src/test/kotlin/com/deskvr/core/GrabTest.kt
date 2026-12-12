package com.deskvr.core

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.hand.DepthEstimator
import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandGesture
import com.deskvr.core.hand.LandmarkPredictor
import com.deskvr.core.interact.GrabEvent
import com.deskvr.core.interact.GrabFilter
import com.deskvr.core.interact.GrabMachine
import com.deskvr.core.interact.GrabMode
import com.deskvr.core.interact.GrabMotion
import com.deskvr.core.interact.GrabPhase
import com.deskvr.core.interact.GrabTarget
import com.deskvr.core.interact.HandInput
import com.deskvr.core.interact.HoverResolver
import com.deskvr.core.interact.PassthroughGeometry
import com.deskvr.core.interact.PinchTouch
import com.deskvr.core.interact.ReachCalibration
import com.deskvr.core.interact.TouchCalibration
import com.deskvr.core.interact.TouchEvent
import com.deskvr.core.interact.TouchPoint
import com.deskvr.core.interact.WindowAccess
import com.deskvr.core.interact.WindowGrabController
import com.deskvr.core.interact.WindowPart
import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Grab state machine, push/pull, two-hand scale, corner resize, hover and pinch timing. */
class GrabTest {
    private val cfg = GestureConfig()
    private val body = GrabTarget(1, WindowPart.Body)

    private fun dirYaw(yawDeg: Float, pitchDeg: Float = 0f) = ScreenPose(Math.toRadians(yawDeg.toDouble()).toFloat(), Math.toRadians(pitchDeg.toDouble()).toFloat(), 1f).direction

    // ------------------------------------------------------------------ state machine

    @Test fun hoverThenFistGrabsThenOpenReleases() {
        val m = GrabMachine(cfg)
        assertNull(m.update(true, HandGesture.OPEN, body, dirYaw(0f), 0))
        assertEquals(GrabPhase.HOVER, m.phase)
        // Fingers curling: one NONE frame, then the fist.
        m.update(true, HandGesture.NONE, null, dirYaw(0f), 40)
        val ev = m.update(true, HandGesture.FIST, null, dirYaw(0f), 90)
        assertTrue(ev is GrabEvent.Started && ev.target == body && ev.mode == GrabMode.MOVE)
        assertEquals(GrabPhase.GRABBING, m.phase)
        val end = m.update(true, HandGesture.OPEN, null, dirYaw(10f), 400)
        assertTrue(end is GrabEvent.Ended && end.reason == GrabEvent.EndReason.OPENED)
        assertEquals(GrabPhase.IDLE, m.phase)
    }

    @Test fun aBlurredFrameMidGrabDoesNotDropTheWindow() {
        // "The fist grab works but not always": a moving fist reads as relaxed or pinch-like for a few
        // frames. The grab waits for the fist instead of letting go.
        val m = GrabMachine(cfg)
        m.update(true, HandGesture.OPEN, body, dirYaw(0f), 0)
        assertTrue(m.update(true, HandGesture.FIST, null, dirYaw(0f), 50) is GrabEvent.Started)
        assertNull(m.update(true, HandGesture.NONE, null, dirYaw(2f), 100))
        assertNull(m.update(true, HandGesture.PINCH, null, dirYaw(3f), 150))
        assertNull(m.update(true, HandGesture.FIST, null, dirYaw(4f), 200))
        assertEquals(GrabPhase.GRABBING, m.phase)
        // A relaxed hand that stays relaxed does let go, after the hold time.
        m.update(true, HandGesture.NONE, null, dirYaw(4f), 250)
        val end = m.update(true, HandGesture.NONE, null, dirYaw(4f), 250 + cfg.grabLossHoldMs)
        assertTrue(end is GrabEvent.Ended)
    }

    @Test fun fistWithoutHoverDoesNotGrab() {
        val m = GrabMachine(cfg)
        assertNull(m.update(true, HandGesture.FIST, body, dirYaw(0f), 0))
        assertEquals(GrabPhase.IDLE, m.phase)
    }

    @Test fun staleHoverIsNotGrabbed() {
        val m = GrabMachine(cfg)
        m.update(true, HandGesture.OPEN, body, dirYaw(0f), 0)
        m.update(true, HandGesture.NONE, null, dirYaw(0f), 100)
        assertNull(m.update(true, HandGesture.FIST, null, dirYaw(0f), 100 + GrabMachine.HOVER_MEMORY_MS + 50))
    }

    @Test fun pinchAndWebPoseNeverGrab() {
        for (g in listOf(HandGesture.PINCH, HandGesture.WEB, HandGesture.PALM)) {
            val m = GrabMachine(cfg)
            m.update(true, HandGesture.OPEN, body, dirYaw(0f), 0)
            assertNull(m.update(true, g, body, dirYaw(0f), 50))
            assertNull(m.update(true, g, body, dirYaw(0f), 300))
            assertNull(m.update(true, HandGesture.FIST, body, dirYaw(0f), 350))
            assertEquals(GrabPhase.IDLE, m.phase)
        }
    }

    @Test fun relaxedHandHoversAndAPassingPinchStillGrabs() {
        val m = GrabMachine(cfg)
        assertNull(m.update(true, HandGesture.NONE, body, dirYaw(0f), 0))
        assertEquals(GrabPhase.HOVER, m.phase)
        m.update(true, HandGesture.PINCH, null, dirYaw(0f), 60)
        assertTrue(m.update(true, HandGesture.FIST, null, dirYaw(0f), 120) is GrabEvent.Started)
    }

    @Test fun cornerStartsResize() {
        val m = GrabMachine(cfg)
        m.update(true, HandGesture.OPEN, GrabTarget(1, WindowPart.Corner(2)), dirYaw(0f), 0)
        val ev = m.update(true, HandGesture.FIST, null, dirYaw(0f), 50)
        assertTrue(ev is GrabEvent.Started && ev.mode == GrabMode.RESIZE)
    }

    @Test fun trackingLossHoldsThenReleasesGently() {
        val m = GrabMachine(cfg)
        m.update(true, HandGesture.OPEN, body, dirYaw(0f), 0)
        m.update(true, HandGesture.FIST, null, dirYaw(0f), 50)
        assertNull(m.update(false, HandGesture.NONE, null, null, 100))
        assertEquals(GrabPhase.LOST_HOLD, m.phase)
        assertNull(m.update(false, HandGesture.NONE, null, null, 100 + cfg.grabLossHoldMs - 10))
        val ev = m.update(false, HandGesture.NONE, null, null, 100 + cfg.grabLossHoldMs + 1)
        assertTrue(ev is GrabEvent.Ended && ev.reason == GrabEvent.EndReason.LOST)
    }

    @Test fun trackingComesBackWithinHoldResumesWithoutJump() {
        val m = GrabMachine(cfg)
        m.update(true, HandGesture.OPEN, body, dirYaw(0f), 0)
        m.update(true, HandGesture.FIST, null, dirYaw(0f), 50)
        m.update(false, HandGesture.NONE, null, null, 100)
        assertNull(m.update(true, HandGesture.FIST, null, dirYaw(15f), 200))
        assertEquals(GrabPhase.GRABBING, m.phase)
        assertTrue(m.reanchorPending)
    }

    @Test fun suddenHugeJumpIsIgnored() {
        val m = GrabMachine(cfg)
        m.update(true, HandGesture.OPEN, body, dirYaw(0f), 0)
        m.update(true, HandGesture.FIST, null, dirYaw(0f), 50)
        m.update(true, HandGesture.FIST, null, dirYaw(5f), 83)
        val before = m.lastHandDir
        // Identity swap: the "hand" suddenly appears 60 degrees away.
        m.update(true, HandGesture.FIST, null, dirYaw(65f), 116)
        assertEquals(before, m.lastHandDir)
    }

    // ------------------------------------------------------------------ controller: move, push/pull, scale, resize

    private class Windows(var s: ScreenState) : WindowAccess {
        override fun state(id: Int) = if (id == s.id) s else null
        override fun setPose(id: Int, pose: ScreenPose) { s = s.copy(pose = pose) }
        override fun setSize(id: Int, size: ScreenSize) { s = s.copy(size = size) }
        override fun setTilt(id: Int, tilt: Float) { s = s.copy(tilt = tilt) }
    }

    private fun window() = ScreenState(1, ScreenKind.BROWSER, ScreenPose(0f, 0f, 1.2f), ScreenSize.fromDiagonal(32f, 16f / 9f))

    private fun noSmoothing() = cfg.copy(grabSmoothing = 0f, grabDeadZoneDeg = 0f)

    private fun grabWith(c: WindowGrabController, w: Windows, hand: Hand, dir: Vec3, reach: Float, t0: Long, part: WindowPart = WindowPart.Body): Long {
        var t = t0
        c.update(mapOf(hand to HandInput(true, HandGesture.OPEN, GrabTarget(1, part), dir, reach)), w, 0.033f, t); t += 33
        c.update(mapOf(hand to HandInput(true, HandGesture.FIST, null, dir, reach)), w, 0.033f, t); t += 33
        return t
    }

    @Test fun cornerResizeStartsFromTheHeadWhenTheHeadHasMoved() {
        // Position tracking: the head leaned 25 cm right. The hand points from there at the screen's
        // top-right corner; the resize must anchor at that corner, not 25 cm off it.
        val c = WindowGrabController(noSmoothing())
        val w = Windows(window())
        val head = Vec3(0.25f, 0f, 0f)
        val r = w.s.rect
        val corner = r.center + r.right * (r.halfWidth * 0.95f) + r.up * (r.halfHeight * 0.95f)
        val dir = (corner - head).normalized()
        var t = 0L
        c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.OPEN, GrabTarget(1, WindowPart.Corner(1)), dir, 0.5f, head)), w, 0.033f, t); t += 33
        c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dir, 0.5f, head)), w, 0.033f, t); t += 33
        val before = w.s.size
        // Holding still at the corner: no size change at all.
        c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dir, 0.5f, head)), w, 0.033f, t); t += 33
        assertEquals(before.widthM, w.s.size.widthM, 0.002f)
        // Moving out past the corner grows it.
        val out = (r.center + r.right * (r.halfWidth * 1.2f) + r.up * (r.halfHeight * 1.2f) - head).normalized()
        c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, out, 0.5f, head)), w, 0.033f, t)
        // From 95% to 120% of the half-size: about 1.26 times as big (it would be off if measured from the origin).
        assertEquals(before.widthM * 1.2f / 0.95f, w.s.size.widthM, before.widthM * 0.03f)
    }

    @Test fun aGrabLastsUntilTheHandOpens() {
        val m = GrabMachine(cfg)
        m.update(true, HandGesture.OPEN, body, dirYaw(0f), 0)
        assertTrue(m.update(true, HandGesture.FIST, null, dirYaw(0f), 33) is GrabEvent.Started)
        // A moving fist read as relaxed or pinch for a moment: still held, and the window still follows.
        assertNull(m.update(true, HandGesture.NONE, null, dirYaw(5f), 100))
        assertNull(m.update(true, HandGesture.PINCH, null, dirYaw(8f), 250))
        assertEquals(GrabPhase.GRABBING, m.phase)
        assertEquals(dirYaw(8f).x, m.lastHandDir.x, 1e-4f)
        // Out of the camera for over a second, back as anything but open: still held.
        assertNull(m.update(false, HandGesture.NONE, null, null, 300))
        assertNull(m.update(false, HandGesture.NONE, null, null, 1500))
        assertNull(m.update(true, HandGesture.NONE, null, dirYaw(8f), 1600))
        assertTrue(m.isHolding)
        // Opening the hand lets go at once.
        val ev = m.update(true, HandGesture.OPEN, null, dirYaw(8f), 1700)
        assertTrue(ev is GrabEvent.Ended && ev.reason == GrabEvent.EndReason.OPENED)
    }

    @Test fun aHandThatStaysRelaxedLetsGo() {
        val m = GrabMachine(cfg)
        m.update(true, HandGesture.OPEN, body, dirYaw(0f), 0)
        m.update(true, HandGesture.FIST, null, dirYaw(0f), 33)
        assertNull(m.update(true, HandGesture.NONE, null, dirYaw(0f), 100))
        val ev = m.update(true, HandGesture.NONE, null, dirYaw(0f), 100 + GrabMachine.RELAX_RELEASE_MS)
        assertTrue(ev is GrabEvent.Ended)
    }

    @Test fun twistingAHeldFistTiltsTheWindowInSteps() {
        val c = WindowGrabController(noSmoothing())
        val w = Windows(window())
        val d = dirYaw(0f)
        var t = 0L
        fun step(g: HandGesture, rollDeg: Float, over: GrabTarget? = null, frames: Int = 1) = repeat(frames) {
            c.update(mapOf(Hand.RIGHT to HandInput(true, g, over, d, 0.5f, roll = Math.toRadians(rollDeg.toDouble()).toFloat())), w, 0.033f, t); t += 33
        }
        fun tiltDeg() = Math.toDegrees(w.s.tilt.toDouble()).toFloat()
        step(HandGesture.OPEN, 0f, body); step(HandGesture.FIST, 0f)
        step(HandGesture.FIST, 6f, frames = 10)   // inside the dead zone: an ordinary move never tilts
        assertEquals(0f, w.s.tilt, 1e-4f)
        // Wobbling +-5 degrees around a 20 degree twist never flickers between steps.
        val seen = HashSet<Float>()
        for (i in 0 until 30) { step(HandGesture.FIST, if (i % 2 == 0) 25f else 15f); if (i > 10) seen += tiltDeg() }
        assertEquals(1, seen.size)
        step(HandGesture.FIST, 40f, frames = 15) // 32 past the dead zone -> 2 steps of 15
        assertEquals(30f, tiltDeg(), 0.5f)
        step(HandGesture.FIST, -120f, frames = 15) // far the other way: stops at flat
        assertEquals(-90f, tiltDeg(), 0.5f)
    }

    @Test fun aDroppedWindowStaysWhereItWasWhenTheHandOpened() {
        // Dylan, 11 Dec: "monitors move once I've already dropped them". Opening the hand shifts the palm
        // for a few frames before the open hand is recognised; the window must not follow that.
        val c = WindowGrabController(noSmoothing())
        val w = Windows(window())
        var t = grabWith(c, w, Hand.RIGHT, dirYaw(0f), 0.5f, 0)
        repeat(10) { c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirYaw(20f), 0.5f)), w, 0.033f, t); t += 33 }
        val dropped = w.s.pose.yaw
        // The hand opens: 4 frames still read as a fist while the palm slides 6 degrees, then it reads open.
        for (k in 1..4) { c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirYaw(20f + 1.5f * k), 0.5f)), w, 0.033f, t); t += 33 }
        c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.OPEN, null, dirYaw(26f), 0.5f)), w, 0.033f, t); t += 33
        assertNull(c.held(Hand.RIGHT))
        assertEquals(Math.toDegrees(dropped.toDouble()), Math.toDegrees(w.s.pose.yaw.toDouble()), 1.6)
    }

    @Test fun aRelaxedReleaseDoesNotDriftEither() {
        val c = WindowGrabController(noSmoothing())
        val w = Windows(window())
        var t = grabWith(c, w, Hand.RIGHT, dirYaw(0f), 0.5f, 0)
        repeat(5) { c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirYaw(10f), 0.5f)), w, 0.033f, t); t += 33 }
        val dropped = w.s.pose.yaw
        // A loosely opened hand reads as "neither" and drifts away until the relax timeout lets go.
        var k = 0
        while (c.held(Hand.RIGHT) != null && k < 40) { k++; c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.NONE, null, dirYaw(10f + k), 0.5f)), w, 0.033f, t); t += 33 }
        assertNull(c.held(Hand.RIGHT))
        assertEquals(Math.toDegrees(dropped.toDouble()), Math.toDegrees(w.s.pose.yaw.toDouble()), 0.6)
    }

    @Test fun aWindowMovedOverheadLiesFlatFacingYou() {
        val c = WindowGrabController(noSmoothing())
        val w = Windows(window())
        var t = grabWith(c, w, Hand.RIGHT, dirYaw(0f), 0.5f, 0)
        for (p in listOf(15f, 30f, 45f)) { c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirYaw(0f, p), 0.5f)), w, 0.033f, t); t += 33 }
        assertEquals(45f, Math.toDegrees(w.s.pose.pitch.toDouble()).toFloat(), 1f)
        assertEquals(-45f, Math.toDegrees(w.s.tilt.toDouble()).toFloat(), 1f) // leans to face you
    }

    @Test fun aScreenCanGoAlmostOverhead() {
        val p = GrabMotion.targetPose(ScreenPose(0f, 1.0f, 1.2f), dirYaw(0f), dirYaw(0f, 40f), 0.5f, 0.5f, cfg)
        assertTrue(Math.toDegrees(p.pitch.toDouble()) > 80.0)
    }

    @Test fun heldWindowFollowsHandKeepingOffset() {
        val c = WindowGrabController(noSmoothing())
        val w = Windows(window())
        var t = grabWith(c, w, Hand.RIGHT, dirYaw(-10f), 0.5f, 0)
        assertEquals(1, c.held(Hand.RIGHT))
        // Hand moves 20 degrees to the left: the window (which was 10 degrees left of the hand) follows.
        c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirYaw(10f), 0.5f)), w, 0.033f, t); t += 33
        assertEquals(20f, Math.toDegrees(w.s.pose.yaw.toDouble()).toFloat(), 0.5f)
        assertEquals(1.2f, w.s.pose.distance, 0.01f)
    }

    @Test fun pushPullMapsReachToDistanceAndClamps() {
        val start = ScreenPose(0f, 0f, 1.2f)
        val d = dirYaw(0f)
        val further = GrabMotion.targetPose(start, d, d, 0.4f, 0.6f, cfg)
        val closer = GrabMotion.targetPose(start, d, d, 0.4f, 0.2f, cfg)
        assertTrue(further.distance > 1.2f && closer.distance < 1.2f)
        // A full arm sweep spans the whole 0.5..4 m range and never beyond.
        assertEquals(cfg.windowFarM, GrabMotion.targetPose(ScreenPose(0f, 0f, 0.5f), d, d, 0f, 1f, cfg).distance, 0.01f)
        assertEquals(cfg.windowFarM, GrabMotion.targetPose(start, d, d, 0f, 1f, cfg).distance, 0.01f)
        assertEquals(cfg.windowNearM, GrabMotion.targetPose(start, d, d, 1f, 0f, cfg).distance, 0.01f)
    }

    @Test fun twoFistsOnOneWindowScaleIt() {
        val c = WindowGrabController(noSmoothing())
        val w = Windows(window())
        val startW = w.s.size.widthIn
        var t = grabWith(c, w, Hand.LEFT, dirYaw(10f), 0.5f, 0)
        // Second hand joins on the same window.
        c.update(mapOf(
            Hand.LEFT to HandInput(true, HandGesture.FIST, null, dirYaw(10f), 0.5f),
            Hand.RIGHT to HandInput(true, HandGesture.OPEN, body, dirYaw(-10f), 0.5f)), w, 0.033f, t); t += 33
        c.update(mapOf(
            Hand.LEFT to HandInput(true, HandGesture.FIST, null, dirYaw(10f), 0.5f),
            Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirYaw(-10f), 0.5f)), w, 0.033f, t); t += 33
        assertEquals(GrabMode.SCALE, c.machine(Hand.LEFT).mode)
        // Hands move apart: 20 -> 30 degrees => 1.5x.
        c.update(mapOf(
            Hand.LEFT to HandInput(true, HandGesture.FIST, null, dirYaw(15f), 0.5f),
            Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirYaw(-15f), 0.5f)), w, 0.033f, t); t += 33
        assertEquals(startW * 1.5f, w.s.size.widthIn, 0.3f)
        // Way apart: capped at 50 inches per side.
        c.update(mapOf(
            Hand.LEFT to HandInput(true, HandGesture.FIST, null, dirYaw(14f + 10f), 0.5f),
            Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirYaw(-24f), 0.5f)), w, 0.033f, t); t += 33
        assertTrue(w.s.size.widthIn <= 50.01f && w.s.size.heightIn <= 50.01f)
        // One hand lets go: the other keeps moving the window.
        c.update(mapOf(
            Hand.LEFT to HandInput(true, HandGesture.OPEN, null, dirYaw(24f), 0.5f),
            Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirYaw(-24f), 0.5f)), w, 0.033f, t)
        assertEquals(GrabMode.MOVE, c.machine(Hand.RIGHT).mode)
    }

    @Test fun twoHandResizeKeepsWorkingThroughATrackingGap() {
        // Dylan, 11 Dec: two-hand resize "does not work". It only ran on frames where the LEFT hand was a
        // tracked fist, so a flicker of that hand froze it, and its return made the size jump.
        val c = WindowGrabController(noSmoothing())
        val w = Windows(window())
        val startW = w.s.size.widthIn
        fun both(l: HandInput, r: HandInput, t: Long) = c.update(mapOf(Hand.LEFT to l, Hand.RIGHT to r), w, 0.033f, t)
        fun fist(yaw: Float) = HandInput(true, HandGesture.FIST, null, dirYaw(yaw), 0.5f)
        val gone = HandInput(false, HandGesture.NONE, null, null, 0f)
        var t = grabWith(c, w, Hand.LEFT, dirYaw(10f), 0.5f, 0)
        both(fist(10f), HandInput(true, HandGesture.OPEN, body, dirYaw(-10f), 0.5f), t); t += 33
        both(fist(10f), fist(-10f), t); t += 33
        assertEquals(GrabMode.SCALE, c.machine(Hand.RIGHT).mode)
        // Left hand drops out of tracking; the right hand keeps stretching: 20 -> 25 degrees apart.
        both(gone, fist(-15f), t); t += 33
        assertEquals(GrabMode.SCALE, c.machine(Hand.RIGHT).mode)
        assertEquals(startW * 1.25f, w.s.size.widthIn, 0.3f)
        val during = w.s.size.widthIn
        // Left hand comes back where it was: no jump.
        both(fist(10f), fist(-15f), t); t += 33
        both(fist(10f), fist(-15f), t); t += 33
        assertEquals(during, w.s.size.widthIn, 0.3f)
        // And stretching still works after it: 25 -> 30 degrees => 1.2x more.
        both(fist(15f), fist(-15f), t); t += 33
        assertEquals(during * 1.2f, w.s.size.widthIn, 0.4f)
    }

    @Test fun aPinchClicksWhereYouPointedJustBefore() {
        val aim = com.deskvr.core.interact.PrePinchAim<String>()
        val r = { x: Float -> com.deskvr.core.math.Ray(Vec3.ZERO, Vec3(x, 0f, -1f).normalized()) }
        aim.record(0, "play", r(0f)); aim.record(33, "play", r(0f)); aim.record(66, "play", r(0f))
        aim.record(100, "seek bar", r(0.05f)); aim.record(133, "seek bar", r(0.06f)) // fingers closing, aim slides
        assertEquals("play", aim.pick(190)!!.target)
        // Nothing recent: use the live aim.
        assertNull(aim.pick(2000))
    }

    @Test fun recenterPalmHoldSurvivesFlicker() {
        val h = com.deskvr.core.hand.HoldTimer(1500)
        var fired = false
        var t = 0L
        while (t <= 1700) {
            val active = (t / 33) % 6 != 5L // one frame in six reads as something else
            if (h.consumeFired(h.update(active, t))) fired = true
            t += 33
        }
        assertTrue(fired)
        // A real stop (hand down for longer than the grace) restarts it.
        val h2 = com.deskvr.core.hand.HoldTimer(1500)
        h2.update(true, 0); h2.update(true, 1000); h2.update(false, 1100); h2.update(false, 1600)
        assertTrue(h2.update(true, 1633) < 0.1f)
    }

    @Test fun cornerResizeKeepsAspectAndLimits() {
        val c = WindowGrabController(noSmoothing())
        val w = Windows(window())
        val aspect = w.s.size.aspect
        val half = Math.toDegrees(kotlin.math.atan2(w.s.size.widthM / 2.0, 1.2)).toFloat()
        var t = grabWith(c, w, Hand.RIGHT, dirYaw(-half), 0.5f, 0, WindowPart.Corner(1))
        c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirYaw(-half * 1.3f), 0.5f)), w, 0.033f, t); t += 33
        assertTrue(w.s.size.widthIn > 27f)
        assertEquals(aspect, w.s.size.aspect, 0.01f)
        c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirYaw(-2f), 0.5f)), w, 0.033f, t)
        // Phone-sized is the floor (mission: phone size up to about 45 in), never smaller.
        assertTrue(w.s.size.heightIn >= ScreenSize.MIN_SIDE_IN - 1e-3f && w.s.size.diagonalIn >= ScreenSize.MIN_DIAGONAL_IN - 1e-3f)
    }

    /** Direction from the head to a point on the window's plane (window straight ahead at 1.2 m). */
    private fun dirTo(xM: Float, yM: Float) = Vec3(xM, yM, -1.2f).normalized()

    @Test fun cornerResizeDoesNotJumpWhenTheGrabStartsNearTheCorner() {
        // The hover target is forgiving, so the fist often closes a few cm inside the corner. The old
        // maths sized the window to the hand at once (a visible jump). Now nothing changes until the hand moves.
        val c = WindowGrabController(noSmoothing())
        val w = Windows(window())
        val start = w.s.size
        val hx = w.s.size.widthM / 2f * 0.85f; val hy = w.s.size.heightM / 2f * 0.85f
        var t = grabWith(c, w, Hand.RIGHT, dirTo(hx, hy), 0.5f, 0, WindowPart.Corner(1))
        c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirTo(hx, hy), 0.5f)), w, 0.033f, t); t += 33
        assertEquals(start.widthIn, w.s.size.widthIn, 0.05f)
        assertEquals(start.heightIn, w.s.size.heightIn, 0.05f)
        // Moving the hand 20% further out makes it 20% bigger.
        c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirTo(hx * 1.2f, hy * 1.2f), 0.5f)), w, 0.033f, t)
        assertEquals(start.widthIn * 1.2f, w.s.size.widthIn, 0.3f)
    }

    @Test fun aspectLockedCornerShrinksWithASidewaysMoveToo() {
        // Old maths took the larger of the two axis changes, so moving the hand only sideways inward could never shrink.
        val c = WindowGrabController(noSmoothing())
        val w = Windows(window())
        val start = w.s.size
        val hx = w.s.size.widthM / 2f; val hy = w.s.size.heightM / 2f
        var t = grabWith(c, w, Hand.RIGHT, dirTo(hx, hy), 0.5f, 0, WindowPart.Corner(1))
        c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirTo(hx * 0.6f, hy), 0.5f)), w, 0.033f, t); t += 33
        assertTrue("width ${w.s.size.widthIn} vs ${start.widthIn}", w.s.size.widthIn < start.widthIn * 0.9f)
        assertEquals(start.aspect, w.s.size.aspect, 0.01f)
        // And only upward makes it bigger.
        c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirTo(hx, hy * 1.5f), 0.5f)), w, 0.033f, t)
        assertTrue(w.s.size.widthIn > start.widthIn * 1.05f)
    }

    @Test fun freeCornerResizeChangesWidthAndHeightSeparately() {
        val c = WindowGrabController(noSmoothing())
        val w = Windows(window().copy(aspectLocked = false))
        val start = w.s.size
        val hx = w.s.size.widthM / 2f; val hy = w.s.size.heightM / 2f
        val t = grabWith(c, w, Hand.RIGHT, dirTo(-hx, -hy), 0.5f, 0, WindowPart.Corner(3))
        c.update(mapOf(Hand.RIGHT to HandInput(true, HandGesture.FIST, null, dirTo(-hx * 1.25f, -hy), 0.5f)), w, 0.033f, t)
        assertEquals(start.widthIn * 1.25f, w.s.size.widthIn, 0.3f)
        assertEquals(start.heightIn, w.s.size.heightIn, 0.2f)
    }

    @Test fun deadZoneAndSmoothingStopJitter() {
        val f = GrabFilter(cfg)
        val p = ScreenPose(0f, 0f, 1.2f)
        f.reset(p)
        // Tiny back-and-forth noise below the dead zone: the window doesn't move at all.
        repeat(20) { i ->
            val n = Math.toRadians((if (i % 2 == 0) 0.15 else -0.15)).toFloat()
            val out = f.filter(p.copy(yaw = n, distance = 1.2f + (if (i % 2 == 0) 0.005f else -0.005f)), 1f / 120f)
            assertEquals(0f, out.yaw, 1e-6f)
            assertEquals(1.2f, out.distance, 1e-6f)
        }
        // A real move gets there smoothly (no overshoot).
        var out = p
        repeat(120) { out = f.filter(p.copy(yaw = 0.3f), 1f / 120f) }
        assertTrue(out.yaw in 0.29f..0.3f)
    }

    @Test fun depthIsClampedAndSmoothed() {
        val d = DepthEstimator(cfg)
        var t = 0.0
        d.update(5f, t)
        assertTrue(d.depthM <= DepthEstimator.MAX_M)
        d.reset()
        repeat(60) { i -> d.update(0.4f + (if (i % 2 == 0) 0.05f else -0.05f), t); t += 1 / 30.0 }
        assertTrue(abs(d.depthM - 0.4f) < 0.03f)
        assertEquals(0f, DepthEstimator.reachOf(0.1f, cfg), 1e-6f)
        assertEquals(1f, DepthEstimator.reachOf(0.8f, cfg), 1e-6f)
    }

    @Test fun predictorExtrapolatesButCaps() {
        val p = LandmarkPredictor(maxAheadMs = 40)
        p.push(arrayOf(Vec3(0f, 0f, -0.4f)), 0)
        p.push(arrayOf(Vec3(0.033f, 0f, -0.4f)), 33)
        assertEquals(0.053f, p.at(53)!![0].x, 1e-3f)
        // Far in the future: capped at 40 ms ahead.
        assertEquals(0.073f, p.at(1000)!![0].x, 1e-3f)
    }

    // ------------------------------------------------------------------ hover hit testing

    /** Two side-by-side fake targets: A for x < 0, B for x >= 3 degrees; a gap between. */
    private fun hits(offsetDeg: Float): (Float, Float) -> String? = { dx, _ ->
        val x = offsetDeg + dx
        when { x < 0f && x > -20f -> "A"; x >= 3f && x < 20f -> "B"; else -> null }
    }

    @Test fun hoverSnapsToNearbyTarget() {
        val r = HoverResolver<String>(snapDeg = 1.5f, enlargeDeg = 2.5f, switchMs = 80)
        assertEquals("A", r.update(0, hits(-5f)))
        r.reset()
        // In the gap but 1 degree from A: magnetic snap.
        assertEquals("A", r.update(0, hits(1f)))
        r.reset()
        // In the middle of the gap, 1.5 from both: whichever has more probe hits, deterministic.
        assertNotNull(r.candidate(hits(1.5f)))
        r.reset()
        assertNull(r.update(0, hits(30f)))
    }

    @Test fun hoverHasHysteresisBetweenNeighbours() {
        val r = HoverResolver<String>(snapDeg = 1.5f, enlargeDeg = 2.5f, switchMs = 80)
        assertEquals("A", r.update(0, hits(-1f)))
        // Fingertip crosses onto B but A is still within the enlarged area: stays A briefly.
        assertEquals("A", r.update(10, hits(2.2f)))
        assertEquals("A", r.update(50, hits(2.4f)))
        // Held on B long enough: switches.
        r.update(60, hits(3.5f))
        assertEquals("B", r.update(150, hits(3.5f)))
    }

    // ------------------------------------------------------------------ pinch click vs hold

    @Test fun quickPinchIsAClick() {
        val p = PinchTouch(cfg)
        val at = TouchPoint(0.3f, 0.4f)
        assertTrue(p.press(at, dirYaw(0f), 0) is TouchEvent.Down)
        assertNull(p.move(TouchPoint(0.31f, 0.4f), dirYaw(0.3f), 100))
        assertEquals(TouchEvent.Click(at), p.release(TouchPoint(0.31f, 0.4f), 200))
    }

    @Test fun slowPinchStillClicksAndLongHoldIsALongPress() {
        val p = PinchTouch(cfg)
        p.press(TouchPoint(0.5f, 0.5f), dirYaw(0f), 0)
        assertTrue(p.release(TouchPoint(0.5f, 0.5f), cfg.clickMaxMs + 100) is TouchEvent.Click)
        p.press(TouchPoint(0.5f, 0.5f), dirYaw(0f), 0)
        assertNull(p.move(TouchPoint(0.5f, 0.5f), dirYaw(0f), cfg.longPressMs - 10))
        assertTrue(p.move(TouchPoint(0.5f, 0.5f), dirYaw(0f), cfg.longPressMs + 1) is TouchEvent.LongPress)
        assertTrue(p.release(TouchPoint(0.5f, 0.5f), cfg.longPressMs + 200) is TouchEvent.LongPressEnd)
    }

    @Test fun aHandBlurringOutWhileClosingStillGrabs() {
        val m = GrabMachine(cfg)
        m.update(true, HandGesture.OPEN, body, dirYaw(0f), 0)
        m.update(false, HandGesture.NONE, null, null, 100) // blurred while curling
        val ev = m.update(true, HandGesture.FIST, null, dirYaw(0f), 200)
        assertTrue(ev is GrabEvent.Started)
    }

    @Test fun pinchAndMoveScrolls() {
        val p = PinchTouch(cfg)
        p.press(TouchPoint(0.5f, 0.5f), dirYaw(0f), 0)
        val start = p.move(TouchPoint(0.5f, 0.45f), dirYaw(0f, 9f), 50)
        assertTrue(start is TouchEvent.DragStart && !start.afterLongPress)
        assertTrue(p.move(TouchPoint(0.5f, 0.4f), dirYaw(0f, 11f), 80) is TouchEvent.DragMove)
        assertTrue(p.release(TouchPoint(0.5f, 0.4f), 120) is TouchEvent.DragEnd)
        // Fist or tracking loss mid-pinch: cancelled, never a click.
        p.press(TouchPoint(0.5f, 0.5f), dirYaw(0f), 0)
        assertEquals(TouchEvent.Cancel, p.cancel())
    }

    // ------------------------------------------------------------------ passthrough mapping and calibration

    @Test fun passthroughMappingRoundTrips() {
        val g = PassthroughGeometry.from(70f, 4f / 3f, 1.1f, 0.05f, -0.02f)
        for ((x, y) in listOf(0.5f to 0.5f, 0.1f to 0.9f, 0.8f to 0.2f)) {
            val (ix, iy) = g.imageFor(g.directionFor(x, y))!!
            assertEquals(x, ix, 1e-4f); assertEquals(y, iy, 1e-4f)
        }
        // Image centre with zero offset looks straight ahead.
        val c = PassthroughGeometry.from(70f, 4f / 3f, 1f, 0f, 0f).directionFor(0.5f, 0.5f)
        assertEquals(-1f, c.z, 1e-5f)
        // A fingertip on the right of the image is to the right in the world after head rotation too.
        val ray = com.deskvr.core.interact.TouchRay.build(0.8f, 0.5f, g, TouchCalibration.NONE, Quat.IDENTITY)
        assertTrue(ray.direction.x > 0f)
    }

    @Test fun reachCalibrationRecoversOffsetAndScale() {
        val truth = TouchCalibration(0.03f, -0.02f, 1.08f)
        val samples = ReachCalibration.DOTS.map { (tx, ty) ->
            // tip such that truth.apply(tip) == target
            val px = (tx - 0.5f - truth.offsetX) / truth.scale + 0.5f
            val py = (ty - 0.5f - truth.offsetY) / truth.scale + 0.5f
            ReachCalibration.Sample(px, py, tx, ty)
        }
        val fit = ReachCalibration.fitTouch(samples)
        assertEquals(truth.offsetX, fit.offsetX, 1e-3f)
        assertEquals(truth.offsetY, fit.offsetY, 1e-3f)
        assertEquals(truth.scale, fit.scale, 1e-3f)
        assertTrue(ReachCalibration.rmsError(fit, samples) < 1e-3f)
        val (near, far) = ReachCalibration.fitReach(listOf(0.2f, 0.21f, 0.22f), listOf(0.55f, 0.6f, 0.62f), 0.22f, 0.58f)
        assertTrue(near < 0.23f && far > 0.55f)
        // Nonsense input falls back to defaults.
        assertEquals(0.22f to 0.58f, ReachCalibration.fitReach(listOf(0.4f), listOf(0.42f), 0.22f, 0.58f))
    }
}

class CalibrationControllerTest {
    @org.junit.Test fun walksThroughDotsNearAndFar() {
        val c = com.deskvr.core.interact.CalibrationController()
        var t = 1000L
        c.start(t)
        // Fingertip consistently 0.03 left of and 0.02 above each dot.
        while (c.currentDot != null) {
            val (x, y) = c.currentDot!!
            org.junit.Assert.assertTrue(c.onPinch(x - 0.03f, y - 0.02f, t)); t += 700
        }
        org.junit.Assert.assertEquals(com.deskvr.core.interact.CalibrationController.Step.NEAR, c.step)
        repeat(40) { c.onFrame(0.20f, t); t += 100 }
        org.junit.Assert.assertEquals(com.deskvr.core.interact.CalibrationController.Step.FAR, c.step)
        repeat(40) { c.onFrame(0.55f, t); t += 100 }
        org.junit.Assert.assertEquals(com.deskvr.core.interact.CalibrationController.Step.DONE, c.step)
        val r = c.result(0.22f, 0.58f)
        org.junit.Assert.assertEquals(0.03f, r.touch.offsetX, 0.005f)
        org.junit.Assert.assertEquals(0.02f, r.touch.offsetY, 0.005f)
        org.junit.Assert.assertEquals(0.20f, r.reachNearM, 0.01f)
        org.junit.Assert.assertEquals(0.55f, r.reachFarM, 0.01f)
        org.junit.Assert.assertTrue(r.rmsError < 0.005f)
    }

    @org.junit.Test fun pinchOutsideTouchStepIsIgnored() {
        val c = com.deskvr.core.interact.CalibrationController()
        org.junit.Assert.assertFalse(c.onPinch(0.5f, 0.5f, 0))
        org.junit.Assert.assertFalse(c.active)
    }

}
