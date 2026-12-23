package com.deskvr.core.screens

import com.deskvr.core.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min

/**
 * Step-through screens (Dylan, 21 Dec): push your open hand into a screen and it opens into a doorway in front of
 * you; lean through and the screen's picture is the whole sky around you; lean back out and the doorway shrinks
 * back into the window it came from.
 *
 * - Push: [PushDetector] (back of the open hand toward the screen, a quick reach out, held at full stretch).
 * - The doorway comes to you: [DOOR_DISTANCE_M] in front of where you are, so a lean of ~30 cm takes you through
 *   it from a chair. It faces you, stands upright and is flat (Dylan: screens never bend, DECISIONS 140).
 * - Through it (and all around you once inside) the picture is painted on the inside of a sphere centred on
 *   your eyes, so straight lines never warp as you move: the sky moves with your head's position and only your
 *   turning looks around it. A 2:1 picture (a raw 360 video) wraps the whole sphere ([SkyMode.FULL_360]);
 *   anything else becomes a huge sky in front of you, [CURVED_SKY_HEIGHT_DEG] tall ([SkyMode.FRONT]).
 * - Inside, the doorway stays where it was and shows your room (or place) through it, so you can see the way out.
 *
 * A VIEW, like cinema mode: the screen's saved place and size never change.
 */
class StepThrough {
    enum class State { CLOSED, OPENING, OPEN, INSIDE, CLOSING }
    enum class SkyMode { FRONT, FULL_360 }

    var state = State.CLOSED
        private set
    /** The screen that opened, or null. */
    var screenId: Int? = null
        private set
    /** 0 = still the window, 1 = the full doorway (eased by [eased]). */
    var progress = 0f
        private set
    /** The doorway once fully open (fixed in the world while open). */
    var door: WorldRect? = null
        private set
    /** True once you have been through: leaning back out then shrinks it. */
    var wasInside = false
        private set
    var skyMode = SkyMode.FRONT
        private set
    /** True when the 360/front choice was made by hand (the auto guess from the picture's shape stops). */
    private var modeForced = false

    val active: Boolean get() = state != State.CLOSED
    val inside: Boolean get() = state == State.INSIDE

    /** Opens screen [id], whose rectangle is [from], toward a doorway in front of [head] (world). */
    fun open(id: Int, from: WorldRect, head: Vec3, pictureAspect: Float) {
        screenId = id
        state = State.OPENING
        progress = 0f
        wasInside = false
        modeForced = false
        skyMode = guessMode(pictureAspect)
        door = doorFor(from, head)
    }

    /** Shrinks back into the window. */
    fun close() {
        if (state == State.CLOSED || state == State.CLOSING) return
        state = State.CLOSING
    }

    /** Forget everything at once (the screen was closed, VR restarted). */
    fun reset() { state = State.CLOSED; screenId = null; progress = 0f; door = null; wasInside = false }

    /** The picture's shape changed (or a new frame arrived): keep the automatic 360 guess up to date. */
    fun pictureAspect(aspect: Float) { if (!modeForced) skyMode = guessMode(aspect) }

    /** Switch between a full 360 sphere and a big front sky by hand. */
    fun toggleMode() { modeForced = true; skyMode = if (skyMode == SkyMode.FULL_360) SkyMode.FRONT else SkyMode.FULL_360 }

    /** Without position tracking there is no lean: a button steps you in and out instead. */
    fun stepIn() { if (state == State.OPEN || state == State.OPENING) { progress = 1f; state = State.INSIDE; wasInside = true } }
    fun stepOut() { if (state == State.INSIDE) { state = State.CLOSING } }

    /**
     * Per frame. [head] is where your eyes are (world); [positionTracked] false = rotation only (no leaning).
     * Returns what happened this frame, for sounds and messages.
     */
    fun step(dtMs: Float, head: Vec3, positionTracked: Boolean, reduceMotion: Boolean): Event {
        when (state) {
            State.CLOSED -> return Event.NONE
            State.OPENING -> {
                progress = if (reduceMotion) 1f else min(1f, progress + dtMs / OPEN_MS)
                if (progress >= 1f) { state = State.OPEN; return Event.OPENED }
            }
            State.OPEN -> if (positionTracked && throughDoor(head, inside = false)) {
                state = State.INSIDE; wasInside = true; return Event.STEPPED_IN
            }
            State.INSIDE -> if (positionTracked && !throughDoor(head, inside = true)) {
                // Leaning back out of a screen you were inside shrinks it back to a window (Dylan's pitch).
                state = State.CLOSING; return Event.STEPPED_OUT
            }
            State.CLOSING -> {
                progress = if (reduceMotion) 0f else max(0f, progress - dtMs / CLOSE_MS)
                if (progress <= 0f) { reset(); return Event.CLOSED }
            }
        }
        return Event.NONE
    }

