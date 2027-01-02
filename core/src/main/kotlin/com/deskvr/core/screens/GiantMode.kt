package com.deskvr.core.screens

import com.deskvr.core.math.Vec3
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * Giant mode (Dylan, 21 Dec): pinch the air with both hands and spread them, and every screen grows, up to
 * drive-in-cinema size out on the mountainside; squeeze them together and the screens shrink down to a phone
 * held in your palm. Quest-style "world scaling": the layout grows or shrinks around you, nothing is re-arranged.
 *
 * It is a VIEW of the layout, like cinema mode: no [ScreenState] changes, so saved layouts, scenes and sizes
 * stay exactly as they were, and squeezing back to normal (it snaps to 1x near 1x) gives back the same desk.
 *
 * A screen's size is multiplied by the scale and its distance by scale^[DISTANCE_POWER_UP] (growing) or
 * scale^[DISTANCE_POWER_DOWN] (shrinking). Size and distance grown together by the same amount would look the
 * same size (only further away), so distance grows more slowly than size and big really looks big: at the 16x
 * top end a 32-inch screen 1.2 m away is 11 m wide, 12.6 m away. Shrinking pulls screens in toward your
 * hands: at the 0.12x bottom a 32-inch screen is 8.5 cm wide (a phone), about half a metre away.
 */
class GiantMode {
    /** The scale the screens are drawn at (eased toward [target]). 1 = normal. */
    var scale = 1f
        private set
    /** Where the gesture (or a snap) wants the scale. */
    var target = 1f
        private set

    private var startSpread = 0f
    private var startScale = 1f
    /** True while both hands pinch the air and the spread is being followed. */
    var gesturing = false
        private set

    val active: Boolean get() = abs(scale - 1f) > 0.003f || abs(target - 1f) > 0.003f || gesturing

    /**
     * Per frame while both hands pinch empty air: [left] and [right] are where the pinches are (world).
     * Pass null for either when the two-hand air pinch is not (or no longer) held: the gesture ends.
     * Returns true on the frame the gesture starts.
     */
    fun update(left: Vec3?, right: Vec3?): Boolean {
        if (left == null || right == null) {
            if (gesturing) end()
            return false
        }
        val spread = left.distanceTo(right)
        if (!gesturing) {
            if (spread < MIN_SPREAD_M) return false
            gesturing = true
            startSpread = spread
            startScale = target
            return true
        }
        val ratio = (spread / startSpread).coerceIn(0.05f, 20f)
        target = (startScale * ratio.pow(GAIN)).coerceIn(MIN_SCALE, MAX_SCALE)
        return false
    }

    /** The hands let go: close to normal size snaps back to exactly normal. */
    private fun end() {
        gesturing = false
        if (abs(ln(target)) < ln(SNAP)) target = 1f
    }

    /** Straight back to normal (Recenter, or a layout change). */
    fun reset() { gesturing = false; target = 1f }

    /** Eases [scale] toward [target]; [reduceMotion] jumps straight there. */
    fun step(dtMs: Float, reduceMotion: Boolean) {
        if (reduceMotion) { scale = target; return }
        // Eased in log space so growing 1x->16x feels as smooth as 1x->2x.
        val k = 1f - exp(-dtMs / EASE_MS)
        scale = exp(ln(scale) + (ln(target) - ln(scale)) * k)
        if (abs(scale - target) < 0.0005f) scale = target
    }

    /** How much further away a screen is drawn at scale [s]. */
    fun distanceFactor(s: Float = scale): Float =
        if (s >= 1f) s.pow(DISTANCE_POWER_UP) else s.pow(DISTANCE_POWER_DOWN)

    /** [r] (a screen's own rectangle, around the seat at the world origin) as drawn at the current scale. */
    fun scaled(r: WorldRect): WorldRect {
        if (scale == 1f) return r
        var d = distanceFactor()
        // Never closer than [MIN_DISTANCE_M]: a tiny screen floats just past your hands, not inside your head.
        val dist = r.center.length()
        if (dist > 1e-4f && dist * d < MIN_DISTANCE_M) d = MIN_DISTANCE_M / dist
        return r.copy(center = r.center * d, halfWidth = r.halfWidth * scale, halfHeight = r.halfHeight * scale)
    }

    /** A short word for the toast ("6x", "half size"). */
    fun label(s: Float = target): String = when {
        abs(s - 1f) < 0.01f -> "normal size"
        s >= 1f -> "${"%.0f".format(s)}x"
        else -> "${"%.0f".format(s * 100f)}% size"
    }

    companion object {
        const val MIN_SCALE = 0.12f
        const val MAX_SCALE = 16f
        /** Hand spread doubled = screens 2^GAIN bigger: about 4.6x, so a comfortable spread reaches the top. */
        const val GAIN = 2.2f
        const val DISTANCE_POWER_UP = 0.85f
        const val DISTANCE_POWER_DOWN = 0.4f
        const val MIN_DISTANCE_M = 0.4f
        /** Hands closer than this when the pinches start aren't a spread (one hand's fingers touching the other). */
        const val MIN_SPREAD_M = 0.05f
        /** Within 15% of normal on release snaps to exactly normal. */
        const val SNAP = 1.15f
        const val EASE_MS = 90f
    }
}
