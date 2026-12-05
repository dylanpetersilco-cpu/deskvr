package com.deskvr.core.ui

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Axis-aligned rectangle in dp (x right, y down), used for panel layout and hit testing. */
data class Rect2(val x: Float, val y: Float, val w: Float, val h: Float) {
    val cx get() = x + w / 2f
    val cy get() = y + h / 2f
    val right get() = x + w
    val bottom get() = y + h
    fun contains(px: Float, py: Float, slop: Float = 0f) = px >= x - slop && px <= right + slop && py >= y - slop && py <= bottom + slop
    fun inset(d: Float) = Rect2(x + d, y + d, w - 2 * d, h - 2 * d)
    fun inflate(d: Float) = inset(-d)
    companion object { fun centered(cx: Float, cy: Float, w: Float, h: Float) = Rect2(cx - w / 2f, cy - h / 2f, w, h) }
}

/**
 * Converts design units to world units.
 * 1 dp is 1 mm on a surface 1 m away, so a panel at distance d uses d mm per dp: dp sizes are angular.
 */
object UiMetrics {
    const val MIN_SCALE = GlassTokens.Layout.uiScaleMin
    const val MAX_SCALE = GlassTokens.Layout.uiScaleMax

    fun clampScale(s: Float) = s.coerceIn(MIN_SCALE, MAX_SCALE)

    /** Metres per dp for a surface at [distanceM], including the user's UI scale. */
    fun metersPerDp(distanceM: Float, uiScale: Float = 1f) = 0.001f * distanceM * clampScale(uiScale)

    fun dpToMeters(dp: Float, distanceM: Float, uiScale: Float = 1f) = dp * metersPerDp(distanceM, uiScale)

    /** Angle in degrees subtended by [dp] (independent of distance). */
    fun dpToDegrees(dp: Float, uiScale: Float = 1f) = Math.toDegrees(2.0 * kotlin.math.atan(dp * clampScale(uiScale) * 0.0005)).toFloat()

    /**
     * A hit target's size after UI scaling, never smaller than the minimum target (48 dp) in final
     * angular terms. Returns the size to use in *unscaled* dp, so layouts stay simple.
     */
    fun clampTarget(dp: Float, uiScale: Float): Float {
        val s = clampScale(uiScale)
        val minUnscaled = GlassTokens.Size.targetMin / s
        return max(dp, minUnscaled)
    }

    /** Clamp a UI distance into the comfortable 0.8–1.2 m band. */
    fun clampDistance(d: Float) = d.coerceIn(GlassTokens.Layout.uiMinDistanceM, GlassTokens.Layout.uiMaxDistanceM)
}

/** Cubic-bezier easing like CSS cubic-bezier(x1, y1, x2, y2). */
class CubicBezier(private val x1: Float, private val y1: Float, private val x2: Float, private val y2: Float) {
    private fun bx(t: Float) = 3 * (1 - t) * (1 - t) * t * x1 + 3 * (1 - t) * t * t * x2 + t * t * t
    private fun by(t: Float) = 3 * (1 - t) * (1 - t) * t * y1 + 3 * (1 - t) * t * t * y2 + t * t * t
    private fun dbx(t: Float) = 3 * (1 - t) * (1 - t) * x1 + 6 * (1 - t) * t * (x2 - x1) + 3 * t * t * (1 - x2)

    fun ease(x: Float): Float {
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        var t = x
        repeat(8) {
            val err = bx(t) - x
            if (abs(err) < 1e-5f) return by(t)
            val d = dbx(t)
            if (abs(d) < 1e-6f) return@repeat
            t = (t - err / d).coerceIn(0f, 1f)
        }
        // Bisection fallback
        var lo = 0f; var hi = 1f; t = x
        repeat(24) { if (bx(t) < x) lo = t else hi = t; t = (lo + hi) / 2f }
        return by(t)
    }

    companion object {
        val STANDARD = GlassTokens.Motion.easing.let { CubicBezier(it[0], it[1], it[2], it[3]) }
    }
}

/**
 * One animated scalar. Moves toward [target] either with the standard ease over a duration, or as a
 * damped spring (for pop-ins). With reduce-motion, springs become eases (no overshoot).
 */
class AnimValue(initial: Float = 0f, var durationMs: Float = GlassTokens.Motion.baseMs, var spring: Boolean = false) {
    var value = initial; private set
    var target = initial; private set
    private var from = initial
    private var elapsed = 0f
    private var velocity = 0f

    fun set(t: Float) {
        if (t == target) return
        from = value; target = t; elapsed = 0f
    }

    fun snap(t: Float) { value = t; target = t; from = t; velocity = 0f; elapsed = durationMs }

    val settled get() = abs(value - target) < 1e-3f && abs(velocity) < 1e-3f

    fun step(dtMs: Float, reduceMotion: Boolean = false) {
        if (spring && !reduceMotion) {
            val k = GlassTokens.Motion.springStiffness
            val zeta = GlassTokens.Motion.springDampingRatio
            val c = 2f * zeta * sqrt(k)
            // Semi-implicit Euler in small sub-steps for stability.
            var remaining = dtMs / 1000f
            while (remaining > 0f) {
                val h = min(remaining, 1f / 240f)
                val a = -k * (value - target) - c * velocity
                velocity += a * h
                value += velocity * h
                remaining -= h
            }
            if (abs(value - target) < 1e-4f && abs(velocity) < 1e-3f) { value = target; velocity = 0f }
        } else {
            velocity = 0f
            val dur = if (reduceMotion) min(durationMs, GlassTokens.Motion.fastMs) else durationMs
            elapsed = min(elapsed + dtMs, dur)
            val p = if (dur <= 0f) 1f else elapsed / dur
            value = from + (target - from) * CubicBezier.STANDARD.ease(p)
        }
    }
}

/** Exponential smoothing helper (frame-rate independent). */
fun approach(current: Float, target: Float, rateHz: Float, dtSec: Float): Float =
    current + (target - current) * (1f - exp(-rateHz * dtSec))

/** Hover/press visuals derived from animation progress, shared by every control. */
data class ControlVisual(val scale: Float, val liftMm: Float, val brightness: Float) {
    companion object {
        /** [hover] and [press] are 0..1 animation progress. */
        fun of(hover: Float, press: Float, reduceMotion: Boolean): ControlVisual {
            val m = GlassTokens.Motion
            val bright = 1f + m.hoverBrighten * hover - (1f - m.pressDim) * press
            if (reduceMotion) return ControlVisual(1f, 0f, bright)
            val scale = 1f + (m.hoverScale - 1f) * hover - (1f - m.pressScale) * press
            val lift = m.hoverLiftMm * hover - (m.hoverLiftMm + m.pressDepthMm) * press
            return ControlVisual(scale, lift, bright)
        }
    }
}
