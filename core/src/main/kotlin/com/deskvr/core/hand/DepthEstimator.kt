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
 * Short-horizon prediction of where the hand will be, to hide some of the camera + model latency. Tracking
 * runs at ~30 fps; the renderer asks for positions at the time of the camera picture on screen (and a little
 * ahead for aiming).
 *
 * The whole hand is moved as ONE piece, by the palm centre's velocity averaged over the last few results.
 * Until 18 Dec every landmark was pushed along its own last-two-results velocity: that extrapolated each
 * fingertip's tracking wobble up to ~1.8x, so once the smoothing in front of it was made snappier
 * (HandSmoother, DECISIONS 129) the drawn fingers shook, stretched and swung (Dylan, in the goggles, 18 Dec:
 * "the hands look kind of crazy"). A still or slowly moving hand is not predicted at all (wobble is not
 * movement); prediction fades in with speed. Capped at [maxAheadMs] so a dropped result never flings a hand off.
 */
class LandmarkPredictor(var maxAheadMs: Long = 50) {
    private var cur: Array<Vec3>? = null
    private var curMs = 0L
    private var prevCentre: Vec3? = null
    private var prevMs = 0L
    /** Palm velocity, image units per ms (x, y only). */
    private var vx = 0f
    private var vy = 0f
    private var hasVel = false

    fun reset() { cur = null; curMs = 0L; prevCentre = null; prevMs = 0L; vx = 0f; vy = 0f; hasVel = false }

    fun push(points: Array<Vec3>, timeMs: Long) {
        val c = centreOf(points)
        val pc = prevCentre
        val dt = timeMs - prevMs
        if (pc != null && dt in 1L..200L) {
            val ix = (c.x - pc.x) / dt; val iy = (c.y - pc.y) / dt
            if (hasVel) { vx += (ix - vx) * VELOCITY_BLEND; vy += (iy - vy) * VELOCITY_BLEND } else { vx = ix; vy = iy; hasVel = true }
        } else { vx = 0f; vy = 0f; hasVel = false }
        prevCentre = c; prevMs = timeMs
        cur = points; curMs = timeMs
    }

    val hasData: Boolean get() = cur != null

    /** Palm speed in palm widths a second (0 with no history). */
    fun speedPalmsPerSecond(): Float {
        val c = cur ?: return 0f
        if (!hasVel) return 0f
        if (c.size < LM.COUNT) return Float.MAX_VALUE   // not a whole hand: no palm to measure by, always predict
        val palm = palmWidth(c).coerceAtLeast(1e-4f)
        return kotlin.math.hypot(vx, vy) * 1000f / palm
    }

    /** Positions at [timeMs] (typically "now + prediction"). */
    fun at(timeMs: Long): Array<Vec3>? {
        val c = cur ?: return null
        if (!hasVel) return c
        val ahead = (timeMs - curMs).coerceIn(0L, maxAheadMs)
        if (ahead == 0L) return c
        val s = speedPalmsPerSecond()
        val gain = ((s - START_PALMS_PER_S) / (FULL_PALMS_PER_S - START_PALMS_PER_S)).coerceIn(0f, 1f)
        if (gain <= 0f) return c
        val g = gain * gain * (3f - 2f * gain)
        val off = Vec3(vx * ahead * g, vy * ahead * g, 0f)
        return Array(c.size) { i -> c[i] + off }
    }

    companion object {
        /** Weight of the newest result in the velocity (the rest is the running average). */
        const val VELOCITY_BLEND = 0.5f
        /** Below this speed (palm widths a second) the hand is treated as still: no prediction. */
        const val START_PALMS_PER_S = 1.0f
        /** From this speed on, full prediction. */
        const val FULL_PALMS_PER_S = 3.0f

        private val PALM = intArrayOf(LM.WRIST, LM.INDEX_MCP, LM.MIDDLE_MCP, LM.RING_MCP, LM.PINKY_MCP)

        fun centreOf(p: Array<Vec3>): Vec3 {
            if (p.size < LM.COUNT) return p.fold(Vec3.ZERO) { a, b -> a + b } / p.size.toFloat()
            var x = 0f; var y = 0f; var z = 0f
            for (i in PALM) { x += p[i].x; y += p[i].y; z += p[i].z }
            return Vec3(x / PALM.size, y / PALM.size, z / PALM.size)
        }

        private fun palmWidth(p: Array<Vec3>): Float =
            kotlin.math.hypot(p[LM.INDEX_MCP].x - p[LM.PINKY_MCP].x, p[LM.INDEX_MCP].y - p[LM.PINKY_MCP].y)
    }
}
