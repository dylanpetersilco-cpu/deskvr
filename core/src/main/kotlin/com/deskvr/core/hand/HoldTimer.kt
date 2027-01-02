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

    /**
     * The action already happened another way (both palms recentered): don't fire again for this hold.
     * Progress still shows until the hand lets go.
     */
    fun suppressUntilRelease() { if (start >= 0) fired = true }
}

/**
 * Quick recenter: BOTH open palms facing you for [holdMs] (half a second) recenters, a third of the
 * one-palm hold. Two open palms toward your face at once almost never happens by accident, so it can
 * be much quicker, and with two hands one flickering reading no longer restarts it (each hand keeps the
 * one-palm grace, and this hold has its own). No pinch is involved, so clicking is unaffected.
 */
class TwoPalmRecenter(holdMs: Long = DEFAULT_HOLD_MS) {
    private val timer = HoldTimer(holdMs)
    /** 0..1 progress of the two-palm hold (drawn on both palm rings). */
    var progress = 0f
        private set

    /** Per hand-tracking result. Returns true once when the hold completes. */
    fun update(leftPalmOpen: Boolean, rightPalmOpen: Boolean, timeMs: Long): Boolean {
        progress = timer.update(leftPalmOpen && rightPalmOpen, timeMs)
        return timer.consumeFired(progress)
    }

    companion object { const val DEFAULT_HOLD_MS = 500L }
}
