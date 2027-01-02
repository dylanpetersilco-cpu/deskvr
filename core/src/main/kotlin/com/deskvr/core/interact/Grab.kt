package com.deskvr.core.interact

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.hand.HandGesture
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.LayoutEngine
import com.deskvr.core.screens.ScreenManipulator
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.exp
import kotlin.math.ln

/** Which part of a window a hand is over. Grab works anywhere; a corner starts a resize. */
sealed class WindowPart {
    object Body : WindowPart() { override fun toString() = "Body" }
    data class Corner(val index: Int) : WindowPart()
}

/** A grabbable window under a hand. */
data class GrabTarget(val windowId: Int, val part: WindowPart)

enum class GrabPhase {
    /** Nothing under the hand (or not reaching). */
    IDLE,
    /** Open hand over a window: soft glow + lift, no cursor. */
    HOVER,
    /** Fist closed on a window: it follows the hand. */
    GRABBING,
    /** Hand vanished mid-grab: the window waits still, then lets go gently. */
    LOST_HOLD,
}

enum class GrabMode { MOVE, RESIZE, SCALE }

sealed class GrabEvent {
    data class Started(val target: GrabTarget, val mode: GrabMode) : GrabEvent()
    data class Ended(val windowId: Int, val reason: EndReason) : GrabEvent()
    enum class EndReason { OPENED, LOST, CANCELLED }
}

/**
 * Pure maths for a held window. Direction changes of the hand move the window around you (keeping its
 * offset from the hand); reaching further out pushes it away, pulling in brings it closer. A full arm
 * sweep (reach 0 -> 1) covers [GestureConfig.windowNearM]..[GestureConfig.windowFarM] multiplicatively,
 * so near windows move in small steps and far ones in big steps.
 */
object GrabMotion {
    fun yaw(dir: Vec3) = ScreenManipulator.rayYaw(dir)
    fun pitch(dir: Vec3) = ScreenManipulator.rayPitch(dir)

    fun targetPose(start: ScreenPose, startHandDir: Vec3, handDir: Vec3, startReach: Float, reach: Float, cfg: GestureConfig): ScreenPose {
        val dYaw = LayoutEngine.wrapAngle(yaw(handDir) - yaw(startHandDir))
        val dPitch = pitch(handDir) - pitch(startHandDir)
        val ratio = (cfg.windowFarM / cfg.windowNearM).coerceAtLeast(1.01f)
        val dist = start.distance * exp(ln(ratio) * (reach - startReach))
        return ScreenPose(start.yaw + dYaw, (start.pitch + dPitch).coerceIn(-ScreenPose.MAX_PITCH, ScreenPose.MAX_PITCH), dist.coerceIn(cfg.windowNearM, cfg.windowFarM))
    }

    /** Two-fist scale: ratio of the angle between the hands now vs. at grab start. */
    fun twoHandScale(startSize: ScreenSize, startA: Vec3, startB: Vec3, a: Vec3, b: Vec3): ScreenSize {
        val s0 = angleBetween(startA, startB)
        if (s0 < 0.01f) return startSize
        val k = (angleBetween(a, b) / s0).coerceIn(0.2f, 5f)
        return ScreenSize.clamp(ScreenSize(startSize.widthIn * k, startSize.heightIn * k), lockAspect = true)
    }

    /**
     * Two-hand resize (Dylan's way: one hand on each side or corner, pull apart or together). Width
     * follows the sideways gap between the hands and height the up-down gap, so pulling apart
     * sideways makes the screen wider, and vertically makes it taller. With the shape lock on (or when
     * the hands started almost level/aligned on one axis, so that axis can't be measured), both sides
     * scale together by the overall gap.
     */
    fun twoHandReshape(startSize: ScreenSize, startA: Vec3, startB: Vec3, a: Vec3, b: Vec3, lockAspect: Boolean): ScreenSize {
        val uniform = twoHandScale(startSize, startA, startB, a, b)
        if (lockAspect) return uniform
        val minGap = MIN_AXIS_GAP_RAD
        val dx0 = abs(LayoutEngine.wrapAngle(yaw(startA) - yaw(startB))); val dy0 = abs(pitch(startA) - pitch(startB))
        val dx = abs(LayoutEngine.wrapAngle(yaw(a) - yaw(b))); val dy = abs(pitch(a) - pitch(b))
        val k = uniform.widthIn / startSize.widthIn
        val kw = if (dx0 >= minGap) (dx / dx0).coerceIn(0.2f, 5f) else if (dy0 >= minGap) 1f else k
        val kh = if (dy0 >= minGap) (dy / dy0).coerceIn(0.2f, 5f) else if (dx0 >= minGap) 1f else k
        return ScreenSize.clamp(ScreenSize(startSize.widthIn * kw, startSize.heightIn * kh), lockAspect = false)
    }

