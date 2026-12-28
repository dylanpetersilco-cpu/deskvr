package com.deskvr.core.render

import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/** A 64-bit fingerprint of everything a picture is made from: equal fingerprints mean an equal picture. */
class FrameSignature {
    var value = SEED
        private set

    fun reset(): FrameSignature { value = SEED; return this }
    fun add(v: Long): FrameSignature { value = (value xor v) * PRIME; value = value xor (value ushr 29); return this }
    fun add(v: Int) = add(v.toLong())
    fun add(v: Boolean) = add(if (v) 1L else 2L)

    /** Rounded to 1/4096: a quarter of a millimetre for a place, less than one brightness step for a colour. */
    fun add(v: Float) = add(quantize(v).toLong())
    fun add(v: Vec3) = add(v.x).add(v.y).add(v.z)
    fun add(a: FloatArray, count: Int = a.size): FrameSignature {
        for (i in 0 until count) add(a[i])
        return this
    }

    companion object {
        private const val SEED = -3750763034362895579L
        private const val PRIME = 1099511628211L
        private fun quantize(v: Float): Int = Math.round(v * 4096f)
    }
}

/**
 * Decides whether the two eye pictures have to be drawn again (heat, DECISIONS H5).
 *
 * With position tracking the view turns with the camera picture, about 30 times a second, while the
 * display loop runs up to 120 times a second. Most frames were therefore drawn from scratch to give exactly
 * the picture already there. Those are now shown again (only the cheap lens pass runs); anything that would
 * change the picture by as much as a fraction of a pixel draws at once, at full resolution.
 *
 * Not thread-safe: GL thread only.
 */
class FrameGate(
    /** Head movement smaller than this moves nothing by more than a fraction of a pixel. */
    private val moveM: Float = 0.0002f,
    /** Pictures inside the screens (video, web pages) alone redraw the view at most this often. */
    private val contentGapNs: Long = 14_000_000L,
) {
    private var valid = false
    private var rot = Quat.IDENTITY
    private var pos = Vec3.ZERO
    private var scene = 0L
    private var content = 0L
    private var drawnAtNs = 0L

    /** Forgets the last picture (new eye buffers, new GL context): the next frame is drawn. */
    fun invalidate() { valid = false }

    /**
     * True when the eyes must be drawn now; the given state then counts as drawn.
     * @param scene fingerprint of everything but the head pose and the pictures inside the screens.
     * @param content fingerprint of the pictures inside the screens.
     * @param turnRad a head turn that is still too small to see (a quarter of a rendered pixel).
     * @param always something on view moves by itself every frame (a virtual place, a recording light).
     */
    fun shouldDraw(nowNs: Long, headRot: Quat, headPos: Vec3, scene: Long, content: Long, turnRad: Float, always: Boolean): Boolean {
        val sinceNs = nowNs - drawnAtNs
        val draw = !valid || always || scene != this.scene ||
            headPos.distanceTo(pos) > moveM || angle(headRot, rot) > turnRad ||
            (content != this.content && sinceNs !in 0 until contentGapNs)
        if (draw) {
            valid = true
            rot = headRot; pos = headPos; this.scene = scene; this.content = content; drawnAtNs = nowNs
        }
        return draw
    }

    companion object {
        /** Angle between two unit rotations, exact for tiny angles (acos of the dot product is not, in floats). */
        fun angle(a: Quat, b: Quat): Float {
            val d = a.conjugate() * b
            return 2f * abs(sqrt(d.x * d.x + d.y * d.y + d.z * d.z).coerceAtMost(1f).let { kotlin.math.asin(it) })
        }

        /** A quarter of one rendered pixel, as an angle, for an eye picture [eyeWidthPx] wide showing [fovDeg]. */
        fun quarterPixelRad(fovDeg: Float, eyeWidthPx: Int): Float =
            Math.toRadians(fovDeg.toDouble()).toFloat() / eyeWidthPx.coerceAtLeast(1) * 0.25f
    }
}
