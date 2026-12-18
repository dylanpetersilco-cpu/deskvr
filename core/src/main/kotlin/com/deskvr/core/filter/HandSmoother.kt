package com.deskvr.core.filter

import com.deskvr.core.hand.LM
import kotlin.math.PI
import kotlin.math.hypot

/**
 * Smooths one hand's 21 landmarks with a One Euro filter (Casiez et al. 2012) that is shared by the whole hand.
 *
 * Why not one filter per number ([LandmarkFilter], used until 18 Dec):
 *  - Its speed term was measured in image units (0..1 across the picture), where a hand moves about 0.5 a
 *    second, so with beta 0.02 the cutoff never rose above ~1.5 Hz: every move trailed by ~100 ms and the
 *    pinch itself was seen ~100 ms late (the fingers closing were smoothed like noise).
 *  - Each of the 63 numbers chose its own cutoff, so a moving hand was smoothed unevenly and stretched.
 *
 * Here speed is measured in palm widths per second (the same at any distance from the camera) from the palm
 * centre and the two pinch fingertips, and one cutoff is applied to every landmark, so the hand keeps its shape.
 * A still hand gets [minCutoff] (smooth, no jitter); the moment the hand moves or the fingers start to close the
 * cutoff rises with the speed (little lag). Same idea as the per-hand filtering in Google's MediaPipe hand
 * tracking graph (Apache-2.0, idea only, no code copied).
 *
 * A hand missing for less than [keepThroughGapMs] keeps its filter state, so one dropped camera result
 * does not restart the smoothing from a raw, jittery sample.
 */
