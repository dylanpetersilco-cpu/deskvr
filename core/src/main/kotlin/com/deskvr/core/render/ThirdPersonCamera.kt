package com.deskvr.core.render

import com.deskvr.core.math.Vec3
import kotlin.math.exp
import kotlin.math.tan

/**
 * The floating third-person camera (Dylan, 17 Dec): you place it anywhere in the room, it keeps itself
 * pointed at you, and it records you in your space with your screens and hands around you, for YouTube.
 * It is separate from "Record what you see" (your own eye view).
 *
 * Pure maths: where it is, what it looks at (smoothed so your head's small movements don't shake the
 * shot), and the view and projection matrices of its 16:9 picture.
 */
class ThirdPersonCamera {
    /** Camera position (world, m). */
    var position = Vec3.ZERO
        private set
    /** Placed in the room and shown. */
    var placed = false
        private set
    var framing = Framing.ME_AND_SCREENS
    var lens = Lens.NORMAL
    /** Smoothed point the camera looks at. */
    var target = Vec3.ZERO
        private set
    private var targetInit = false

    enum class Framing(val label: String) {
        /** Keeps you (your head and upper body) in the middle. */
        ME("Aim at me"),
        /** Halfway between you and your screens: you and your setup in one shot. */
        ME_AND_SCREENS("Me + my screens"),
    }

    enum class Lens(val label: String, val horizontalDeg: Float) {
        NORMAL("Normal lens", 62f),
        WIDE("Wide lens", 92f),
    }

    /**
     * Puts the camera at a good first spot: behind you and to your right, a little above your head, about
     * [distanceM] away: the over-the-shoulder shot that shows you AND the fronts of your screens (a camera in
     * front of you would film the backs of the screens, with you hidden behind them). [headYaw]: radians,
     * 0 = facing -Z.
     */
    fun placeDefault(head: Vec3, headYaw: Float, distanceM: Float = DEFAULT_DISTANCE_M) {
        val a = headYaw + DEFAULT_SIDE_RAD
        val dir = Vec3(-kotlin.math.sin(a), 0f, -kotlin.math.cos(a))
        place(head + dir * distanceM + Vec3(0f, DEFAULT_RAISE_M, 0f), head)
    }

    fun place(at: Vec3, head: Vec3) {
        position = at
        placed = true
        target = head; targetInit = true
    }

    /** Moves the camera (dragging it). Never inside your head. */
    fun moveTo(at: Vec3, head: Vec3) {
        val rel = at - head
        val d = rel.length()
        position = if (d < MIN_DISTANCE_M) head + (if (d < 1e-4f) Vec3(0f, 0f, -1f) else rel / d) * MIN_DISTANCE_M else at
    }

    fun remove() { placed = false; targetInit = false }

    /** Where the camera should look this frame, before smoothing. */
    fun aimPoint(head: Vec3, screensCentre: Vec3?): Vec3 {
        // A little below the eyes, so head and shoulders sit in the frame, not just the goggles.
        val me = head + Vec3(0f, -0.12f, 0f)
        return if (framing == Framing.ME_AND_SCREENS && screensCentre != null) me.lerp(screensCentre, 0.45f) else me
    }

    /** Eases the look target toward [aim] (about [SMOOTH_S] seconds to settle). */
    fun update(aim: Vec3, dtSec: Float) {
        if (!targetInit) { target = aim; targetInit = true; return }
        val k = 1f - exp(-dtSec / SMOOTH_S)
        target = target.lerp(aim, k)
    }

    /** Unit direction the camera looks along. */
    val forward: Vec3 get() = (target - position).normalized().let { if (it == Vec3.ZERO) Vec3.FORWARD else it }

    /** Column-major view matrix (world -> camera), camera upright (no roll), like android.opengl.Matrix.setLookAtM. */
    fun viewMatrix(out: FloatArray = FloatArray(16)): FloatArray {
        val f = forward
        var s = f.cross(Vec3.UP)
        s = if (s.length() < 1e-4f) Vec3.RIGHT else s.normalized()
        val u = s.cross(f)
        out[0] = s.x; out[1] = u.x; out[2] = -f.x; out[3] = 0f
        out[4] = s.y; out[5] = u.y; out[6] = -f.y; out[7] = 0f
        out[8] = s.z; out[9] = u.z; out[10] = -f.z; out[11] = 0f
        out[12] = -s.dot(position); out[13] = -u.dot(position); out[14] = f.dot(position); out[15] = 1f
        return out
    }

    /** Vertical field of view (degrees) for a 16:9 picture with this lens. */
    fun verticalFovDeg(aspect: Float = 16f / 9f): Float {
        val h = Math.toRadians(lens.horizontalDeg / 2.0)
        return Math.toDegrees(2.0 * kotlin.math.atan(tan(h) / aspect)).toFloat()
    }

    companion object {
        const val DEFAULT_DISTANCE_M = 1.3f
        /** 140 degrees round to your right: behind your right shoulder. */
        const val DEFAULT_SIDE_RAD = -2.44f
        const val DEFAULT_RAISE_M = 0.3f
        const val MIN_DISTANCE_M = 0.35f
        const val SMOOTH_S = 0.45f
    }
}
