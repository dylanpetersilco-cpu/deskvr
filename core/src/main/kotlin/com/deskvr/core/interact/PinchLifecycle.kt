package com.deskvr.core.interact

import com.deskvr.core.hand.HandGesture

/**
 * When a pinch starts and ends, per hand, from the debounced gesture stream; shared by the headset so the
 * rules can be tested end to end (classifier -> this -> [PinchTouch] -> click).
 *
 * - PINCH appears: [Action.BEGIN].
 * - PINCH ends: [Action.END] (released: a click, scroll end, ...), except a pinch that becomes a FIST within
 *   [formingMs] of starting, which was a fist forming (the thumb passes the index on the way): [Action.CANCEL].
 * - After a real pinch ends, no window grab may start for [curlNoGrabMs]: a pinch tightening into a fist is the
 *   click hand curling, not a grab (12 Dec: two of Dylan's YouTube pinches moved the window instead).
 */
class PinchLifecycle(var formingMs: Long = 150L, var curlNoGrabMs: Long = 700L) {
    enum class Action { NONE, BEGIN, END, CANCEL }

    var pinching = false
        private set
    var startMs = 0L
        private set
    private var endedMs = Long.MIN_VALUE / 2

    /** Feed every hand result. [touching] = the pinch that is ending had hit something. */
    fun onGesture(g: HandGesture, nowMs: Long, touching: Boolean = true): Action {
        val now = g == HandGesture.PINCH
        val a = when {
            now && !pinching -> { startMs = nowMs; Action.BEGIN }
            !now && pinching -> {
                val forming = g == HandGesture.FIST && nowMs - startMs < formingMs
                if (!forming && touching) endedMs = nowMs
                if (forming) Action.CANCEL else Action.END
            }
            else -> Action.NONE
        }
        pinching = now
        return a
    }

    /** True while a window grab must not start for this hand. */
    fun blocksGrab(nowMs: Long, touchActive: Boolean, holdingWindow: Boolean): Boolean =
        !holdingWindow && (touchActive || nowMs - endedMs < curlNoGrabMs)

    fun reset() { pinching = false }
}
