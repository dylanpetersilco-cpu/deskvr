package com.deskvr.core.interact

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandGesture
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.ScreenManipulator
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState

/** The renderer's windows, as seen by the grab logic. */
interface WindowAccess {
    fun state(id: Int): ScreenState?
    fun setPose(id: Int, pose: ScreenPose)
    fun setSize(id: Int, size: ScreenSize)
    /** Lean of the panel about its horizontal axis (radians, positive = top away from you). */
    fun setTilt(id: Int, tilt: Float) {}
}

/** Everything the grab logic needs from one hand for one frame. */
data class HandInput(
    val present: Boolean,
    val gesture: HandGesture,
    /** Window part under the open hand (null if nothing or not reaching). */
    val over: GrabTarget?,
    /** World direction of the hand (touch ray through the palm). */
    val handDir: Vec3?,
    /** 0..1 smoothed reach. */
    val reach: Float,
    /** Where the hand ray starts: the head position (zero unless position tracking is on). */
    val origin: Vec3 = Vec3.ZERO,
    /**
     * Twist of the hand in the camera picture (radians, the knuckle line's angle; grows when the hand turns
     * clockwise as you see it), or null. Twisting a fist while holding a window tilts it.
     */
    val roll: Float? = null,
)

/**
 * Both hands' grabs: move (one fist), two-hand resize (a fist from each hand on the same window: pull
 * apart or together; sideways changes width, vertically height, unless the shape lock is on, then both
 * scale together) which is the main way to resize, and one-hand corner resize (fist on a corner). Size stays inside ScreenSize limits (2-50 in per side, 5-55 in diagonal).
 */
class WindowGrabController(config: GestureConfig = GestureConfig()) {
    var config: GestureConfig = config
        set(v) { field = v; machines.values.forEach { it.config = v }; filters.values.forEach { it.config = v } }

    val machines = mapOf(Hand.LEFT to GrabMachine(config), Hand.RIGHT to GrabMachine(config))
    private val filters = mapOf(Hand.LEFT to GrabFilter(config), Hand.RIGHT to GrabFilter(config))
    private val rollStart = HashMap<Hand, Float>()
    private val tiltStart = HashMap<Hand, Float>()
    private var scaleStartA: Vec3? = null
    /** Smoothed twist (radians past the start) and the tilt detent it sits on, per hand. */
    private val twistSmooth = HashMap<Hand, Float>()
    private val twistStep = HashMap<Hand, Int>()
    /** Recent window poses per hand while moving, to undo the drift of the hand opening on release. */
    private val poseHistory = mapOf(Hand.LEFT to ArrayDeque<Triple<Long, ScreenPose, Float>>(), Hand.RIGHT to ArrayDeque<Triple<Long, ScreenPose, Float>>())
    /** Last time each hand was a firm fist or pinch while holding. */
    private val lastFirmMs = HashMap<Hand, Long>()
    private var scaleStartB: Vec3? = null

    /** Last event per frame (for haptics/sound), cleared every [update]. */
    val events = ArrayList<Pair<Hand, GrabEvent>>()

    fun machine(h: Hand) = machines.getValue(h)

    /** Window id held by [h], or null. */
    fun held(h: Hand): Int? = machine(h).takeIf { it.isHolding }?.target?.windowId

    fun hovered(h: Hand): GrabTarget? = machine(h).takeIf { it.phase == GrabPhase.HOVER }?.target

    fun isHeld(windowId: Int) = Hand.entries.any { held(it) == windowId }

