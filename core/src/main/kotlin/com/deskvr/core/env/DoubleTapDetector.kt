package com.deskvr.core.env

import kotlin.math.sqrt

/**
 * Double-tap on the headset (the phone in its goggles), from the accelerometer, like a standalone
 * headset's "double-tap the side for passthrough".
 *
 * A finger tap on the goggles is a short, sharp jolt: the acceleration jumps and falls back within
 * ~20-40 ms. Turning or nodding the head changes acceleration slowly. So each sample is compared with a
 * slow running average (a high-pass), and a TAP is a high-pass peak above [tapThreshold] that is over
 * within [maxTapMs], after at least [quietMs] of calm. Two taps [minGapMs]..[maxGapMs] apart make a
 * double tap. A shaking head (several spikes in a row) never counts: a third spike within the window
 * after a double tap is ignored, and fast head turns (gyroscope) block taps for a moment.
 *
 * Not tuned on Dylan's goggles yet (cloud build): every spike is logged with its size, so the
 * thresholds can be set from his first try.
 */
class DoubleTapDetector(
    /** High-pass peak (m/s^2) that counts as a tap. A phone in a plastic/cardboard headset tapped with a finger: ~4-15. */
    var tapThreshold: Float = 5.5f,
    val maxTapMs: Long = 60L,
    val quietMs: Long = 120L,
    val minGapMs: Long = 90L,
    val maxGapMs: Long = 450L,
    /** Head turning faster than this (rad/s) blocks taps; a tap barely turns the head. */
    val maxTurnRadS: Float = 2.5f,
    /** Running average time constant, ms. */
    val averageMs: Float = 120f,
) {
    private var avg = FloatArray(3)
    private var haveAvg = false
    private var lastT = 0L
    private var spikeStart = -1L
    private var spikePeak = 0f
    private var lastSpikeEnd = -1L
    private var calmSince = 0L
    private var firstTapAt = -1L
    private var blockedUntil = 0L
    private var extraAfterDouble = -1L

    /** Size of the last spike (m/s^2), for the log. */
    var lastPeak = 0f
        private set

    /** Called for a single tap that was seen (for logging/tuning); may be null. */
    var onTap: ((peak: Float, tMs: Long) -> Unit)? = null

    /** Gyroscope: head turn rate, rad/s. */
    fun onTurnRate(rateRadS: Float, tMs: Long) {
        if (rateRadS > maxTurnRadS) blockedUntil = tMs + 250L
    }

    /** One accelerometer sample (m/s^2, gravity included). Returns true on a double tap. */
    fun onAccel(x: Float, y: Float, z: Float, tMs: Long): Boolean {
        if (!haveAvg) { avg[0] = x; avg[1] = y; avg[2] = z; haveAvg = true; lastT = tMs; calmSince = tMs; return false }
        val dt = (tMs - lastT).coerceIn(1L, 100L).toFloat()
        lastT = tMs
        val hx = x - avg[0]; val hy = y - avg[1]; val hz = z - avg[2]
        val hp = sqrt(hx * hx + hy * hy + hz * hz)
        // A spike must not drag the average (so the next tap is measured against calm).
        if (hp < tapThreshold * 0.5f) {
            val a = (dt / averageMs).coerceAtMost(1f)
            avg[0] += hx * a; avg[1] += hy * a; avg[2] += hz * a
        }
        // A pending first tap that waited too long is forgotten.
        if (firstTapAt >= 0 && tMs - firstTapAt > maxGapMs) firstTapAt = -1L
        if (hp >= tapThreshold) {
            if (spikeStart < 0) { spikeStart = tMs; spikePeak = hp } else spikePeak = maxOf(spikePeak, hp)
            return false
        }
        if (spikeStart < 0) {
            if (hp > tapThreshold * 0.35f) calmSince = tMs
            return false
        }
        // A spike just ended.
        val start = spikeStart
        val len = tMs - start
        val peak = spikePeak
        val calmBefore = start - calmSince
        spikeStart = -1L
        lastPeak = peak
        calmSince = tMs
        if (len > maxTapMs || tMs < blockedUntil) { firstTapAt = -1L; return false }
        val wasCalm = calmBefore >= quietMs || (firstTapAt >= 0)
        if (!wasCalm) { firstTapAt = -1L; return false }
        onTap?.invoke(peak, start)
        if (extraAfterDouble >= 0 && start - extraAfterDouble < maxGapMs) {
            // A third tap right after a double: treat as shaking, nothing more.
            firstTapAt = -1L; return false
        }
        val first = firstTapAt
        if (first < 0) { firstTapAt = start; return false }
        val gap = start - first
        if (gap < minGapMs) return false
        firstTapAt = -1L
        extraAfterDouble = start
        return true
    }

    fun reset() { haveAvg = false; spikeStart = -1L; firstTapAt = -1L; extraAfterDouble = -1L }

    companion object {
        fun magnitude(x: Float, y: Float, z: Float) = sqrt(x * x + y * y + z * z)
    }
}
