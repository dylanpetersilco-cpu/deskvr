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
<<<<<<< HEAD
    /** Where the hand ray starts: the head position (zero unless position tracking is on). */
    val origin: Vec3 = Vec3.ZERO,
=======
    /**
     * Twist of the hand in the camera picture (radians, the knuckle line's angle; grows when the hand turns
     * clockwise as you see it), or null. Twisting a fist while holding a window tilts it.
     */
    val roll: Float? = null,
>>>>>>> ff1c79297fa47b990f5bb24d0ca8823fc6505b37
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
            if (ev != null) { events += h to ev; onEvent(h, ev, inputs, windows) }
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
                    windows.setPose(id, filters.getValue(h).filter(t, dtSec))
                    // Twist the fist like a knob to tilt the window: clockwise leans its top away from you,
                    // anticlockwise toward you (flat overhead for a ceiling screen). A small dead zone keeps
                    // ordinary moves from tilting anything.
                    val roll = inp.roll
                    val r0 = rollStart[h]
                    if (roll != null && r0 == null) { rollStart[h] = roll; tiltStart[h] = s.tilt }
                    else if (roll != null && r0 != null) {
                        val d = wrap(roll - r0)
                        val dz = Math.toRadians(TILT_DEAD_ZONE_DEG.toDouble()).toFloat()
                        val eff = if (kotlin.math.abs(d) <= dz) 0f else (d - kotlin.math.sign(d) * dz) * TILT_GAIN
                        val tilt = ((tiltStart[h] ?: 0f) + eff).coerceIn(-MAX_TILT, MAX_TILT)
                        if (eff != 0f && kotlin.math.abs(tilt - s.tilt) > 1e-3f) windows.setTilt(id, tilt)
                    }
                }
                GrabMode.RESIZE -> {
                    // From the head, like the hover and touch rays: with position tracking the head is not at the origin.
                    val ray = Ray(inp.origin, m.lastHandDir)
                    val anchor = resizeAnchors[h] ?: ScreenManipulator.resizeAnchor(s, ray)?.also { resizeAnchors[h] = it }
                    if (anchor != null) ScreenManipulator.resizeRelative(s, ray, lockAspect = s.aspectLocked, anchor)?.let { windows.setSize(id, it) }
                }
                GrabMode.SCALE -> if (h == Hand.LEFT) {
                    val other = machine(Hand.RIGHT)
                    val a0 = scaleStartA; val b0 = scaleStartB; val size0 = m.startSize
                    if (a0 != null && b0 != null && size0 != null && other.phase == GrabPhase.GRABBING) {
                        windows.setSize(id, GrabMotion.twoHandReshape(size0, a0, b0, m.lastHandDir, other.lastHandDir, s.aspectLocked))
                    }
                }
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
        if (inp.roll != null) { rollStart[h] = inp.roll; tiltStart[h] = s.tilt } else { rollStart.remove(h); tiltStart.remove(h) }
        filters.getValue(h).reset(s.pose)
        resizeAnchors.remove(h)
        if (m.mode == GrabMode.RESIZE) ScreenManipulator.resizeAnchor(s, Ray(inp.origin, dir))?.let { resizeAnchors[h] = it }
    }

    private fun onEvent(h: Hand, ev: GrabEvent, inputs: Map<Hand, HandInput>, windows: WindowAccess) {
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
        const val TILT_DEAD_ZONE_DEG = 12f
        /** Window tilt per radian of twist past the dead zone. */
        const val TILT_GAIN = 1.3f
        /** Up to flat (90 degrees) either way. */
        const val MAX_TILT = (Math.PI / 2).toFloat()
    }
}
