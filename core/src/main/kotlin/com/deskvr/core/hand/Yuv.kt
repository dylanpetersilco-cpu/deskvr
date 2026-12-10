package com.deskvr.core.hand

/**
 * YUV_420_888 (as ARCore's CPU camera image gives it) to ARGB pixels for the hand model.
 * BT.601 limited range, the camera's usual output. Plain Kotlin; ~5 ms for 640 x 480 on a phone.
 */
object Yuv {
    fun toArgb(
        y: ByteArray, u: ByteArray, v: ByteArray,
        width: Int, height: Int,
        yRowStride: Int, uvRowStride: Int, uvPixelStride: Int,
        out: IntArray = IntArray(width * height),
    ): IntArray {
        for (row in 0 until height) {
            val yBase = row * yRowStride
            val uvBase = (row shr 1) * uvRowStride
            for (col in 0 until width) {
                val yy = ((y[yBase + col].toInt() and 0xff) - 16).coerceAtLeast(0)
                val uvi = uvBase + (col shr 1) * uvPixelStride
                val uu = (u[uvi].toInt() and 0xff) - 128
                val vv = (v[uvi].toInt() and 0xff) - 128
                val c = 1192 * yy
                val r = clamp((c + 1634 * vv) shr 10)
                val g = clamp((c - 833 * vv - 400 * uu) shr 10)
                val b = clamp((c + 2066 * uu) shr 10)
                out[row * width + col] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }

    private fun clamp(x: Int) = if (x < 0) 0 else if (x > 255) 255 else x
}
