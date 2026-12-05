package com.deskvr.core.hand

import com.deskvr.core.config.GestureConfig

enum class WebPoseEvent { NONE, TRIGGERED, RELEASED }

/**
 * Temporal logic for the web pose:
 *  - must match continuously for webPoseHoldMs to trigger,
 *  - drops only after webPoseDropMs of continuous mismatch,
 *  - needs webPoseRearmMs of continuous release before it can trigger again.
 * "suppressed" (e.g. pinching or dragging) counts as a mismatch.
 */
class WebPoseTracker(var config: GestureConfig = GestureConfig()) {
    enum class State { IDLE, ARMING, ACTIVE, REARM }

    var state = State.IDLE
        private set
    private var since = 0L
    private var mismatchSince = -1L

    val isActive get() = state == State.ACTIVE

    fun reset() { state = State.IDLE; mismatchSince = -1L }

    fun update(matches: Boolean, suppressed: Boolean, timeMs: Long): WebPoseEvent {
        val m = matches && !suppressed
        when (state) {
            State.IDLE -> if (m) { state = State.ARMING; since = timeMs; return checkArm(timeMs) }
            State.ARMING -> {
                if (!m) { state = State.IDLE; return WebPoseEvent.NONE }
                return checkArm(timeMs)
            }
            State.ACTIVE -> {
                if (m) { mismatchSince = -1L; return WebPoseEvent.NONE }
                if (mismatchSince < 0) mismatchSince = timeMs
                if (timeMs - mismatchSince >= config.webPoseDropMs) {
                    state = State.REARM
                    since = mismatchSince
                    mismatchSince = -1L
                    return WebPoseEvent.RELEASED
                }
            }
            State.REARM -> {
                if (m) { since = timeMs; return WebPoseEvent.NONE }
                if (timeMs - since >= config.webPoseRearmMs) state = State.IDLE
            }
        }
        return WebPoseEvent.NONE
    }

    private fun checkArm(timeMs: Long): WebPoseEvent {
        if (timeMs - since >= config.webPoseHoldMs) {
            state = State.ACTIVE
            mismatchSince = -1L
            return WebPoseEvent.TRIGGERED
        }
        return WebPoseEvent.NONE
    }

    /** Hand disappeared: treated as continuous mismatch. */
    fun handLost(timeMs: Long): WebPoseEvent = update(false, false, timeMs)
}
