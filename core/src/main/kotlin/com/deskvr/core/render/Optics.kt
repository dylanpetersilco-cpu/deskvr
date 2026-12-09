package com.deskvr.core.render

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Radial lens distortion helpers. The distortion pass samples the eye texture at
 *   p_src = p_out * (1 + k1 r^2 + k2 r^4)
 * where p_out is the output position relative to the lens centre (normalised to the eye viewport's
 * half-width) and r = |p_out|. Positive k1/k2 give barrel pre-distortion that cancels the lens's
 * pincushion distortion.
 */
object Distortion {
    fun factor(r: Float, k1: Float, k2: Float): Float {
        val r2 = r * r
        return 1f + k1 * r2 + k2 * r2 * r2
    }

    /** Maps an output point to the source point (the shader's mapping). */
    fun distort(x: Float, y: Float, k1: Float, k2: Float): Pair<Float, Float> {
        val f = factor(sqrt(x * x + y * y), k1, k2)
        return Pair(x * f, y * f)
    }

    /** Inverse of [distort] via Newton iteration on the radius. */
    fun undistort(x: Float, y: Float, k1: Float, k2: Float): Pair<Float, Float> {
        val rd = sqrt(x * x + y * y)
        if (rd < 1e-7f) return Pair(x, y)
        var r = rd
        repeat(20) {
            val r2 = r * r
            val fr = r * (1f + k1 * r2 + k2 * r2 * r2) - rd
            val dfr = 1f + 3f * k1 * r2 + 5f * k2 * r2 * r2
            if (abs(dfr) < 1e-7f) return@repeat
            r -= fr / dfr
        }
        val s = r / rd
        return Pair(x * s, y * s)
    }
}

object EyeGeometry {
    /**
     * Horizontal lens centre inside each eye viewport (0..1 of the viewport width), assuming the
     * lenses are centred on the physical screen and separated by the IPD.
     * @return Pair(leftEyeU, rightEyeU)
     */
    fun lensCentersU(ipdMeters: Float, screenWidthMeters: Float): Pair<Float, Float> {
        val left = 1f - ipdMeters / screenWidthMeters
        val right = ipdMeters / screenWidthMeters
        return Pair(left.coerceIn(0f, 1f), right.coerceIn(0f, 1f))
    }

    /** Symmetric perspective matrix (column-major) from a vertical FOV and aspect. */
    fun perspective(fovYDeg: Float, aspect: Float, near: Float, far: Float, out: FloatArray = FloatArray(16)): FloatArray {
        val f = 1f / tan(Math.toRadians(fovYDeg / 2.0)).toFloat()
        out.fill(0f)
        out[0] = f / aspect
        out[5] = f
        out[10] = (far + near) / (near - far)
        out[11] = -1f
        out[14] = 2f * far * near / (near - far)
        return out
    }
}

object Optics {
    /**
     * Scale for the distortion pass's sample position so each eye's picture fills its half of the
     * screen. The pass samples at centre + d * (1 + k1 r^2 + k2 r^4); at the eye's horizontal edge
     * (r = 1) that reaches 1 + k1 + k2 times too far, so everything past about 1/that was black.
     * [viewSize] 1 = fill to the edge; smaller values shrink the picture again (0.5..1).
     */
    fun fill(k1: Float, k2: Float, viewSize: Float): Float {
        val edge = Distortion.factor(1f, k1, k2)
        val f = if (edge > 1f) 1f / edge else 1f
        return (f / viewSize.coerceIn(0.5f, 1f)).coerceIn(0.2f, 1f)
    }
}