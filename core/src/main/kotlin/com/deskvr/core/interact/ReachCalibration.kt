package com.deskvr.core.interact

import kotlin.math.abs

/**
 * The optional 15-second "reach calibration".
 *
 * Part 1 (touch): you touch a few dots with your index fingertip. For each dot we know where it is
 * drawn (as an image point, through [PassthroughGeometry.imageFor]) and where the fingertip
 * landmark was. A least-squares fit of `target = 0.5 + (tip - 0.5) * scale + offset` gives a
 * [TouchCalibration] that removes the systematic offset between the landmark and what you touch with
 * (finger pad vs tip, camera vs eye position, preview vs analysis crop).
 *
 * Part 2 (reach): you pull your hand to your chest, then stretch your arm. The smoothed palm
 * distances at both ends become the near/far reach range used for hover and push/pull.
 */
object ReachCalibration {
    data class Sample(val tipX: Float, val tipY: Float, val targetX: Float, val targetY: Float)
    data class Result(val touch: TouchCalibration, val reachNearM: Float, val reachFarM: Float, val rmsError: Float)

    /** Fits scale + offset. Needs at least 2 samples at different places; returns NONE otherwise. */
    fun fitTouch(samples: List<Sample>): TouchCalibration {
        if (samples.size < 2) return if (samples.size == 1) {
            val s = samples[0]; TouchCalibration(s.targetX - s.tipX, s.targetY - s.tipY, 1f)
        } else TouchCalibration.NONE
        // Unknowns: scale s, ox, oy. Equations: (tx-0.5) = s*(px-0.5) + ox ; (ty-0.5) = s*(py-0.5) + oy
        val n = samples.size
        val mpx = samples.sumOf { (it.tipX - 0.5f).toDouble() } / n
        val mpy = samples.sumOf { (it.tipY - 0.5f).toDouble() } / n
        val mtx = samples.sumOf { (it.targetX - 0.5f).toDouble() } / n
        val mty = samples.sumOf { (it.targetY - 0.5f).toDouble() } / n
        var num = 0.0; var den = 0.0
        for (s in samples) {
            val px = s.tipX - 0.5 - mpx; val py = s.tipY - 0.5 - mpy
            val tx = s.targetX - 0.5 - mtx; val ty = s.targetY - 0.5 - mty
            num += px * tx + py * ty; den += px * px + py * py
        }
        val scale = if (den < 1e-6) 1.0 else (num / den).coerceIn(0.7, 1.4)
        val ox = mtx - scale * mpx; val oy = mty - scale * mpy
        return TouchCalibration(ox.toFloat().coerceIn(-0.2f, 0.2f), oy.toFloat().coerceIn(-0.2f, 0.2f), scale.toFloat())
    }

    fun rmsError(cal: TouchCalibration, samples: List<Sample>): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0.0
        for (s in samples) {
            val (x, y) = cal.apply(s.tipX, s.tipY)
            sum += (x - s.targetX).let { it * it } + (y - s.targetY).let { it * it }
        }
        return kotlin.math.sqrt(sum / samples.size).toFloat()
    }

    /**
     * Reach range from palm distances recorded while pulled in and stretched out.
     * Uses robust ends (20th / 80th percentile) and keeps a sensible minimum span.
     */
    fun fitReach(nearDepths: List<Float>, farDepths: List<Float>, defaultNear: Float, defaultFar: Float): Pair<Float, Float> {
        fun pct(v: List<Float>, p: Float): Float? = v.filter { it.isFinite() }.sorted().let { s ->
            if (s.isEmpty()) null else s[((s.size - 1) * p).toInt()]
        }
        val near = pct(nearDepths, 0.2f) ?: defaultNear
        val far = pct(farDepths, 0.8f) ?: defaultFar
        if (far - near < 0.12f || abs(far - near) > 0.8f) return defaultNear to defaultFar
        return near.coerceIn(0.12f, 0.6f) to far.coerceIn(0.25f, 0.9f)
    }

    /** Default dot positions (image coordinates): centre, then four around it. */
    val DOTS = listOf(0.5f to 0.45f, 0.3f to 0.35f, 0.7f to 0.35f, 0.35f to 0.6f, 0.65f to 0.6f)
}