    enum class Event { NONE, OPENED, STEPPED_IN, STEPPED_OUT, CLOSED }

    /** Smooth start and stop (ease in-out). */
    val eased: Float get() { val t = progress.coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

    /** Where the opening screen is drawn this frame: between its window [normal] and the doorway. */
    fun rectFor(id: Int, normal: WorldRect): WorldRect? {
        if (id != screenId) return null
        val d = door ?: return null
        val t = eased
        val right = normal.right.lerp(d.right, t).normalized()
        return WorldRect(
            normal.center.lerp(d.center, t), right, Vec3.UP,
            normal.halfWidth + (d.halfWidth - normal.halfWidth) * t,
            normal.halfHeight + (d.halfHeight - normal.halfHeight) * t,
        )
    }

    /** How much the other screens fade while you are inside (they would float in the sky otherwise). */
    fun othersAlpha(): Float = if (state == State.INSIDE) 0f else if (state == State.CLOSING && wasInside) 1f - eased else 1f

    /**
     * True while [head] is on the far side of the doorway. [inside] adds hysteresis: you have to come back
     * [EXIT_M] out to count as out again, so a wobble at the doorway never flips you in and out.
     */
    fun throughDoor(head: Vec3, inside: Boolean): Boolean {
        val d = door ?: return false
        val rel = head - d.center
        val front = rel.dot(d.normal)          // + = your side (the doorway faces you)
        val x = abs(rel.dot(d.right)); val y = abs(rel.dot(d.up))
        val withinFrame = x < d.halfWidth + FRAME_SLACK_M && y < d.halfHeight + FRAME_SLACK_M
        return if (inside) front < EXIT_M else front < -ENTER_M && withinFrame
    }

    companion object {
        /** The doorway stands this far in front of you: one lean from a chair takes your head through it. */
        const val DOOR_DISTANCE_M = 0.32f
        const val DOOR_HALF_W = 0.42f
        const val DOOR_HALF_H = 0.95f
        /** The doorway's centre sits below your eyes: its top is just above your head, its bottom near the floor. */
        const val DOOR_DROP_M = 0.22f
        const val OPEN_MS = 650f
        const val CLOSE_MS = 550f
        const val ENTER_M = 0.03f
        const val EXIT_M = 0.08f
        const val FRAME_SLACK_M = 0.25f
        /** The front sky is this tall; its width follows the picture's shape, up to [CURVED_SKY_MAX_WIDTH_DEG]. */
        const val CURVED_SKY_HEIGHT_DEG = 100f
        const val CURVED_SKY_MAX_WIDTH_DEG = 200f

        /** A 2:1 picture is an equirectangular (raw 360) video; anything else is shown as a front sky. */
        fun guessMode(aspect: Float): SkyMode = if (aspect.isFinite() && abs(aspect - 2f) < 0.06f) SkyMode.FULL_360 else SkyMode.FRONT

        /** The doorway for a screen at [from], set up in front of [head], toward that screen, upright and facing you. */
        fun doorFor(from: WorldRect, head: Vec3): WorldRect {
            var toward = from.center - head
            toward = Vec3(toward.x, 0f, toward.z)
            if (toward.length() < 1e-3f) toward = Vec3(0f, 0f, -1f)
            val fwd = toward.normalized()
            val right = Vec3(-fwd.z, 0f, fwd.x)          // fwd x up: the screen's own right when it faces you
            val c = head + fwd * DOOR_DISTANCE_M - Vec3.UP * DOOR_DROP_M
            return WorldRect(c, right, Vec3.UP, DOOR_HALF_W, DOOR_HALF_H)
        }

        /** Sky size in radians (width, height) for a front sky showing a picture of [aspect]. */
        fun frontSkySize(aspect: Float): Pair<Float, Float> {
            val h = Math.toRadians(CURVED_SKY_HEIGHT_DEG.toDouble()).toFloat()
            val a = if (aspect.isFinite() && aspect > 0.1f) aspect else 16f / 9f
            val w = min(h * a, Math.toRadians(CURVED_SKY_MAX_WIDTH_DEG.toDouble()).toFloat())
            return w to min(h, w / a)
        }

        /**
         * Picture coordinates (u right, v down, 0..1) for a look direction [dir] given in the doorway's own frame
         * (x right, y up, -z through the doorway), or null where the front sky has no picture. The shader in the
         * app does the same sums (kept in step by StepThroughTest).
         */
        fun skyUv(dir: Vec3, mode: SkyMode, aspect: Float): Pair<Float, Float>? {
            val n = dir.normalized()
            val az = atan2(n.x, -n.z)
            val el = asin(n.y.coerceIn(-1f, 1f))
            return if (mode == SkyMode.FULL_360) {
                (0.5f + az / (2f * PI.toFloat())) to (0.5f - el / PI.toFloat())
            } else {
                val (w, h) = frontSkySize(aspect)
                val u = 0.5f + az / w; val v = 0.5f - el / h
                if (u < 0f || u > 1f || v < 0f || v > 1f) null else u to v
            }
        }
    }
}

/**
 * "Push your hand into the screen": the back of an open hand toward a screen (the OPEN pose), a quick reach
 * out ([MIN_RISE] of the arm's reach within [RISE_WINDOW_MS]), then held at full stretch for [HOLD_MS]. A reach
 * that closes into a fist (a grab) or a pinch (a click) during the hold never opens anything. When you walked
 * up to a screen and your palm is actually at or past its surface, being there for [HOLD_MS] is enough.
 */
class PushDetector {
    private val samples = ArrayDeque<Pair<Long, Float>>()
    private var armedAtMs = 0L
    private var armedId: Int? = null
    /** Hold progress 0..1 (for the ring on the screen). */
    var progress = 0f
        private set
    var targetId: Int? = null
        private set

