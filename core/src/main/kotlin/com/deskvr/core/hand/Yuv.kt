package com.deskvr.core.hand

/**
 * YUV_420_888 (as ARCore's CPU camera image gives it) to ARGB pixels for the hand model.
 * BT.601 limited range, the camera's usual output. Plain Kotlin; ~5 ms for 640 x 480 on a phone.
 * [step] > 1 keeps every step-th pixel in each direction (a 1280 x 720 picture at step 2 becomes
 * 640 x 360, a quarter of the work); the output is (width / step) x (height / step).
 */
object Yuv {
    fun toArgb(
        y: ByteArray, u: ByteArray, v: ByteArray,
        width: Int, height: Int,
        yRowStride: Int, uvRowStride: Int, uvPixelStride: Int,
        step: Int = 1,
        out: IntArray = IntArray((width / step) * (height / step)),
    ): IntArray {
        val ow = width / step; val oh = height / step
        for (orow in 0 until oh) {
            val row = orow * step
            val yBase = row * yRowStride
            val uvBase = (row shr 1) * uvRowStride
            for (ocol in 0 until ow) {
                val col = ocol * step
                val yy = ((y[yBase + col].toInt() and 0xff) - 16).coerceAtLeast(0)
                val uvi = uvBase + (col shr 1) * uvPixelStride
                val uu = (u[uvi].toInt() and 0xff) - 128
                val vv = (v[uvi].toInt() and 0xff) - 128
                val c = 1192 * yy
                val r = clamp((c + 1634 * vv) shr 10)
                val g = clamp((c - 833 * vv - 400 * uu) shr 10)
                val b = clamp((c + 2066 * uu) shr 10)
                out[orow * ow + ocol] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }

    private fun clamp(x: Int) = if (x < 0) 0 else if (x > 255) 255 else x
}
