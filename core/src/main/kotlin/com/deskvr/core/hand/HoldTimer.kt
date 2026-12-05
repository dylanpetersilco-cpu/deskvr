package com.deskvr.core.hand

/** Progress timer for "hold X for N ms" gestures such as open-palm recenter. */
class HoldTimer(var holdMs: Long) {
    private var start = -1L
    private var fired = false

    /** @return progress 0..1; returns 1 exactly once per hold via [consumeFired]. */
    fun update(active: Boolean, timeMs: Long): Float {
        if (!active) { start = -1L; fired = false; return 0f }
        if (start < 0) start = timeMs
        val p = ((timeMs - start).toFloat() / holdMs).coerceIn(0f, 1f)
        return p
    }

    /** True once when the hold completes; must release before it can fire again. */
    fun consumeFired(progress: Float): Boolean {
        if (progress >= 1f && !fired) { fired = true; return true }
        return false
    }
}