    fun update(inputs: Map<Hand, HandInput>, windows: WindowAccess, dtSec: Float, nowMs: Long) {
        events.clear()
        for (h in Hand.entries) {
            val inp = inputs[h] ?: HandInput(false, HandGesture.NONE, null, null, 0f)
            val m = machine(h)
            val ev = m.update(inp.present, inp.gesture, inp.over, inp.handDir, nowMs)
            if (m.phase == GrabPhase.GRABBING && (inp.gesture == HandGesture.FIST || inp.gesture == HandGesture.PINCH)) lastFirmMs[h] = nowMs
            if (ev != null) { events += h to ev; onEvent(h, ev, inputs, windows, nowMs) }
            if (m.reanchorPending) {
                m.reanchorPending = false
                anchor(h, inputs, windows)
            }
        }
        for (h in Hand.entries) {
            val m = machine(h)
            if (m.phase != GrabPhase.GRABBING) continue
            val id = m.target?.windowId ?: continue
            val s = windows.state(id) ?: run { m.cancel()?.let { events += h to it }; continue }
            val inp = inputs[h] ?: continue
            when (m.mode) {
                GrabMode.MOVE -> {
                    val start = m.startPose ?: continue
                    val t = GrabMotion.targetPose(start, m.startHandDir, m.lastHandDir, m.startReach, inp.reach, config)
                    val pose = filters.getValue(h).filter(t, dtSec)
                    windows.setPose(id, pose)
                    // Like a headset, a moved window turns to face you: move it overhead and it lies flat on the
                    // ceiling, 45 degrees up and it leans 45 degrees. Twisting the fist like a knob adds a lean
                    // of your own on top (clockwise: top away; anticlockwise: top toward you), after a small dead
                    // zone so ordinary moves don't add any.
                    // The twist is smoothed and moves the window in 15-degree steps (detents) with some
                    // hysteresis: the knuckle line wobbles by several degrees from frame to frame, and a
                    // continuous mapping made the tilt jitter and hard to set (Dylan, 11 Dec: "you can barely
                    // control the tilting").
                    val roll = inp.roll
                    val r0 = rollStart[h]
                    if (roll != null && r0 == null) rollStart[h] = roll
                    else if (roll != null && r0 != null) {
                        val raw = wrap(roll - r0)
                        val prev = twistSmooth[h] ?: raw
                        val a = (dtSec / TILT_SMOOTH_S).coerceIn(0f, 1f)
                        val d = prev + (raw - prev) * a
                        twistSmooth[h] = d
                        val dz = Math.toRadians(TILT_DEAD_ZONE_DEG.toDouble()).toFloat()
                        val past = if (kotlin.math.abs(d) <= dz) 0f else (d - kotlin.math.sign(d) * dz) * TILT_GAIN
                        val stepRad = Math.toRadians(TILT_STEP_DEG.toDouble()).toFloat()
                        val cur = twistStep[h] ?: 0
                        val x = past / stepRad
                        // Change detent only once clearly past the halfway point (hysteresis).
                        twistStep[h] = if (kotlin.math.abs(x - cur) > 0.5f + TILT_HYSTERESIS) kotlin.math.round(x).toInt() else cur
                    }
                    val twist = (twistStep[h] ?: 0) * Math.toRadians(TILT_STEP_DEG.toDouble()).toFloat()
                    val tilt = (-pose.pitch + (tiltStart[h] ?: 0f) + twist).coerceIn(-MAX_TILT, MAX_TILT)
                    if (kotlin.math.abs(tilt - s.tilt) > 1e-3f) windows.setTilt(id, tilt)
                    val hist = poseHistory.getValue(h)
                    hist.addLast(Triple(nowMs, pose, tilt))
                    while (hist.size > 2 && nowMs - hist.first().first > 1000) hist.removeFirst()
                }
                GrabMode.RESIZE -> {
                    // From the head, like the hover and touch rays: with position tracking the head is not at the origin.
                    val ray = Ray(inp.origin, m.lastHandDir)
                    val anchor = resizeAnchors[h] ?: ScreenManipulator.resizeAnchor(s, ray)?.also { resizeAnchors[h] = it }
                    if (anchor != null) ScreenManipulator.resizeRelative(s, ray, lockAspect = s.aspectLocked, anchor)?.let { windows.setSize(id, it) }
                }
                GrabMode.SCALE -> Unit // both hands together, below
            }
        }
        // Two-hand resize. Runs while BOTH hands hold the window, even if one is briefly out of tracking (its
        // last direction is used): before, it only ran on frames where the left hand was tracked as a fist,
        // so it stalled or jumped whenever that hand flickered (Dylan, 11 Dec: two-hand resize "does not work").
        val left = machine(Hand.LEFT); val right = machine(Hand.RIGHT)
        if (left.isHolding && right.isHolding && left.mode == GrabMode.SCALE && right.mode == GrabMode.SCALE &&
            left.target?.windowId == right.target?.windowId) {
            val id = left.target?.windowId
            val s = id?.let { windows.state(it) }
            val a0 = scaleStartA; val b0 = scaleStartB; val size0 = left.startSize
            if (id != null && s != null && a0 != null && b0 != null && size0 != null) {
                windows.setSize(id, GrabMotion.twoHandReshape(size0, a0, b0, left.lastHandDir, right.lastHandDir, s.aspectLocked))
            }
        }
    }

    /** Per hand: where a corner resize started (see [ScreenManipulator.ResizeAnchor]). */
    private val resizeAnchors = HashMap<Hand, ScreenManipulator.ResizeAnchor>()

