package com.deskvr.core.interact

import kotlin.math.abs
import kotlin.math.max

/**
 * Two-finger scroll (Dylan, 17 Dec; DECISIONS 129): index and middle finger out and held together, pointed
 * at a screen, then moved. Up/down and sideways, and the page keeps gliding after a flick, exactly like a
 * pinch-drag scroll but with no click, ever: the two-finger pose can never press anything.
 *
 * Direction, as Dylan asked: fingers UP scrolls the page DOWN, fingers DOWN scrolls UP (and sideways the
 * same way: fingers right moves you left). That is the content following your fingers, like a phone screen.
 * [reversed] flips both axes (setting "Two-finger scroll: reverse direction").
 *
 * Works on every screen through the screen's own drag handling: it produces a virtual finger
 * (DragStart / DragMove / DragEnd) at start + [gain] x (hand movement), mirrored when [reversed]. PC screens
 * turn that into wheel notches (with their own flick glide), web pages and DeX apps into a real touch drag
 * (their own native fling).
 *
 * Coordinates are the screen's 0..1 panel coordinates (u right, v down).
 */
class TwoFingerScroll(
    /** Hand movement (fraction of the screen) before the page starts moving: a held hand's jitter doesn't scroll. */
    var slop: Float = 0.012f,
    var reversed: Boolean = false,
    /** Page movement per hand movement. 1.5: a comfortable wrist movement scrolls a good distance. */
    var gain: Float = 1.5f,
) {
    var active = false
        private set
    /** The page is moving (slop passed). */
    var started = false
        private set
    private var startU = 0f
    private var startV = 0f
    private var lastU = 0f
    private var lastV = 0f

    /** The two-finger pose formed over a screen at (u, v). Nothing is sent yet. */
    fun begin(u: Float, v: Float) {
        active = true; started = false
        startU = u; startV = v; lastU = u; lastV = v
    }

    /** Where the fingers point now. Returns the events to send to the screen (none, or DragStart + DragMove, or a DragMove). */
    fun move(u: Float, v: Float): List<TouchEvent> {
        if (!active) return emptyList()
        val du = u - startU; val dv = v - startV
        val out = ArrayList<TouchEvent>(2)
        if (!started) {
            if (max(abs(du), abs(dv)) < slop) return out
            started = true
            out += TouchEvent.DragStart(TouchPoint(startU, startV), afterLongPress = false)
        }
        val k = if (reversed) -gain else gain
        lastU = startU + du * k; lastV = startV + dv * k
        out += TouchEvent.DragMove(TouchPoint(lastU, lastV))
        return out
    }

    /** The fingers came apart (or the pose ended): let go, so a page still moving keeps gliding. */
    fun end(): TouchEvent? {
        if (!active) return null
        active = false
        if (!started) return null
        started = false
        return TouchEvent.DragEnd(TouchPoint(lastU, lastV))
    }

    /** The hand was lost: stop without a glide. */
    fun cancel(): TouchEvent? {
        if (!active) return null
        active = false
        if (!started) return null
        started = false
        return TouchEvent.Cancel
    }
}