    /**
     * [open]: the hand is in the OPEN pose. [screenId]: the screen the palm points at (its picture), or null.
     * [reach]: 0 (hand at the chest) .. 1 (arm stretched). [touchingSurface]: the palm is within a few cm of (or
     * through) that screen's surface. Returns the screen to open on the frame it fires, else null.
     */
    fun update(nowMs: Long, open: Boolean, screenId: Int?, reach: Float, touchingSurface: Boolean = false): Int? {
        samples.addLast(nowMs to reach)
        while (samples.isNotEmpty() && nowMs - samples.first().first > RISE_WINDOW_MS) samples.removeFirst()
        if (!open || screenId == null) { disarm(); return null }
        val lowest = samples.minOf { it.second }
        val pushed = reach >= FULL_REACH && reach - lowest >= MIN_RISE
        if (armedId != screenId) disarm()
        if (armedId == null) {
            if (pushed || touchingSurface) { armedId = screenId; armedAtMs = nowMs }
            else return null
        }
        // Pulled back off full stretch (and not actually at the surface): no push.
        if (reach < HOLD_REACH && !touchingSurface) { disarm(); return null }
        targetId = armedId
        progress = ((nowMs - armedAtMs) / HOLD_MS).coerceIn(0f, 1f)
        if (progress >= 1f) {
            val id = armedId
            disarm()
            samples.clear()
            return id
        }
        return null
    }

    fun reset() { samples.clear(); disarm() }

    private fun disarm() { armedId = null; progress = 0f; targetId = null }

    companion object {
        const val FULL_REACH = 0.86f
        const val HOLD_REACH = 0.78f
        const val MIN_RISE = 0.32f
        const val RISE_WINDOW_MS = 650L
        const val HOLD_MS = 550f
    }
}

/** Palm [p] (world) is at, or up to [behindM] through, the surface of [r] and inside its outline. */
fun palmAtSurface(p: Vec3, r: WorldRect, frontM: Float = 0.05f, behindM: Float = 0.30f): Boolean {
    val rel = p - r.center
    val front = rel.dot(r.normal)
    return front < frontM && front > -behindM && abs(rel.dot(r.right)) < r.halfWidth && abs(rel.dot(r.up)) < r.halfHeight
}