    private fun anchor(h: Hand, inputs: Map<Hand, HandInput>, windows: WindowAccess) {
        val m = machine(h)
        val id = m.target?.windowId ?: return
        val s = windows.state(id) ?: return
        val inp = inputs[h] ?: return
        val dir = inp.handDir ?: m.lastHandDir
        m.anchor(s.pose, s.size, dir, inp.reach)
        tiltStart[h] = s.tilt + s.pose.pitch // your own lean on top of facing you
        if (inp.roll != null) rollStart[h] = inp.roll else rollStart.remove(h)
        twistSmooth.remove(h); twistStep.remove(h); poseHistory.getValue(h).clear()
        filters.getValue(h).reset(s.pose)
        resizeAnchors.remove(h)
        if (m.mode == GrabMode.RESIZE) ScreenManipulator.resizeAnchor(s, Ray(inp.origin, dir))?.let { resizeAnchors[h] = it }
        if (m.mode == GrabMode.SCALE) {
            // A hand came back from a tracking gap mid two-hand resize: restart the stretch from where both
            // hands and the window are now, so the size never jumps.
            val left = machine(Hand.LEFT); val right = machine(Hand.RIGHT)
            scaleStartA = left.lastHandDir; scaleStartB = right.lastHandDir
            left.startSize = s.size; right.startSize = s.size
        }
    }

    private fun onEvent(h: Hand, ev: GrabEvent, inputs: Map<Hand, HandInput>, windows: WindowAccess, nowMs: Long) {
        when (ev) {
            is GrabEvent.Started -> {
                anchor(h, inputs, windows)
                val other = machine(h.other())
                if (other.isHolding && other.target?.windowId == ev.target.windowId) {
                    // Second fist on the same window: both hands scale it together.
                    val me = machine(h)
                    me.mode = GrabMode.SCALE; other.mode = GrabMode.SCALE
                    val s = windows.state(ev.target.windowId)
                    val left = machine(Hand.LEFT); val right = machine(Hand.RIGHT)
                    scaleStartA = left.lastHandDir; scaleStartB = right.lastHandDir
                    if (s != null) { left.startSize = s.size; right.startSize = s.size }
                }
            }
            is GrabEvent.Ended -> {
                // Opening the hand moves it (fingers spread, palm centre shifts) for the few frames it takes
                // to be recognised, and a relaxed hand drifts for up to half a second: the window followed and
                // then sat somewhere else than where it was dropped (Dylan, 11 Dec: "monitors move once I've
                // already dropped them"). Like a headset, it stays where it was when you let go: put it back
                // where it was just before the hand began to open.
                if (ev.reason == GrabEvent.EndReason.OPENED) {
                    val firm = lastFirmMs[h] ?: nowMs
                    val at = minOf(nowMs - RELEASE_REWIND_MS, firm)
                    val back = poseHistory.getValue(h).lastOrNull { it.first <= at }
                    if (back != null && windows.state(ev.windowId) != null) {
                        windows.setPose(ev.windowId, back.second)
                        windows.setTilt(ev.windowId, back.third)
                    }
                }
                poseHistory.getValue(h).clear(); twistSmooth.remove(h); twistStep.remove(h); lastFirmMs.remove(h)
                resizeAnchors.remove(h); rollStart.remove(h); tiltStart.remove(h)
                val other = machine(h.other())
                if (other.isHolding && other.mode == GrabMode.SCALE) {
                    // Back to a one-hand move with the remaining hand, re-anchored where it is.
                    other.mode = GrabMode.MOVE
                    anchor(h.other(), inputs, windows)
                }
                scaleStartA = null; scaleStartB = null
            }
        }
    }

    fun cancelAll() {
        for (h in Hand.entries) machine(h).cancel()?.let { events += h to it }
    }

    private fun wrap(a: Float): Float {
        var x = a
        val pi = Math.PI.toFloat()
        while (x > pi) x -= 2f * pi
        while (x < -pi) x += 2f * pi
        return x
    }

    companion object {
        /** Twist (degrees) ignored before a held window starts to tilt. */
        const val TILT_DEAD_ZONE_DEG = 8f
        /** Window tilt per radian of twist past the dead zone. */
        const val TILT_GAIN = 1.0f
        /** The tilt moves in steps of this many degrees (easy to set, no jitter). */
        const val TILT_STEP_DEG = 15f
        /** Extra fraction of a step needed to change step. */
        const val TILT_HYSTERESIS = 0.15f
        /** Smoothing of the twist (seconds). */
        const val TILT_SMOOTH_S = 0.08f
        /** On release the window goes back to where it was this long before the hand was seen open. */
        const val RELEASE_REWIND_MS = 150L
        /** Up to flat (90 degrees) either way. */
        const val MAX_TILT = (Math.PI / 2).toFloat()
    }
}
