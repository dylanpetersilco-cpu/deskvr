package com.deskvr.core.hand

import kotlin.math.hypot

/**
 * Keeps each physical hand in the same slot from frame to frame.
 *
 * MediaPipe's left/right label sometimes flips for a frame or two (and after the rear-camera swap it
 * can be wrong for a while). If a grab followed the label, a held window would jump to the other hand.
 * So hands are matched to their slot by position continuity first, and the label only decides when
 * there is no recent history (a hand just appeared) or when it has disagreed consistently for
 * [relabelAfterMs] while the hand is not holding anything.
 */
class HandTrackAssigner(
    /** Max jump (fraction of image width) between frames for continuity to apply. */
    var maxJump: Float = 0.25f,
    /** History older than this is ignored (the hand left the view). */
    var historyMs: Long = 250,
    var relabelAfterMs: Long = 600,
) {
    private class Slot { var x = 0f; var y = 0f; var seenMs = -1L; var disagreeSince = -1L }
    private val slots = mapOf(Hand.LEFT to Slot(), Hand.RIGHT to Slot())

    /** One detection: palm centre in normalised upright image coords plus MediaPipe's (already swapped) label. */
    data class Detection(val x: Float, val y: Float, val label: Hand)

    /**
     * Returns the slot for each detection (same order). [locked] lists slots holding something;
     * those never change identity because of a label.
     */
    fun assign(dets: List<Detection>, nowMs: Long, locked: Set<Hand> = emptySet()): List<Hand> {
        fun recent(h: Hand) = slots.getValue(h).seenMs >= 0 && nowMs - slots.getValue(h).seenMs <= historyMs
        fun d(det: Detection, h: Hand): Float { val s = slots.getValue(h); return hypot(det.x - s.x, det.y - s.y) }

        val out: List<Hand> = when (dets.size) {
            0 -> emptyList()
            1 -> {
                val det = dets[0]
                val near = Hand.entries.filter { recent(it) && d(det, it) < maxJump }.minByOrNull { d(det, it) }
                if (near == null) listOf(det.label)
                else if (near == det.label || near in locked) listOf(near)
                else {
                    // Label disagrees with continuity: keep continuity until it has disagreed for a while.
                    val s = slots.getValue(near)
                    if (s.disagreeSince < 0) s.disagreeSince = nowMs
                    if (nowMs - s.disagreeSince >= relabelAfterMs && !recent(det.label)) {
                        s.disagreeSince = -1L
                        listOf(det.label)
                    } else listOf(near)
                }
            }
            else -> {
                val a = dets[0]; val b = dets[1]
                val haveHistory = recent(Hand.LEFT) && recent(Hand.RIGHT)
                if (haveHistory) {
                    val straight = d(a, Hand.LEFT) + d(b, Hand.RIGHT)
                    val swapped = d(a, Hand.RIGHT) + d(b, Hand.LEFT)
                    if (straight <= swapped) listOf(Hand.LEFT, Hand.RIGHT) else listOf(Hand.RIGHT, Hand.LEFT)
                } else if (a.label != b.label) {
                    listOf(a.label, b.label)
                } else {
                    // Same label twice: the one further left in the image is the left hand
                    // (rear camera, unmirrored, looking the same way as the user).
                    if (a.x <= b.x) listOf(Hand.LEFT, Hand.RIGHT) else listOf(Hand.RIGHT, Hand.LEFT)
                }
            }
        }
        for ((i, h) in out.withIndex()) {
            val s = slots.getValue(h)
            s.x = dets[i].x; s.y = dets[i].y; s.seenMs = nowMs
            if (dets[i].label == h) s.disagreeSince = -1L
        }
        return out
    }

    fun reset() = slots.values.forEach { it.seenMs = -1L; it.disagreeSince = -1L }
}
