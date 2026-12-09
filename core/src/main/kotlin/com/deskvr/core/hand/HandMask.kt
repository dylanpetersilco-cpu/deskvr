package com.deskvr.core.hand

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Soft-edged mask of a hand, built from the 21 landmarks: a palm polygon plus one capsule per
 * finger bone, sized from the palm width, slightly dilated, with feathered edges. The renderer draws
 * passthrough pixels inside the mask ON TOP of the virtual screens, so your real hands appear in
 * front of them.
 *
 * Coordinates are "aspect units": x = image x * aspect, y = 1 - image y (y up), so distances are
 * isotropic; the shader works in the same units.
 */
class HandMaskShape(
    /** Capsules: ax, ay, bx, by, radius (5 floats each). */
    val capsules: FloatArray,
    /** Palm polygon, convex, counter-clockwise: x, y pairs. */
    val palm: FloatArray,
    /** Edge feather width (same units). */
    val feather: Float,
) {
    val capsuleCount get() = capsules.size / 5
    val palmCount get() = palm.size / 2

    /** Signed distance (negative inside) to the hand outline at (x, y). */
    fun distance(x: Float, y: Float): Float {
        var d = Float.MAX_VALUE
        for (i in 0 until capsuleCount) {
            val o = i * 5
            d = min(d, segDist(x, y, capsules[o], capsules[o + 1], capsules[o + 2], capsules[o + 3]) - capsules[o + 4])
        }
        return min(d, polygonDistance(x, y))
    }

    /**
     * Axis-aligned bounds of everything the mask can cover (including the feather), as
     * floatArrayOf(minX, minY, maxX, maxY) in aspect units. The renderer draws only this rectangle.
     */
    fun bounds(): FloatArray {
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (i in 0 until capsuleCount) {
            val o = i * 5; val r = capsules[o + 4]
            if (r <= 0f) continue
            x0 = min(x0, min(capsules[o], capsules[o + 2]) - r); x1 = max(x1, max(capsules[o], capsules[o + 2]) + r)
            y0 = min(y0, min(capsules[o + 1], capsules[o + 3]) - r); y1 = max(y1, max(capsules[o + 1], capsules[o + 3]) + r)
        }
        for (i in 0 until palmCount) {
            x0 = min(x0, palm[i * 2]); x1 = max(x1, palm[i * 2]); y0 = min(y0, palm[i * 2 + 1]); y1 = max(y1, palm[i * 2 + 1])
        }
        val f = feather
        return floatArrayOf(x0 - f, y0 - f, x1 + f, y1 + f)
    }

    /** Mask coverage 0..1 with feathered edges (same formula as the shader). */
    fun coverage(x: Float, y: Float): Float {
        val d = distance(x, y)
        val t = ((d + feather * 0.5f) / feather).coerceIn(0f, 1f)
        return 1f - t * t * (3f - 2f * t)
    }

    /**
     * Ghost-hand opacity 0..1 at (x, y): a white, see-through silhouette with a brighter outline and
     * faint lines where one finger lies over another or over the palm (so a fist still reads as
     * fingers). [fill] is the opacity inside the hand; the outline is always clearly visible.
     * The GPU shader (Shaders.MASK_FS, ghost branch) uses the same formula.
     */
    fun ghostAlpha(x: Float, y: Float, fill: Float): Float {
        val d = distance(x, y)
        val t = ((d + feather * 0.5f) / feather).coerceIn(0f, 1f)
        val cov = 1f - t * t * (3f - 2f * t)
        if (cov <= 0f) return 0f
        val rimW = ghostRimWidth
        val rim = 1f - smooth(0f, rimW, -d)
        var inner = 0f
        if (d < -rimW * 0.5f) {
            // Outline of each whole finger (its 3 bones merged, so no lines at the joints) inside the hand.
            for (f in 0 until FINGER_CAPSULES.coerceAtMost(capsuleCount) / 3) {
                var df = Float.MAX_VALUE
                for (b in 0 until 3) {
                    val o = (f * 3 + b) * 5
                    df = min(df, segDist(x, y, capsules[o], capsules[o + 1], capsules[o + 2], capsules[o + 3]) - capsules[o + 4])
                }
                inner = max(inner, 1f - smooth(0f, rimW * 0.45f, kotlin.math.abs(df)))
            }
        }
        val a = fill.coerceIn(0f, 1f) + (GHOST_RIM_ALPHA - fill).coerceAtLeast(0f) * rim + GHOST_INNER_ALPHA * inner
        return (a * cov).coerceIn(0f, 1f)
    }

    /** Width of the bright ghost outline (same units). */
    val ghostRimWidth: Float get() = feather * 1.6f

    private fun polygonDistance(x: Float, y: Float): Float {
        val n = palmCount
        if (n < 3) return Float.MAX_VALUE
        var inside = true
        var edge = Float.MAX_VALUE
        for (i in 0 until n) {
            val ax = palm[i * 2]; val ay = palm[i * 2 + 1]
            val j = (i + 1) % n
            val bx = palm[j * 2]; val by = palm[j * 2 + 1]
            edge = min(edge, segDist(x, y, ax, ay, bx, by))
            // CCW polygon: inside if left of every edge.
            if ((bx - ax) * (y - ay) - (by - ay) * (x - ax) < 0f) inside = false
        }
        return if (inside) -edge else edge
    }

    companion object {
        /** Capsules 0..14 are finger bones (5 fingers x 3); the 16th is the wrist stub. */
        const val FINGER_CAPSULES = 15
        const val GHOST_RIM_ALPHA = 0.85f
        const val GHOST_INNER_ALPHA = 0.18f

        private fun smooth(e0: Float, e1: Float, x: Float): Float {
            val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        fun segDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
            val vx = bx - ax; val vy = by - ay
            val l2 = vx * vx + vy * vy
            val t = if (l2 < 1e-12f) 0f else (((px - ax) * vx + (py - ay) * vy) / l2).coerceIn(0f, 1f)
            return hypot(px - (ax + vx * t), py - (ay + vy * t))
        }
    }
}

