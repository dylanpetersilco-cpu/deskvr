package com.deskvr.core.interact

import kotlin.math.cos
import kotlin.math.sin

/**
 * Decides what a fingertip is hovering, forgivingly:
 *  - **Direct**: whatever the touch ray itself hits.
 *  - **Magnetic snap**: if the ray hits nothing, a target within [snapDeg] of it still counts
 *    (8 probe rays around the fingertip; the target hit by the most probes wins).
 *  - **Enlarged while hovered**: the current target keeps the hover while any probe within
 *    [enlargeDeg] still touches it, so a target grows slightly once you're on it.
 *  - **Hysteresis**: a different target has to win for [switchMs] before hover moves to it,
 *    so it never flickers between neighbours.
 *
 * [hitAt] answers "what does a ray offset by (dxDeg, dyDeg) from the fingertip hit?". Pure logic,
 * so it is unit tested with fake targets.
 */
class HoverResolver<T : Any>(
    var snapDeg: Float = 1.5f,
    var enlargeDeg: Float = 2.5f,
    var switchMs: Long = 80,
) {
    var current: T? = null
        private set
    private var challenger: T? = null
    private var challengerSince = -1L

    fun reset() { current = null; challenger = null; challengerSince = -1L }

    private fun ring(radiusDeg: Float, hitAt: (Float, Float) -> T?): List<T?> =
        (0 until 8).map { i ->
            val a = i * Math.PI / 4
            hitAt((cos(a) * radiusDeg).toFloat(), (sin(a) * radiusDeg).toFloat())
        }

    /** What the fingertip is on right now, without hysteresis. */
    fun candidate(hitAt: (Float, Float) -> T?): T? {
        hitAt(0f, 0f)?.let { return it }
        if (snapDeg <= 0f) return null
        val probes = ring(snapDeg, hitAt).filterNotNull()
        if (probes.isEmpty()) return null
        // Most probes = nearest/most overlapped target. Ties keep probe order (deterministic).
        return probes.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
    }

    fun update(nowMs: Long, hitAt: (Float, Float) -> T?): T? {
        val cand = candidate(hitAt)
        val cur = current
        if (cand == cur) { challenger = null; challengerSince = -1L; return cur }
        // Keep the current target while it is still within the enlarged area.
        val stillNear = cur != null && (cand == null || enlargeDeg > 0f) && ring(enlargeDeg, hitAt).any { it == cur }
        if (cur != null && stillNear) {
            if (cand == null) return cur
            if (cand != challenger) { challenger = cand; challengerSince = nowMs }
            if (nowMs - challengerSince < switchMs) return cur
        }
        current = cand
        challenger = null; challengerSince = -1L
        return cand
    }
}
