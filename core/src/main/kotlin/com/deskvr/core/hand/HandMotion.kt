package com.deskvr.core.hand

/*
 * Stray-hand gating, ported in idea (not code) from CardboardXR's HandTracker
 * (Apache-2.0, https://github.com/brenpoly/CardboardXR). See THIRD_PARTY.md.
 */

/**
 * Decides whether a hand may act yet: it must have been seen in [steadyResults] results in a row,
 * and a NEW hand (not one already followed) must be within [maxNewDistanceM] of the camera, since
 * the palm detector reports stray "hands" 0.9-1.7 m away.
 */
class HandGate(var steadyResults: Int = 2, var maxNewDistanceM: Float = 0.8f) {
    private var seen = 0
    private var following = false

    val accepted: Boolean get() = following && seen >= steadyResults

    /** A result for this hand arrived, at [distanceM] from the camera. Returns [accepted]. */
    fun onResult(distanceM: Float, known: Boolean = false): Boolean {
        // A hand seen moments ago (or holding something) is the same hand back after a missed result: no
        // distance check and no waiting for a steady run.
        if (known) { following = true; seen = maxOf(seen + 1, steadyResults); return true }
        if (!following) {
            if (distanceM > maxNewDistanceM) { seen = 0; return false }
            following = true
        }
        seen++
        return accepted
    }

    /** The hand was not in the latest result. */
    fun onLost() { seen = 0; following = false }
}
