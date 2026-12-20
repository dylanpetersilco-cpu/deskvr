package com.deskvr.core.hand

/**
 * How often the hand model looks at the camera (DECISIONS H2). At the full rate while a hand is in view, was
 * seen in the last second, or is holding something; when no hand has been seen for a second, half the rate
 * (capped at [IDLE_FPS]) until one comes back. Headsets do the same: with your hands down the model only has to
 * notice a hand arriving, and every frame it skips is a camera picture not converted and a model run not done.
 * The first result with a hand puts it straight back to the full rate, so a raised hand costs at most one
 * extra idle frame interval (about 33 ms at 30 a second).
 */
object HandScanRate {
    const val IDLE_FPS = 15
    const val IDLE_AFTER_MS = 1000L

    /** Model runs per second now. [msSinceHand] = time since the last result that had a hand (Long.MAX_VALUE: never). */
    fun fps(targetFps: Int, msSinceHand: Long, holding: Boolean): Int {
        val full = targetFps.coerceIn(1, 60)
        if (holding || msSinceHand < IDLE_AFTER_MS) return full
        return minOf(full, maxOf(IDLE_FPS, full / 2))
    }

    /** Smallest gap (ms) between two camera pictures sent to the model at [fps]. */
    fun intervalMs(fps: Int): Long = 1000L / fps.coerceIn(1, 60)
}
