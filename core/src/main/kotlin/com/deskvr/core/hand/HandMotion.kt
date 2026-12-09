package com.deskvr.core.hand

import com.deskvr.core.math.Vec3

/*
 * Hand latency hiding and stray-detection gating, ported in idea (not code) from CardboardXR's
 * HandTracker (Apache-2.0, https://github.com/brenpoly/CardboardXR). See THIRD_PARTY_NOTICES.md.
 */

/**
 * Moves the latest hand result on by the palm's smoothed velocity for the time since it arrived,
 * so the drawn hand and its ray keep up between results instead of trailing one result behind
 * (the old interpolation added a whole result interval, ~33 ms at 30 Hz, of delay).
 *
 * The whole hand moves by the PALM's velocity: fingertips jump while pinching (they hide each
 * other), and per-joint velocities doubled the visible jitter in CardboardXR's measurements.
 */
class PalmPredictor(
    var gain: Float = 0.8f,
    var maxLeadMs: Long = 150,
    private val maxSpeedGapMs: Long = 200,
    private val speedBlend: Float = 0.5f,
) {
    private var lastPalm: Vec3? = null
    private var lastMs = 0L
    /** Smoothed palm velocity in metres per second. */
    var velocity: Vec3 = Vec3.ZERO
        private set

    fun reset() { lastPalm = null; lastMs = 0L; velocity = Vec3.ZERO }

    /** Call once per new hand result with its palm centre and arrival time. */
    fun onResult(palm: Vec3, nowMs: Long) {
        val prev = lastPalm
        if (prev != null) {
            val dtMs = nowMs - lastMs
            if (dtMs in 1..maxSpeedGapMs) {
                val v = (palm - prev) / (dtMs / 1000f)
                velocity = velocity.lerp(v, speedBlend)
            } else velocity = Vec3.ZERO
        }
        lastPalm = palm; lastMs = nowMs
    }

    /** Offset to add to every joint of the latest result when drawing at [nowMs]. */
    fun offset(nowMs: Long): Vec3 {
        if (lastPalm == null || gain <= 0f) return Vec3.ZERO
        val leadS = ((nowMs - lastMs).coerceIn(0L, maxLeadMs)) / 1000f
        return velocity * (leadS * gain)
    }
}

/**
 * Decides whether a hand's pinches may count yet: it must have been seen in [steadyResults]
 * results in a row, and a NEW hand (not one already followed) must be within [maxNewDistanceM]
 * of the camera, since the palm detector reports stray "hands" 0.9-1.7 m away.
 */
class HandGate(var steadyResults: Int = 2, var maxNewDistanceM: Float = 0.8f) {
    private var seen = 0
    private var following = false

    val accepted: Boolean get() = following && seen >= steadyResults

    /** A result for this hand arrived, at [distanceM] from the camera. Returns [accepted]. */
    fun onResult(distanceM: Float): Boolean {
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