    /** Below this gap (about 6 degrees) on an axis, the hands' spread on it is too small to measure. */
    const val MIN_AXIS_GAP_RAD = 0.10f

    fun angleBetween(a: Vec3, b: Vec3): Float = acos(a.normalized().dot(b.normalized()).coerceIn(-1f, 1f))
}

/**
 * Smooths a held window's pose so tracking noise never makes it jitter: a dead zone (small hand
 * tremor is ignored), then an exponential low-pass whose strength comes from
 * [GestureConfig.grabSmoothing]; distance is smoothed twice as hard because depth is the noisiest.
 */
class GrabFilter(var config: GestureConfig = GestureConfig()) {
    private var out: ScreenPose? = null

    fun reset(start: ScreenPose) { out = start }

    fun filter(target: ScreenPose, dtSec: Float): ScreenPose {
        val o = out ?: return target.also { out = it }
        val dz = Math.toRadians(config.grabDeadZoneDeg.toDouble()).toFloat()
        val dYaw = LayoutEngine.wrapAngle(target.yaw - o.yaw)
        val dPitch = target.pitch - o.pitch
        // Time constant: 0 smoothing -> instant, 1 -> ~200 ms.
        val tau = 0.2f * config.grabSmoothing.coerceIn(0f, 1f)
        val a = if (tau <= 1e-4f) 1f else (1f - exp(-dtSec / tau))
        val aDist = if (tau <= 1e-4f) 1f else (1f - exp(-dtSec / (tau * 2f)))
        val yaw = if (abs(dYaw) < dz) o.yaw else o.yaw + dYaw * a
        val pitch = if (abs(dPitch) < dz) o.pitch else o.pitch + dPitch * a
        val dDist = target.distance - o.distance
        val dist = if (abs(dDist) < 0.01f * o.distance) o.distance else o.distance + dDist * aDist
        return ScreenPose(yaw, pitch, dist).also { out = it }
    }
}

/**
 * One hand's hover/grab state machine. Feed it every frame with the hand's gesture, what it is over
 * and where it points; it emits [GrabEvent]s and keeps [phase]/[target].
 *
 *  IDLE --(open hand reaching over a window)--> HOVER --(fist)--> GRABBING --(open hand)--> IDLE
 *  GRABBING --(hand lost)--> LOST_HOLD --(back as fist within grabLossHoldMs)--> GRABBING
 *                                      --(timeout)--> IDLE (window stays where it is)
 *
 * The window to grab is the one hovered just before the fist closed (fingers curling move the
 * fingertip, so the live hover at the moment of the fist is not trusted).
 */
class GrabMachine(var config: GestureConfig = GestureConfig()) {
    var phase = GrabPhase.IDLE
        private set
    var target: GrabTarget? = null
        private set
    var mode = GrabMode.MOVE
        internal set

    private var lastHover: GrabTarget? = null
    private var lastHoverMs = -1L
    private var lostSinceMs = -1L
    private var otherSinceMs = -1L
    private var relaxedSinceMs = -1L

    // Grab anchors (set by the coordinator through [anchor]).
    var startPose: ScreenPose? = null
    var startSize: ScreenSize? = null
    var startHandDir: Vec3 = Vec3.FORWARD
    var startReach = 0f
    var lastHandDir: Vec3 = Vec3.FORWARD
        private set

    fun anchor(pose: ScreenPose, size: ScreenSize, handDir: Vec3, reach: Float) {
        startPose = pose; startSize = size; startHandDir = handDir; startReach = reach; lastHandDir = handDir
    }

