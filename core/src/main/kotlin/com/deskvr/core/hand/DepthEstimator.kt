package com.deskvr.core.hand

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.filter.OneEuroFilter
import com.deskvr.core.math.Vec3

/**
 * Single-camera hand depth: palm size against camera intrinsics, heavily smoothed (One Euro) and
 * clamped to where a seated person's hand can actually be. Depth is only used as a soft signal
 * ("is the hand reaching forward?" and push/pull while holding a window), never for targeting.
 */
class DepthEstimator(var config: GestureConfig = GestureConfig()) {
    private val filter = OneEuroFilter(config.depthMinCutoff.toDouble(), 0.3, 1.0)
    var depthM = Float.NaN
        private set

    fun reset() { filter.reset(); depthM = Float.NaN }

    /** Raw depth in metres (palm-to-camera) -> smoothed, clamped depth. */
    fun update(rawDepthM: Float, tSeconds: Double): Float {
        if (!rawDepthM.isFinite()) return depthM
        val clamped = rawDepthM.coerceIn(MIN_M, MAX_M)
        filter.minCutoff = config.depthMinCutoff.toDouble()
        depthM = filter.filter(clamped.toDouble(), tSeconds).toFloat()
        return depthM
    }

    /** 0 = hand near the chest, 1 = arm stretched, from the calibrated near/far distances. */
    fun reach(): Float = reachOf(depthM, config)

    companion object {
        const val MIN_M = 0.12f
        const val MAX_M = 0.90f

        fun reachOf(depthM: Float, cfg: GestureConfig): Float {
            if (!depthM.isFinite()) return 0f
            val span = (cfg.reachFarM - cfg.reachNearM).coerceAtLeast(0.05f)
            return ((depthM - cfg.reachNearM) / span).coerceIn(0f, 1f)
        }
    }
}

/**
 * Short-horizon prediction of landmark positions from their velocity, to hide some of the camera +
 * model latency. Tracking runs at ~30 fps; the renderer asks for positions at display rate.
 * Extrapolation is capped at [maxAheadMs] so a dropped frame never flings a hand off.
 */
class LandmarkPredictor(var maxAheadMs: Long = 50) {
    private var prev: Array<Vec3>? = null
    private var cur: Array<Vec3>? = null
    private var prevMs = 0L
    private var curMs = 0L

    fun reset() { prev = null; cur = null; prevMs = 0L; curMs = 0L }

    fun push(points: Array<Vec3>, timeMs: Long) {
        prev = cur; prevMs = curMs
        cur = points; curMs = timeMs
    }

    val hasData: Boolean get() = cur != null

    /** Positions at [timeMs] (typically "now + prediction"). */
    fun at(timeMs: Long): Array<Vec3>? {
        val c = cur ?: return null
        val p = prev ?: return c
        val span = (curMs - prevMs).coerceAtLeast(1L)
        if (span > 200L) return c
        val ahead = (timeMs - curMs).coerceIn(0L, maxAheadMs)
        val k = ahead.toFloat() / span
        return Array(c.size) { i -> c[i] + (c[i] - p[i]) * k }
    }
}
