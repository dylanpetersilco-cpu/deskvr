package com.deskvr.core.interact

import com.deskvr.core.math.Ray

/**
 * Where a pinch was aimed, taken from just BEFORE the fingers closed.
 *
 * Closing a pinch moves the fingertips, and the pinch is only recognised a few camera frames after it
 * starts, so the aim at that moment has already slid off the button (or, for a frame where the closing
 * hand looked like a fist, points at nothing). Hand-tracking toolkits handle this "pinch drift" by
 * using the aim from a moment earlier; this does the same (idea from the MIT-licensed Mixed Reality
 * Toolkit's pinch-ray stabilisation and common Quest-style practice; no code copied).
 *
 * @param T the hovered thing (a target id or object).
 */
class PrePinchAim<T : Any>(
    /**
     * How far back to look: about the time from "fingers start closing" to "pinch recognised" (~195-295 ms with
     * the 70 ms pinch debounce, HandTrackingBenchmark). 200, not 120 (18 Dec, DECISIONS 130): at 120 the aim
     * was taken while the fingers were already closing and the click landed ~2.3-2.7 degrees off where you
     * pointed; at 200 it lands within ~0.1 degree for quick and slow pinches alike.
     */
    var rewindMs: Long = 200L,
    /** Never use an aim older than this. */
    var maxAgeMs: Long = 450L,
) {
    data class Aim<T>(val timeMs: Long, val target: T, val ray: Ray)

    private val history = ArrayDeque<Aim<T>>()

    /** Call every frame the hand hovers [target] along [ray] (not while a pinch is held). */
    fun record(timeMs: Long, target: T, ray: Ray) {
        history.addLast(Aim(timeMs, target, ray))
        while (history.isNotEmpty() && timeMs - history.first().timeMs > maxAgeMs) history.removeFirst()
    }

    /**
     * The aim to use for a pinch recognised at [nowMs]: the newest one at least [rewindMs] old, else the
     * oldest recent one, else null (then use the live aim).
     */
    fun pick(nowMs: Long): Aim<T>? {
        while (history.isNotEmpty() && nowMs - history.first().timeMs > maxAgeMs) history.removeFirst()
        if (history.isEmpty()) return null
        return history.lastOrNull { nowMs - it.timeMs >= rewindMs } ?: history.first()
    }

    fun clear() = history.clear()
}
