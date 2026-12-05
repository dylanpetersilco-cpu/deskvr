package com.deskvr.core.filter

import kotlin.math.PI
import kotlin.math.abs

/**
 * One Euro filter (Casiez et al. 2012). Low jitter when still, low lag when moving.
 * minCutoff: Hz, lower = smoother when still. beta: speed coefficient, higher = less lag when moving.
 */
class OneEuroFilter(
    var minCutoff: Double = 1.0,
    var beta: Double = 0.007,
    var dCutoff: Double = 1.0,
) {
    private var xPrev = 0.0
    private var dxPrev = 0.0
    private var tPrev = -1.0
    private var initialized = false

    fun reset() { initialized = false }

    private fun alpha(cutoff: Double, dt: Double): Double {
        val tau = 1.0 / (2.0 * PI * cutoff)
        return 1.0 / (1.0 + tau / dt)
    }

    /** @param tSeconds monotonic timestamp in seconds. */
    fun filter(x: Double, tSeconds: Double): Double {
        if (!initialized) {
            initialized = true
            xPrev = x; dxPrev = 0.0; tPrev = tSeconds
            return x
        }
        var dt = tSeconds - tPrev
        if (dt <= 1e-6) dt = 1e-3
        tPrev = tSeconds
        val dx = (x - xPrev) / dt
        val aD = alpha(dCutoff, dt)
        val dxHat = aD * dx + (1 - aD) * dxPrev
        val cutoff = minCutoff + beta * abs(dxHat)
        val a = alpha(cutoff, dt)
        val xHat = a * x + (1 - a) * xPrev
        xPrev = xHat; dxPrev = dxHat
        return xHat
    }
}

/** Filters all 21 landmarks x 3 coordinates of one hand. */
class LandmarkFilter(minCutoff: Double, beta: Double, dCutoff: Double, private val count: Int = 21) {
    private val filters = Array(count * 3) { OneEuroFilter(minCutoff, beta, dCutoff) }

    fun configure(minCutoff: Double, beta: Double, dCutoff: Double) {
        filters.forEach { it.minCutoff = minCutoff; it.beta = beta; it.dCutoff = dCutoff }
    }

    fun reset() = filters.forEach { it.reset() }

    /** xyz: flat array length count*3, filtered in place. */
    fun filter(xyz: FloatArray, tSeconds: Double) {
        require(xyz.size >= count * 3)
        for (i in 0 until count * 3) xyz[i] = filters[i].filter(xyz[i].toDouble(), tSeconds).toFloat()
    }
}
