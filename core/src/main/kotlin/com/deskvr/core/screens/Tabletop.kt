package com.deskvr.core.screens

import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import kotlin.math.abs

/**
 * Tabletop world (Dylan, 17 Dec): a small floating model of your whole setup above your open palm. You are
 * the little head in the middle; every screen is a miniature panel where it really is around you, facing
 * you as the real one does. Drag a miniature with the other hand's pinch and the real full-size screen
 * moves with it; close the hand (or press Done) to keep the new layout. The saved workspaces sit under
 * the model, so this is also where whole layouts are saved and switched.
 *
 * The model is world-aligned like a map (its "forward" is your room's forward), so a miniature's place
 * reads at a glance. Pure maths: the scene owns the drawing and the hands.
 */
class Tabletop {
    /** Model centre in the world (where your head is in the model). */
    var center = Vec3.ZERO
        private set
    /** Your head position (world): what the model is built around. */
    var head = Vec3.ZERO
        private set
    /** Metres of model per metre of room. */
    var scale = DEFAULT_SCALE
        private set
    var open = false
        private set
    /** Summoned by a palm (follows that hand) or from the dock (floats where it opened). */
    var anchoredToHand = false
        private set
    /** Every screen as it was when the model opened: Cancel puts them back. */
    var before: List<ScreenState> = emptyList()
        private set

    private var drag: Drag? = null
    private class Drag(val id: Int, val grabDistance: Float, val offset: Vec3)

    val draggingId: Int? get() = drag?.id

    fun show(at: Vec3, head: Vec3, states: List<ScreenState>, fromHand: Boolean) {
        this.head = head
        open = true; anchoredToHand = fromHand
        before = states
        scale = scaleFor(states)
        center = at
        drag = null
    }

    /** The palm moved: the model follows it smoothly ([k] 0..1 per frame). Ignored while dragging. */
    fun follow(at: Vec3, k: Float) {
        if (!anchoredToHand || drag != null) return
        center = center.lerp(at, k.coerceIn(0f, 1f))
    }

    fun close() { open = false; drag = null; before = emptyList() }

    /** The summoning hand went away: the model stays floating where it is. */
    fun detach() { anchoredToHand = false }

    /** A whole layout was opened from the model: "Undo moves" now goes back to that layout, and it is rescaled. */
    fun rebase(states: List<ScreenState>) { before = states; scale = scaleFor(states); drag = null }

    /** World point -> model point. */
    fun toModel(p: Vec3): Vec3 = center + (p - head) * scale
    /** Model point -> world point. */
    fun toWorld(m: Vec3): Vec3 = head + (m - center) / scale

    /** The miniature of a screen (flat; curved screens are shown flat at this size). */
    fun miniature(s: ScreenState): WorldRect {
        val r = s.rect
        val c = toModel(r.center)
        val hw = (r.halfWidth * scale).coerceAtLeast(MIN_HALF_M)
        val hh = (r.halfHeight * scale).coerceAtLeast(MIN_HALF_M * 0.6f)
        return WorldRect(c, r.right, r.up, hw, hh)
    }

    /** The nearest miniature [ray] hits, with its distance, among [states] (minimized ones are skipped). */
    fun hit(ray: Ray, states: List<ScreenState>): Pair<Int, Float>? {
        if (!open) return null
        var best: Pair<Int, Float>? = null
        for (s in states) {
            if (s.minimized) continue
            // A little margin: miniatures are small targets.
            val h = miniature(s).intersect(ray, margin = HIT_MARGIN_M) ?: continue
            if (best == null || h.t < best.second) best = s.id to h.t
        }
        return best
    }

    /** Starts dragging miniature [id] that [ray] hit at distance [t]. */
    fun beginDrag(id: Int, ray: Ray, t: Float, states: List<ScreenState>) {
        val s = states.firstOrNull { it.id == id } ?: return
        drag = Drag(id, t, miniature(s).center - ray.at(t))
    }

    /**
     * Moves the dragged miniature with [ray] (the grab point stays at the same distance along the ray, as
     * a headset's ray-drag does). Returns the real screen's new pose, or null if nothing is dragged.
     */
    fun dragTo(ray: Ray): Pair<Int, ScreenPose>? {
        val d = drag ?: return null
        val m = ray.at(d.grabDistance) + d.offset
        return d.id to poseForModelPoint(m)
    }

    fun endDrag(): Int? = drag?.id.also { drag = null }

    /** Real pose for a miniature centred at model point [m]: around your head, kept in the usual limits. */
    fun poseForModelPoint(m: Vec3): ScreenPose {
        val rel = toWorld(m) - head
        // Inside your own head in the model: push it out to the nearest allowed distance.
        val p = if (rel.length() < 1e-3f) Vec3(0f, 0f, -ScreenPose.MIN_DISTANCE) else rel
        return ScreenPose.fromPoint(p).clamped()
    }

    companion object {
        /** 1:16: a 2 m arc of screens becomes a 25 cm model, about a dinner plate over your hand. */
        const val DEFAULT_SCALE = 1f / 16f
        /** The model never grows past this radius (m) however far the screens are. */
        const val MAX_MODEL_RADIUS_M = 0.22f
        const val MIN_HALF_M = 0.012f
        const val HIT_MARGIN_M = 0.012f
        /** Model centre this far above the palm (m). */
        const val ABOVE_PALM_M = 0.16f

        /** Scale so the farthest screen edge fits in [MAX_MODEL_RADIUS_M]. */
        fun scaleFor(states: List<ScreenState>): Float {
            val far = states.filter { !it.minimized }.maxOfOrNull { it.pose.distance + it.size.widthM / 2f } ?: return DEFAULT_SCALE
            return minOf(DEFAULT_SCALE, MAX_MODEL_RADIUS_M / far.coerceAtLeast(0.1f))
        }
    }
}

/**
 * Open flat palm, facing up (the tabletop gesture). Told apart from the palm-toward-you recenter by the
 * hand's lean: a palm turned up toward the sky is seen from above, so the fingers point away from the
 * camera and the hand looks foreshortened; a palm held up to recenter stands upright, fingers up.
 *
 * Inputs are MediaPipe image landmarks' wrist -> middle knuckle vector: [dxPx], [dyPx] in pixels (y down),
 * [dzPx] relative depth in pixels (positive = farther from the camera).
 */
object PalmUp {
    /** Lean of the hand away from the camera, degrees, from vertical in the picture (0 = upright). */
    fun leanDeg(dxPx: Float, dyPx: Float, dzPx: Float): Float {
        val inPlane = kotlin.math.sqrt(dxPx * dxPx + dyPx * dyPx)
        return Math.toDegrees(kotlin.math.atan2(dzPx.toDouble(), inPlane.toDouble())).toFloat()
    }

    /**
     * True for a palm-up hand: fingers lean away from the camera by at least [minLeanDeg] and point up
     * the picture (the hand is in front of you, not hanging down), held low in the view ([wristY] 0..1 from
     * the top), where a hand naturally rests to hold something.
     */
    fun isPalmUp(dxPx: Float, dyPx: Float, dzPx: Float, wristY: Float, minLeanDeg: Float = MIN_LEAN_DEG): Boolean {
        if (dyPx > 0f && abs(dyPx) > abs(dxPx)) return false // fingers pointing down the picture
        return leanDeg(dxPx, dyPx, dzPx) >= minLeanDeg && wristY >= MIN_WRIST_Y
    }

    const val MIN_LEAN_DEG = 40f
    const val MIN_WRIST_Y = 0.45f
    /** Hold time before the model appears (a passing hand must not summon it). */
    const val HOLD_MS = 500L
}
