package com.deskvr.core.interact

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.math.Vec3

/** A touch point on a target, in the target's own 0..1 coordinates (u right, v down). */
data class TouchPoint(val u: Float, val v: Float)

/** What one pinch did, emitted as it happens. */
sealed class TouchEvent {
    /** Pinch closed over a spot (show the ripple; touch screens get "finger down"). */
    data class Down(val at: TouchPoint) : TouchEvent()
    /** Quick pinch-and-release without moving: a click/tap at the spot where the pinch started. */
    data class Click(val at: TouchPoint) : TouchEvent()
    /** Pinch held still for the long-press time. */
    data class LongPress(val at: TouchPoint) : TouchEvent()
    /** Pinch moved past the slop: scroll / drag starts (from the press point). */
    data class DragStart(val from: TouchPoint, val afterLongPress: Boolean) : TouchEvent()
    data class DragMove(val at: TouchPoint) : TouchEvent()
    data class DragEnd(val at: TouchPoint) : TouchEvent()
    /** Released too slowly for a click and too early for a long press, or interrupted: nothing happens. */
    object Cancel : TouchEvent() { override fun toString() = "Cancel" }
    /** Released after a long press without moving. */
    data class LongPressEnd(val at: TouchPoint) : TouchEvent()
}

/**
 * Pinch-to-touch for content, keys, buttons and sliders.
 *  - pinch + release within [GestureConfig.clickMaxMs] and without moving -> [TouchEvent.Click]
 *  - pinch held still for [GestureConfig.longPressMs] -> [TouchEvent.LongPress]
 *  - pinch + move more than [GestureConfig.dragSlopDeg] -> DragStart/DragMove/DragEnd (scroll or drag)
 *  - released between the click limit and the long press -> [TouchEvent.Cancel] (a hesitant pinch
 *    never clicks by accident)
 * The press position is frozen at the moment the pinch closes: closing the fingers moves the
 * fingertip a little, and that must not move the click.
 */
class PinchTouch(var config: GestureConfig = GestureConfig()) {
    private companion object {
        const val SETTLE_MS = 200L
        /** Inside the settle window only a big sweep (a deliberate fast scroll) counts as a drag. */
        const val SETTLE_SLOP_FACTOR = 2.5f
        /** While pressed, the drag reference slowly follows the hand (seconds), so a slow drift over a long hold isn't a scroll. */
        const val DRIFT_FOLLOW_S = 0.8f
    }
    private var lastMoveMs = 0L
    enum class State { IDLE, PRESSED, LONG, DRAGGING }

    var state = State.IDLE
        private set
    private var startMs = 0L
    private var startDir: Vec3 = Vec3.FORWARD
    var startPoint = TouchPoint(0f, 0f)
        private set
    private var afterLong = false
    private var settled = false

    fun press(at: TouchPoint, dir: Vec3, nowMs: Long): TouchEvent {
        state = State.PRESSED; startMs = nowMs; lastMoveMs = nowMs; startDir = dir.normalized(); startPoint = at; afterLong = false; settled = false
        return TouchEvent.Down(at)
    }

    /** Per frame while pinched. Returns at most one event. */
    fun move(at: TouchPoint, dir: Vec3, nowMs: Long): TouchEvent? {
        // While the fingers close (the settle window) the ray itself moves: on 12 Dec 19 of 23 pinches became
        // drags 170-220 ms after the press, the moment the settle window ended (laptop log). So the drag is
        // measured from where the ray came to rest when the settle window ends, not from where it was at the press.
        if (!settled && (state == State.PRESSED || state == State.LONG) && nowMs - startMs >= SETTLE_MS) {
            settled = true
            startDir = dir.normalized(); lastMoveMs = nowMs
        }
        val movedDeg = Math.toDegrees(GrabMotion.angleBetween(dir, startDir).toDouble()).toFloat()
        // Dylan holds a pinch for 1-8 s (12 Dec goggles log); over that time the hand drifts past any slop and
        // the click became a scroll. A drag is a deliberate, quick move: the reference follows slow drift.
        if (state == State.PRESSED || state == State.LONG) {
            val dt = ((nowMs - lastMoveMs) / 1000f).coerceIn(0f, 0.2f)
            val a = (dt / DRIFT_FOLLOW_S).coerceIn(0f, 1f)
            startDir = (startDir + (dir.normalized() - startDir) * a).normalized()
        }
        lastMoveMs = nowMs
        return when (state) {
            State.IDLE -> null
            State.PRESSED, State.LONG -> when {
                // Closing a pinch moves the fingertip itself: in its first moments a pinch needs twice the
                // slop to become a drag, so a click on a video or a text box stays a click.
                movedDeg > (if (!settled) config.dragSlopDeg * SETTLE_SLOP_FACTOR else config.dragSlopDeg) -> {
                    afterLong = state == State.LONG
                    state = State.DRAGGING
                    TouchEvent.DragStart(startPoint, afterLong)
                }
                state == State.PRESSED && nowMs - startMs >= config.longPressMs -> { state = State.LONG; TouchEvent.LongPress(startPoint) }
                else -> null
            }
            State.DRAGGING -> TouchEvent.DragMove(at)
        }
    }

    fun release(at: TouchPoint, nowMs: Long): TouchEvent {
        val ev = when (state) {
            State.IDLE -> TouchEvent.Cancel
            // Any pinch that didn't move or turn into a long press is a click, however slowly it was let go (a
            // slow pinch between clickMaxMs and longPressMs used to be thrown away: "pinch to click" failing).
            State.PRESSED -> TouchEvent.Click(startPoint)
            // A long, still pinch is a click too: Dylan's pinches were all held 1-8 s, so none ever clicked
            // (12 Dec goggles log). There is no right-click by holding (a headset has none either).
            State.LONG -> TouchEvent.Click(startPoint)
            State.DRAGGING -> TouchEvent.DragEnd(at)
        }
        state = State.IDLE
        return ev
    }

    /** Hand lost or the pinch turned into a fist: abandon without clicking. */
    fun cancel(): TouchEvent? = if (state == State.IDLE) null else { state = State.IDLE; TouchEvent.Cancel }

    val active: Boolean get() = state != State.IDLE
}
