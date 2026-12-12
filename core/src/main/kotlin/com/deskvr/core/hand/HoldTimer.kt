package com.deskvr.core.hand

/**
 * Times a held pose (e.g. the open palm that recenters).
 *
 * Hand tracking flickers: at ~27 results a second a held palm is often read as something else for a frame
 * or two. The old timer restarted on any such frame, so a 1.5 s hold almost never completed (Dylan, 11 Dec:
 * recenter "does not work"). Now a gap shorter than [graceMs] pauses the hold instead of restarting it.
 */
class HoldTimer(var holdMs: Long, var graceMs: Long = 400L) {
    private var start = -1L
    private var lastActiveMs = -1L
    private var fired = false

    /** @return progress 0..1; returns 1 exactly once per hold via [consumeFired]. */
    fun update(active: Boolean, timeMs: Long): Float {
        if (!active) {
            if (start >= 0 && timeMs - lastActiveMs <= graceMs) {
                return ((lastActiveMs - start).toFloat() / holdMs).coerceIn(0f, 1f)
            }
            start = -1L; lastActiveMs = -1L; fired = false
            return 0f
        }
        if (start < 0) start = timeMs
        lastActiveMs = timeMs
        return ((timeMs - start).toFloat() / holdMs).coerceIn(0f, 1f)
    }

    /** True once when the hold completes; must release before it can fire again. */
    fun consumeFired(progress: Float): Boolean {
        if (progress >= 1f && !fired) { fired = true; return true }
        return false
    }
}