class HandSmoother(
    /** Hz while the hand is still (lower = smoother). */
    var minCutoff: Double = DEFAULT_MIN_CUTOFF,
    /** Extra Hz per palm width a second of movement above [deadband] (higher = less lag when moving). */
    var beta: Double = DEFAULT_BETA,
    /** Hz of the low-pass on the speed itself. */
    var dCutoff: Double = DEFAULT_D_CUTOFF,
    /** Speeds below this (palm widths a second) are tracking wobble, not movement, and don't open the filter. */
    var deadband: Double = DEFAULT_DEADBAND,
    var keepThroughGapMs: Long = 250L,
    /** Like [deadband], for the finger shape (fingertip speed relative to the palm). */
    var shapeDeadband: Double = DEFAULT_SHAPE_DEADBAND,
    /** Like [beta], for the finger shape: kept high so a pinch is seen quickly. */
    var shapeBeta: Double = DEFAULT_SHAPE_BETA,
) {
    private val n = LM.COUNT * 3
    /** Filtered palm centre (x, y, z). */
    private val centre = DoubleArray(3)
    /** Filtered landmarks relative to the palm centre. */
    private val shape = DoubleArray(n)
    private val prevRawCentre = DoubleArray(3)
    private val prevRawShape = DoubleArray(n)
    private var tPrev = 0.0
    private var moveHat = 0.0
    private var fingerHat = 0.0
    private var initialized = false

    /** Last cutoffs used (Hz) for the hand's position and for its finger shape, for logs and tests. */
    var lastMoveCutoffHz = 0.0
        private set
    var lastShapeCutoffHz = 0.0
        private set

    fun reset() { initialized = false; moveHat = 0.0; fingerHat = 0.0 }

    /** The hand was not in the latest result at [tSeconds]: forget it only after a real gap. */
    fun missing(tSeconds: Double) {
        if (initialized && (tSeconds - tPrev) * 1000.0 > keepThroughGapMs) reset()
    }

    /**
     * Filters [xyz] (21 x/y/z, x and y normalised to the image, z relative depth) in place.
     * [imageWidth]/[imageHeight] turn normalised units into square pixels.
     *
     * The hand is split into where it is (palm centre) and its shape (every landmark relative to the palm
     * centre), each with its own speed-driven cutoff: moving the whole hand makes the position follow quickly
     * without letting finger wobble through (which would read as pinches), and closing the fingers makes the
     * shape follow quickly while a still hand stays steady.
     */
    fun filter(xyz: FloatArray, tSeconds: Double, imageWidth: Int, imageHeight: Int) {
        require(xyz.size >= n)
        if (initialized && (tSeconds - tPrev) * 1000.0 > keepThroughGapMs) reset()
        val c = DoubleArray(3)
        for (i in PALM) for (k in 0..2) c[k] += xyz[i * 3 + k].toDouble() / PALM.size
        val rel = DoubleArray(n) { xyz[it] - c[it % 3] }
        if (!initialized) {
            c.copyInto(centre); c.copyInto(prevRawCentre); rel.copyInto(shape); rel.copyInto(prevRawShape)
            tPrev = tSeconds; moveHat = 0.0; fingerHat = 0.0; initialized = true
            lastMoveCutoffHz = minCutoff; lastShapeCutoffHz = minCutoff
            return
        }
        var dt = tSeconds - tPrev
        if (dt <= 1e-4) dt = 1e-3
        tPrev = tSeconds
        val w = imageWidth.toDouble(); val h = imageHeight.toDouble()
        val palm = palmScalePx(xyz, imageWidth.toFloat(), imageHeight.toFloat()).toDouble().coerceAtLeast(1.0)
        // Speeds from raw sample to raw sample (the filtered value lags and would under-read them), palm widths a second.
        val move = hypot((c[0] - prevRawCentre[0]) * w, (c[1] - prevRawCentre[1]) * h) / palm / dt
        // How fast the fingers are really changing shape, read so tracking wobble cancels out (18 Dec afternoon):
        // the pinch gap opening or closing (thumb tip to index tip), and all five fingertips moving together
        // relative to the palm (a fist curling, a hand opening). The fastest single fingertip, used in the morning,
        // read every wobble as movement and let it through.
        fun gap(a: DoubleArray) = hypot((a[LM.THUMB_TIP * 3] - a[LM.INDEX_TIP * 3]) * w, (a[LM.THUMB_TIP * 3 + 1] - a[LM.INDEX_TIP * 3 + 1]) * h)
        val gapRate = kotlin.math.abs(gap(rel) - gap(prevRawShape)) / palm / dt
        var mx = 0.0; var my = 0.0
        for (t in TIPS) { mx += (rel[t * 3] - prevRawShape[t * 3]) * w; my += (rel[t * 3 + 1] - prevRawShape[t * 3 + 1]) * h }
        val together = hypot(mx, my) / TIPS.size / palm / dt
        val fingers = maxOf(gapRate, together)
        val aD = alpha(dCutoff, dt)
        moveHat = aD * move + (1 - aD) * moveHat
        fingerHat = aD * fingers + (1 - aD) * fingerHat
        val moveCut = minCutoff + beta * (moveHat - deadband).coerceAtLeast(0.0)
        val shapeCut = minCutoff + shapeBeta * (fingerHat - shapeDeadband).coerceAtLeast(0.0)
        lastMoveCutoffHz = moveCut; lastShapeCutoffHz = shapeCut
        val aM = alpha(moveCut, dt); val aS = alpha(shapeCut, dt)
        c.copyInto(prevRawCentre); rel.copyInto(prevRawShape)
        for (k in 0..2) centre[k] = aM * c[k] + (1 - aM) * centre[k]
        for (i in 0 until n) {
            shape[i] = aS * rel[i] + (1 - aS) * shape[i]
            xyz[i] = (centre[i % 3] + shape[i]).toFloat()
        }
    }

    private fun alpha(cutoff: Double, dt: Double): Double {
        val tau = 1.0 / (2.0 * PI * cutoff)
        return 1.0 / (1.0 + tau / dt)
    }

    companion object {
        // Tuned on HandTrackingBenchmark (simulated 30 Hz MediaPipe stream), 18 Dec twice:
        //  - morning (DECISIONS 129): beta 4 / deadband 2.5 for position and shape. Pinch seen ~100 ms after the
        //    fingers meet (was ~230), but with the phone's real, larger wobble and the old per-landmark prediction the
        //    drawn hand shook (Dylan: "kind of crazy").
        //  - afternoon (DECISIONS 136): position beta 2.5 / deadband 4 (wobble and head sway no longer open the
        //    filter); shape beta 6 / deadband 3 (steadier fingers, a pinch still seen just as fast).
        //    HandJitterTest has the numbers.
        const val DEFAULT_MIN_CUTOFF = 0.8
        const val DEFAULT_BETA = 2.5
        const val DEFAULT_D_CUTOFF = 2.0
        const val DEFAULT_DEADBAND = 4.0
        const val DEFAULT_SHAPE_DEADBAND = 3.0
        const val DEFAULT_SHAPE_BETA = 6.0
        private val PALM = intArrayOf(LM.WRIST, LM.INDEX_MCP, LM.MIDDLE_MCP, LM.RING_MCP, LM.PINKY_MCP)
        private val TIPS = intArrayOf(LM.THUMB_TIP, LM.INDEX_TIP, LM.MIDDLE_TIP, LM.RING_TIP, LM.PINKY_TIP)

        private fun dist(xyz: FloatArray, a: Int, b: Int, w: Float, h: Float) =
            hypot((xyz[a * 3] - xyz[b * 3]) * w, (xyz[a * 3 + 1] - xyz[b * 3 + 1]) * h)

        /** Same palm scale as [com.deskvr.core.hand.HandLandmarks.palmScalePx]. */
        fun palmScalePx(xyz: FloatArray, w: Float, h: Float): Float =
            maxOf(dist(xyz, LM.INDEX_MCP, LM.PINKY_MCP, w, h), dist(xyz, LM.WRIST, LM.MIDDLE_MCP, w, h) * (0.085f / 0.095f))
    }
}