    /**
     * @param present hand tracked this frame
     * @param gesture debounced gesture
     * @param over what the open hand is over (null if nothing, or not reaching)
     * @param handDir unit world direction of the hand (touch ray through the palm)
     */
    fun update(present: Boolean, gesture: HandGesture, over: GrabTarget?, handDir: Vec3?, nowMs: Long): GrabEvent? {
        when (phase) {
            GrabPhase.IDLE, GrabPhase.HOVER -> {
                // A hand that blurs out for a moment while closing into a fist keeps its hover memory
                // (HOVER_MEMORY_MS still expires it), so the fist that follows still grabs.
                if (!present) { phase = GrabPhase.IDLE; target = null; otherSinceMs = -1L; return null }
                if (gesture == HandGesture.OPEN || gesture == HandGesture.NONE) {
                    otherSinceMs = -1L
                    // A relaxed hand (NONE: fingers neither stretched nor curled) hovers too. On Dylan's
                    // S23 most "open" hands read as relaxed, so hover, and so the fist grab, rarely started.
                    if (over != null) { lastHover = over; lastHoverMs = nowMs }
                    phase = if (over != null) GrabPhase.HOVER else GrabPhase.IDLE
                    target = if (phase == GrabPhase.HOVER) over else null
                    return null
                }
                if (gesture == HandGesture.FIST) {
                    val t = lastHover?.takeIf { nowMs - lastHoverMs <= HOVER_MEMORY_MS }
                    lastHover = null
                    otherSinceMs = -1L // a stale start from an earlier pinch must not cut short the next grace
                    if (t != null && handDir != null) {
                        phase = GrabPhase.GRABBING; target = t; lastHandDir = handDir; relaxedSinceMs = -1L
                        mode = if (t.part is WindowPart.Corner) GrabMode.RESIZE else GrabMode.MOVE
                        return GrabEvent.Started(t, mode)
                    }
                    phase = GrabPhase.IDLE; target = null
                    return null
                }
                // Pinch, web pose, palm: no hover glow, and held for a moment, no grab. A closing hand can pass
                // through a pinch-like frame on its way to a fist, so a brief one keeps the hover memory.
                if (otherSinceMs < 0) otherSinceMs = nowMs
                if (nowMs - otherSinceMs >= OTHER_POSE_FORGET_MS) lastHover = null
                phase = GrabPhase.IDLE; target = null
                return null
            }
            GrabPhase.GRABBING -> {
                if (!present) { phase = GrabPhase.LOST_HOLD; lostSinceMs = nowMs; return null }
                // Like a headset: a grab lasts until you open your hand. On Dylan's phone (10 Dec, 29 grabs) 23
                // grabs ended because a moving fist read as "relaxed" or "pinch" for a moment, which froze and
                // then dropped the window. Now only a clearly open hand lets go at once; a relaxed hand keeps
                // moving the window and lets go only if it stays relaxed for RELAX_RELEASE_MS.
                if (gesture in OPENED) return end(GrabEvent.EndReason.OPENED)
                if (gesture == HandGesture.NONE) {
                    if (relaxedSinceMs < 0) relaxedSinceMs = nowMs
                    if (nowMs - relaxedSinceMs >= RELAX_RELEASE_MS) return end(GrabEvent.EndReason.OPENED)
                } else relaxedSinceMs = -1L
                if (handDir != null) {
                    // A sudden huge jump is a tracking glitch or identity swap: ignore that frame.
                    if (GrabMotion.angleBetween(handDir, lastHandDir) < MAX_JUMP_RAD) lastHandDir = handDir
                }
                return null
            }
            GrabPhase.LOST_HOLD -> {
                // The hand left tracking (fast move, out of the camera): the window waits where it is.
                if (present && gesture in OPENED) return end(GrabEvent.EndReason.OPENED)
                if (present) {
                    phase = GrabPhase.GRABBING; relaxedSinceMs = -1L
                    // Re-anchor at the current hand direction so the window doesn't jump.
                    if (handDir != null) { reanchorPending = true; lastHandDir = handDir }
                    return null
                }
                if (nowMs - lostSinceMs >= config.grabLossHoldMs) return end(GrabEvent.EndReason.LOST)
                return null
            }
        }
    }

    /** True once after tracking came back mid-grab: the owner should re-anchor at the current pose. */
    var reanchorPending = false

    fun cancel(): GrabEvent? = if (phase == GrabPhase.GRABBING || phase == GrabPhase.LOST_HOLD) end(GrabEvent.EndReason.CANCELLED) else {
        phase = GrabPhase.IDLE; target = null; null
    }

    private fun end(reason: GrabEvent.EndReason): GrabEvent {
        val id = target?.windowId ?: -1
        phase = GrabPhase.IDLE; target = null; lastHover = null; reanchorPending = false
        return GrabEvent.Ended(id, reason)
    }

    val isHolding: Boolean get() = phase == GrabPhase.GRABBING || phase == GrabPhase.LOST_HOLD

    companion object {
        /** How long a hover is remembered while the hand closes into a fist. */
        const val HOVER_MEMORY_MS = 600L
        /** A held window lets go when the hand stays relaxed (neither fist nor open) this long. */
        const val RELAX_RELEASE_MS = 500L
        /** A pinch / web pose / palm held this long forgets the hovered window (it was not a grab). */
        const val OTHER_POSE_FORGET_MS = 200L
        private val MAX_JUMP_RAD = Math.toRadians(25.0).toFloat()
        /** Poses that end a grab at once: the hand is clearly open. */
        private val OPENED = setOf(HandGesture.OPEN, HandGesture.PALM, HandGesture.WEB)
    }
}