object HandMaskBuilder {
    /** Finger bone chains (landmark indices); each consecutive pair is one capsule. */
    private val CHAINS = arrayOf(
        intArrayOf(LM.THUMB_CMC, LM.THUMB_MCP, LM.THUMB_IP, LM.THUMB_TIP),
        intArrayOf(LM.INDEX_MCP, LM.INDEX_PIP, LM.INDEX_DIP, LM.INDEX_TIP),
        intArrayOf(LM.MIDDLE_MCP, LM.MIDDLE_PIP, LM.MIDDLE_DIP, LM.MIDDLE_TIP),
        intArrayOf(LM.RING_MCP, LM.RING_PIP, LM.RING_DIP, LM.RING_TIP),
        intArrayOf(LM.PINKY_MCP, LM.PINKY_PIP, LM.PINKY_DIP, LM.PINKY_TIP),
    )
    /** Relative finger thickness (index = 1). */
    private val THICK = floatArrayOf(1.12f, 1.0f, 1.03f, 0.95f, 0.82f)
    /** Palm outline: wrist, thumb base, index/middle/ring/pinky knuckles. */
    private val PALM = intArrayOf(LM.WRIST, LM.THUMB_CMC, LM.INDEX_MCP, LM.MIDDLE_MCP, LM.RING_MCP, LM.PINKY_MCP)

    const val MAX_CAPSULES = 16 // 5 chains x 3 bones + wrist capsule

    /** Ghost hands hug the hand more tightly than the camera cut-out, with a crisper edge. */
    const val GHOST_SIZE = 0.92f
    const val GHOST_SOFTNESS = 0.12f

    /**
     * @param size multiplier on the finger thickness (setting "hand mask size", 1 = default)
     * @param softness 0..1 edge feather (setting "hand mask softness")
     * @param aspect image width / height
     */
    fun build(h: HandLandmarks, aspect: Float, size: Float = 1f, softness: Float = 0.5f): HandMaskShape {
        fun x(i: Int) = h.nx(i) * aspect
        fun y(i: Int) = 1f - h.ny(i)
        val palmW = hypot(x(LM.INDEX_MCP) - x(LM.PINKY_MCP), y(LM.INDEX_MCP) - y(LM.PINKY_MCP))
        val palmL = hypot(x(LM.WRIST) - x(LM.MIDDLE_MCP), y(LM.WRIST) - y(LM.MIDDLE_MCP)) * (0.085f / 0.095f)
        val palm = max(palmW, palmL)
        // A finger is ~22% of the palm width across; dilate slightly so edges never cut into skin.
        val base = palm * 0.13f * size.coerceIn(0.5f, 2f)
        val caps = FloatArray(MAX_CAPSULES * 5)
        var k = 0
        for ((c, chain) in CHAINS.withIndex()) {
            for (b in 0 until chain.size - 1) {
                val r = base * THICK[c] * (1f - 0.08f * b)
                caps[k++] = x(chain[b]); caps[k++] = y(chain[b]); caps[k++] = x(chain[b + 1]); caps[k++] = y(chain[b + 1]); caps[k++] = r
            }
        }
        // Wrist/forearm stub so the hand doesn't end in a hard edge at the wrist.
        val wx = x(LM.WRIST); val wy = y(LM.WRIST)
        val mx = x(LM.MIDDLE_MCP); val my = y(LM.MIDDLE_MCP)
        val len = hypot(wx - mx, wy - my).coerceAtLeast(1e-4f)
        val dx = (wx - mx) / len; val dy = (wy - my) / len
        caps[k++] = wx; caps[k++] = wy; caps[k++] = wx + dx * palm * 0.5f; caps[k++] = wy + dy * palm * 0.5f; caps[k++] = palm * 0.38f * size.coerceIn(0.5f, 2f)
        val poly = convexHullCcw(FloatArray(PALM.size * 2) { i -> if (i % 2 == 0) x(PALM[i / 2]) else y(PALM[i / 2]) })
        val feather = palm * (0.04f + 0.18f * softness.coerceIn(0f, 1f))
        return HandMaskShape(caps, poly, feather)
    }

    /** Gift-wrapping hull (counter-clockwise) of a small point set. */
    fun convexHullCcw(pts: FloatArray): FloatArray {
        val n = pts.size / 2
        if (n < 3) return pts
        val idx = (0 until n).sortedWith(compareBy({ pts[it * 2] }, { pts[it * 2 + 1] }))
        fun cross(o: Int, a: Int, b: Int) =
            (pts[a * 2] - pts[o * 2]) * (pts[b * 2 + 1] - pts[o * 2 + 1]) - (pts[a * 2 + 1] - pts[o * 2 + 1]) * (pts[b * 2] - pts[o * 2])
        val lower = ArrayList<Int>(); val upper = ArrayList<Int>()
        for (i in idx) { while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), i) <= 0f) lower.removeAt(lower.size - 1); lower += i }
        for (i in idx.reversed()) { while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), i) <= 0f) upper.removeAt(upper.size - 1); upper += i }
        val hull = lower.dropLast(1) + upper.dropLast(1)
        return FloatArray(hull.size * 2) { i -> pts[hull[i / 2] * 2 + (i % 2)] }
    }

    /** Euclidean length helper for tests. */
    fun len(x: Float, y: Float) = sqrt(x * x + y * y)
}
