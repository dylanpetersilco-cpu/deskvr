package com.deskvr.core.head

import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import kotlin.math.PI
import kotlin.math.min

/**
 * Position tracking (6DoF) for the optional ARCore mode.
 *
 * Head ROTATION keeps coming from the phone's rotation sensor (fast, ~400 Hz, predicted a frame ahead).
 * ARCore adds only the head POSITION. Both worlds are gravity-aligned (+Y up), but their headings differ
 * by an unknown, slowly drifting angle, so ARCore's movement is turned by the measured heading
 * difference before it is used. The result is in DeskVR's world: (0, 0, 0) is where the head was at the
 * last recenter, and screens stay where they are while you lean or shift in your seat.
 *
 * Kept honest: when ARCore loses tracking the position is held (it never slides), and when tracking
 * comes back the position continues from where it was instead of jumping.
 */
class PositionFusion(
    /**
     * Movement further than this from the recenter point is clamped. Was 1.5 m (seated use); raised so you
     * can walk across a room and screens pinned to it stay put (16 Dec). Bad ARCore jumps are caught by [jumpM].
     */
    val maxRadiusM: Float = 8f,
    /** How fast the heading difference follows a new measurement (per second). */
    val yawFollowPerS: Float = 3f,
    /** Seconds of stillness over which the heading difference settles before it is locked. */
    val settleS: Float = 1f,
    /** ARCore poses arrive at the camera rate (~30 Hz); the shown position eases toward them over this time. */
    val smoothS: Float = 0.033f,
    /** An ARCore position that moves further than this between two frames is a relocalisation, not real movement. */
    val jumpM: Float = 0.35f,
) {
    private var origin: Vec3? = null
    private var yawOffset = Float.NaN
    private var lastHeadYaw = Float.NaN
    private var stillS = 0f
    private var lastAr: Vec3? = null
    private var target = Vec3.ZERO

    /** Last head position, in DeskVR's world (metres). */
    var position: Vec3 = Vec3.ZERO
        private set
    /** Heading of DeskVR's world minus ARCore's (radians), or NaN before the first tracked frame. */
    val headingOffset: Float get() = yawOffset

    /** True while ARCore is tracking. */
    var tracking = false
        private set

    /** Makes the current place the origin and forgets the heading difference. */
    fun recenter() {
        origin = null; yawOffset = Float.NaN; lastAr = null; lastHeadYaw = Float.NaN; stillS = 0f
        target = Vec3.ZERO; position = Vec3.ZERO
    }

    /**
     * One render frame.
     * @param arPos ARCore camera position in ARCore's world, or null when ARCore is not tracking.
     * @param arYaw ARCore camera heading (radians, 0 = looking down -Z, + = turned left).
     * @param headYaw DeskVR's head heading at the same moment (from the rotation sensor, after recenter).
     * @param dtS time since the last call, seconds.
     */
    fun update(arPos: Vec3?, arYaw: Float, headYaw: Float, dtS: Float): Vec3 {
        if (arPos == null) {
            tracking = false
            lastAr = null
            return ease(dtS)
        }
        tracking = true
        val diff = wrap(headYaw - arYaw)
        // The rotation sensor runs 50-100 ms ahead of the camera, so while the head turns the measured
        // difference swings by several degrees. Following it then turned the whole room a little with every
        // head turn (Dylan, 10 Dec: "the monitors still move a bit"). It is only followed while the head is
        // nearly still, where the two agree.
        // And only for the first [settleS] of stillness after a start or recenter, then it is LOCKED: the
        // view turns with ARCore's camera, which is anchored to the room, so the offset never needs to move
        // again. Following the rotation sensor's slow drift for good turned the whole room by a few degrees
        // while you sat still, so screens slid after being dropped (Dylan, 11 Dec: "monitors move once I've
        // already dropped them"). A headset's world stays put the same way.
        val turnRate = if (lastHeadYaw.isNaN() || dtS <= 0f) 0f else kotlin.math.abs(wrap(headYaw - lastHeadYaw)) / dtS
        lastHeadYaw = headYaw
        yawOffset = when {
            yawOffset.isNaN() -> diff
            stillS >= settleS -> yawOffset
            turnRate > STILL_RAD_PER_S -> yawOffset
            else -> { stillS += dtS; wrap(yawOffset + wrap(diff - yawOffset) * min(1f, yawFollowPerS * dtS)) }
        }
        val prev = lastAr
        if (origin == null || prev == null || arPos.distanceTo(prev) > jumpM) {
            // Start, recenter, tracking regained or a relocalisation jump: continue from where we are.
            origin = arPos - Quat.fromYaw(-yawOffset).rotate(target)
        }
        lastAr = arPos
        var t = Quat.fromYaw(yawOffset).rotate(arPos - origin!!)
        val len = t.length()
        if (len > maxRadiusM) t = t * (maxRadiusM / len)
        target = t
        return ease(dtS)
    }

    /**
     * DeskVR's world -> ARCore's world, or null before the first tracked frame. DeskVR's world is ARCore's
     * turned by [headingOffset] about the recenter point, so a point fixed in ARCore's world (an anchor on
     * your wall) can be shown in DeskVR's world and back.
     */
    fun worldToAr(w: Vec3): Vec3? {
        val o = origin ?: return null
        if (yawOffset.isNaN()) return null
        return o + Quat.fromYaw(-yawOffset).rotate(w)
    }

    /** ARCore's world -> DeskVR's world (the inverse of [worldToAr]), or null before the first tracked frame. */
    fun arToWorld(a: Vec3): Vec3? {
        val o = origin ?: return null
        if (yawOffset.isNaN()) return null
        return Quat.fromYaw(yawOffset).rotate(a - o)
    }

    private fun ease(dtS: Float): Vec3 {
        val a = if (smoothS <= 0f) 1f else min(1f, dtS / smoothS)
        position = position.lerp(target, a)
        return position
    }

    companion object {
        /** Below this turn rate (radians per second) the head counts as still. */
        const val STILL_RAD_PER_S = 0.2f
        private val TWO_PI = (2 * PI).toFloat()
        private val PI_F = PI.toFloat()
        fun wrap(a: Float): Float {
            var x = a % TWO_PI
            if (x > PI_F) x -= TWO_PI
            if (x < -PI_F) x += TWO_PI
            return x
        }

        /** Heading of a camera whose local +Z axis (pointing backwards, OpenGL camera convention) is [zAxis]. */
        fun yawFromZAxis(zAxis: FloatArray): Float = kotlin.math.atan2(zAxis[0], zAxis[2])
    }
}
