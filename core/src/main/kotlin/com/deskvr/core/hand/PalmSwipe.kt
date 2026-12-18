package com.deskvr.core.hand

import kotlin.math.abs

/**
 * The scene gesture (18 Dec): open palm facing you, swipe it sideways to go to the next scene (to your
 * right) or the previous one (to your left), the way you'd flick through cards.
 *
 * Why this pose: the palm toward your face is already the "system" hand (hold it still to recenter), so
 * it is never a pinch, a fist or the two-finger scroll, and those paths stay untouched. Holding still
 * recenters; moving fast sideways switches scenes; the two can't be confused because a swipe needs
 * [minTravelM] of sideways travel inside [windowMs], and a recenter needs the hand still for 1.5 s.
 *
 * Positions are head-relative metres (x to your right, y up), so turning your head doesn't swipe.
 */
class PalmSwipe(
    val minTravelM: Float = 0.20f,
    val windowMs: Long = 450L,
    /** Sideways travel must be at least this many times the vertical travel (a wave up isn't a swipe). */
    val straightness: Float = 1.8f,
    val cooldownMs: Long = 900L,
    /** A fast-moving hand blurs: one or two results not read as a palm don't break the swipe. */
    val graceMs: Long = 160L,
) {
    private data class Sample(val x: Float, val y: Float, val t: Long)
    private val samples = ArrayDeque<Sample>()
    private var coolUntil = 0L
    private var lastOpenMs = Long.MIN_VALUE

    /** Feeds one hand result. Returns +1 (swiped right), -1 (swiped left) or 0. */
    fun update(palmOpen: Boolean, x: Float, y: Float, timeMs: Long): Int {
        if (!x.isFinite() || !y.isFinite()) { samples.clear(); return 0 }
        if (!palmOpen) {
            if (lastOpenMs == Long.MIN_VALUE || timeMs - lastOpenMs > graceMs) samples.clear()
            return 0
        }
        lastOpenMs = timeMs
        samples.addLast(Sample(x, y, timeMs))
        while (samples.isNotEmpty() && timeMs - samples.first().t > windowMs) samples.removeFirst()
        if (timeMs < coolUntil || samples.size < 3) return 0
        val first = samples.first()
        val dx = x - first.x
        // Vertical spread over the whole window, not just end to end, so a curved wave doesn't count.
        val dy = samples.maxOf { it.y } - samples.minOf { it.y }
        if (abs(dx) < minTravelM || abs(dx) < straightness * dy) return 0
        coolUntil = timeMs + cooldownMs
        samples.clear()
        return if (dx > 0) 1 else -1
    }

    fun reset() { samples.clear() }
}
