package com.deskvr.core.screens

import com.deskvr.core.math.Vec3
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin

/**
 * Cinema mode (Dylan, 17 Dec): one screen sweeps up into a single huge, gently curved screen in front of you,
 * the other screens fade away and the room or place around you darkens. Pinching again sweeps it back and
 * every screen is exactly where it was.
 *
 * It is a VIEW of the layout, not a change to it: no [ScreenState] is edited while it runs, so leaving it
 * needs nothing to be undone. [snapshot] is still kept, so anything that did move a screen meanwhile (a
 * recenter, a layout button) is put back on the way out.
 *
 * Geometry, Quest-style "theatre" viewing: [DISTANCE_M] away, [WIDTH_M] wide for a 16:9 picture (about 66
 * degrees across, the middle of the comfortable range for films), slightly above eye level and curved
 * around you. Taller pictures get the same height cap so a 4:3 or portrait picture never towers over you.
 */
class CinemaMode {
    /** The screen shown big, or null when cinema mode is off (also during the sweep back). */
    var screenId: Int? = null
        private set
    /** Screen being swept back after leaving (drawn in its in-between place until [progress] reaches 0). */
    var leavingId: Int? = null
        private set
    /** 0 = normal layout, 1 = fully in the cinema. Eased by [eased]. */
    var progress = 0f
        private set
    /** Where you were looking and standing when it started: the big screen stays put there. */
    var yaw = 0f
        private set
    var origin = Vec3.ZERO
        private set
    /** Every screen as it was when cinema mode started. */
    var snapshot: Map<Int, ScreenState> = emptyMap()
        private set

    val active: Boolean get() = screenId != null
    /** Something is on screen that isn't the normal layout (active, or still sweeping back). */
    val visible: Boolean get() = active || progress > 0f

    /** The screen drawn big (or sweeping back), if any. */
    val shownId: Int? get() = screenId ?: leavingId?.takeIf { progress > 0f }

    fun enter(id: Int, states: List<ScreenState>, headYaw: Float, headPos: Vec3) {
        screenId = id; leavingId = null
        yaw = headYaw; origin = Vec3(headPos.x, headPos.y, headPos.z)
        snapshot = states.associateBy { it.id }
    }

    /** Recenter while in the cinema: the big screen moves to where you look now (the layout stays as saved). */
    fun recenter(headYaw: Float, headPos: Vec3) {
        if (!active) return
        yaw = headYaw; origin = Vec3(headPos.x, headPos.y, headPos.z)
    }

    /** Leaves cinema mode. Returns the states to put back (only those that changed meanwhile). */
    fun exit(current: List<ScreenState>): List<ScreenState> {
        val id = screenId ?: return emptyList()
        leavingId = id; screenId = null
        val back = current.mapNotNull { now ->
            val was = snapshot[now.id] ?: return@mapNotNull null
            val restored = now.copy(pose = was.pose, size = was.size, curved = was.curved, minimized = was.minimized)
            if (restored != now) restored else null
        }
        snapshot = emptyMap()
        return back
    }

    /** Forget everything at once (the screen was closed). */
    fun reset() { screenId = null; leavingId = null; progress = 0f; snapshot = emptyMap() }

    fun step(dtMs: Float, reduceMotion: Boolean) {
        val target = if (active) 1f else 0f
        if (reduceMotion) { progress = target } else {
            val d = dtMs / SWEEP_MS
            progress = if (progress < target) (progress + d).coerceAtMost(target) else (progress - d).coerceAtLeast(target)
        }
        if (!active && progress <= 0f) leavingId = null
    }

    /** Smooth start and stop (ease in-out). */
    val eased: Float get() { val t = progress.coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

    /** How visible screen [id] is: the big one stays, the others fade out. */
    fun alphaOf(id: Int): Float = if (id == shownId) 1f else 1f - eased

    /** How much the surroundings are darkened, 0..[DIM_MAX]. */
    val dim: Float get() = DIM_MAX * eased

    /** The big screen's rectangle for a picture of [aspect] (width / height). */
    fun cinemaRect(aspect: Float): WorldRect {
        val a = if (aspect.isFinite() && aspect > 0.1f) aspect else 16f / 9f
        var w = WIDTH_M
        var h = w / a
        if (h > MAX_HEIGHT_M) { h = MAX_HEIGHT_M; w = h * a }
        val pitch = PITCH_RAD
        val dir = Vec3(-sin(yaw) * cos(pitch), sin(pitch), -cos(yaw) * cos(pitch))
        val right = Vec3(cos(yaw), 0f, -sin(yaw))
        return WorldRect(origin + dir * DISTANCE_M, right, Vec3.UP, w / 2f, h / 2f, curveRadius = DISTANCE_M)
    }

    /**
     * Where screen [id] is drawn this frame: between its own [normal] place and the cinema screen while
     * sweeping, the cinema screen once there. Null = draw it normally.
     */
    fun rectFor(id: Int, normal: WorldRect, aspect: Float): WorldRect? {
        if (id != shownId) return null
        val t = eased
        if (t <= 0f) return null
        val c = cinemaRect(aspect)
        if (t >= 1f) return c
        // Sweep: the centre travels on a gentle arc up and out; size and curve follow. The facing
        // direction turns smoothly from the screen's own to the cinema's.
        val lift = Vec3.UP * (sin(t * Math.PI.toFloat()) * 0.25f)
        val right = normal.right.lerp(c.right, t).normalized()
        val curve = when {
            normal.curveRadius > 0f -> normal.curveRadius + (c.curveRadius - normal.curveRadius) * t
            t > 0.5f -> c.curveRadius
            else -> 0f
        }
        return WorldRect(
            normal.center.lerp(c.center, t) + lift, right, Vec3.UP,
            normal.halfWidth + (c.halfWidth - normal.halfWidth) * t,
            normal.halfHeight + (c.halfHeight - normal.halfHeight) * t,
            curveRadius = curve,
        )
    }

    /** Distance used to size the big screen's buttons (same apparent size as on a normal screen). */
    fun chromeDistance(id: Int, normalDistance: Float): Float =
        if (id == shownId) normalDistance + (DISTANCE_M - normalDistance) * eased else normalDistance

    companion object {
        const val DISTANCE_M = 6.0f
        /** 7.8 m wide at 6 m: ~66 degrees across. */
        const val WIDTH_M = 7.8f
        const val MAX_HEIGHT_M = 4.4f
        /** A touch above eye level, as in a cinema's good seats. */
        const val PITCH_RAD = 0.06f
        const val SWEEP_MS = 650f
        const val DIM_MAX = 0.82f

        /** Horizontal field of view the big screen fills (degrees). */
        fun widthDeg(): Float = Math.toDegrees(2.0 * atan(WIDTH_M / 2.0 / DISTANCE_M)).toFloat()
    }
}
