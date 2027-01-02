package com.deskvr.core.interact

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot

/**
 * Fling scrolling ("flick to keep scrolling"), the way a headset browser and every phone scroll: drag
 * a page and let go while still moving, and it keeps gliding, slowing down on its own. A new pinch
 * stops it. Web pages and DeX apps already do this themselves (they get real finger timing); this is
 * for PC screens, whose scrolling is mouse-wheel notches.
 *
 * Units are the screen's own 0..1 panel coordinates (u right, v down), so the result goes straight
 * into the same scroll path a drag uses.
 *
 * Velocity at release is a least-squares slope over the last [windowMs] of samples (a single last
 * step is far too noisy at ~30 hand results a second). Decay is exponential with [timeConstantS],
 * close to Android's OverScroller feel: a fast flick travels about v * timeConstant.
 */
class KineticScroll(
    /** Slowest release speed (panel heights per second) that starts a fling: slower is a deliberate stop. */
    var minStartSpeed: Float = 0.6f,
    /** Fastest fling, so one wild flick can't throw a document to its end. */
    var maxSpeed: Float = 6f,
    var timeConstantS: Float = 0.45f,
    /** The fling ends below this speed (panel heights per second). */
    var stopSpeed: Float = 0.05f,
    val windowMs: Long = 120L,
) {
    private val ts = LongArray(CAP)
    private val us = FloatArray(CAP)
    private val vs = FloatArray(CAP)
    private var count = 0
    private var head = 0

    var velU = 0f
        private set
    var velV = 0f
        private set
    val flinging: Boolean get() = velU != 0f || velV != 0f
    private var lastTickMs = 0L

    /** Drag in progress: forget any fling and old samples. */
    fun begin(u: Float, v: Float, nowMs: Long) {
        stop(); count = 0; head = 0; add(u, v, nowMs)
    }

    /** One drag position (call for every move of the drag). */
    fun add(u: Float, v: Float, nowMs: Long) {
        ts[head] = nowMs; us[head] = u; vs[head] = v
        head = (head + 1) % CAP
        if (count < CAP) count++
    }

    /**
     * Drag let go at [nowMs]. Starts a fling if the hand was still moving fast enough; returns true when
     * it did. A hand that stopped before letting go (no samples in the last [windowMs]) doesn't fling.
     */
    fun release(nowMs: Long): Boolean {
        val n = recent(nowMs)
        if (n < 3) { stop(); return false }
        var su = slope(n, us); var sv = slope(n, vs)
        val speed = hypot(su, sv)
        if (speed < minStartSpeed) { stop(); return false }
        if (speed > maxSpeed) { su *= maxSpeed / speed; sv *= maxSpeed / speed }
        velU = su; velV = sv; lastTickMs = nowMs
        return true
    }

    fun stop() { velU = 0f; velV = 0f }

    /** Per frame while flinging: how far (du, dv) the page moves since the last call. Zero when idle. */
    fun step(nowMs: Long): Pair<Float, Float> {
        if (!flinging) return ZERO
        val dt = ((nowMs - lastTickMs) / 1000f).coerceIn(0f, 0.1f)
        lastTickMs = nowMs
        if (dt <= 0f) return ZERO
        // Exact distance under exponential decay over dt: v * tc * (1 - e^(-dt/tc)).
        val k = exp(-dt / timeConstantS)
        val f = timeConstantS * (1f - k)
        val du = velU * f; val dv = velV * f
        velU *= k; velV *= k
        if (hypot(velU, velV) < stopSpeed) stop()
        return du to dv
    }

    /** Samples inside the window before [nowMs], newest last, copied to the front of the scratch arrays. */
    private fun recent(nowMs: Long): Int {
        var n = 0
        for (i in 0 until count) {
            val idx = (head - count + i + CAP) % CAP
            if (nowMs - ts[idx] <= windowMs) { st[n] = (ts[idx] - nowMs).toFloat() / 1000f; su[n] = us[idx]; sv[n] = vs[idx]; n++ }
        }
        return n
    }

    private val st = FloatArray(CAP)
    private val su = FloatArray(CAP)
    private val sv = FloatArray(CAP)

    private fun slope(n: Int, which: FloatArray): Float {
        val y = if (which === us) su else sv
        var mt = 0f; var my = 0f
        for (i in 0 until n) { mt += st[i]; my += y[i] }
        mt /= n; my /= n
        var num = 0f; var den = 0f
        for (i in 0 until n) { val dt = st[i] - mt; num += dt * (y[i] - my); den += dt * dt }
        return if (abs(den) < 1e-9f) 0f else num / den
    }

    private companion object {
        const val CAP = 32
        val ZERO = 0f to 0f
    }
}
