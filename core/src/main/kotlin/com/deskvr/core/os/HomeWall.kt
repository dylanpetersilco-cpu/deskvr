package com.deskvr.core.os

import com.deskvr.core.math.Quat
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.WorldRect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/** How a section's tiles are spread on the wall. Angles in degrees as seen from where you stand. */
data class WallSpec(
    val rows: Int, val colDeg: Float, val rowDeg: Float,
    /** Half the tile's own width and height. */
    val halfWDeg: Float, val halfHDeg: Float,
    /** Columns in comfortable view: fewer than this and the tiles are centred and don't scroll. */
    val viewCols: Int,
) {
    companion object {
        /** App icons, and folders and files. */
        val ICONS = WallSpec(rows = 3, colDeg = 10.5f, rowDeg = 11.5f, halfWDeg = 3.3f, halfHDeg = 3.3f, viewCols = 7)
        val FILES = WallSpec(rows = 3, colDeg = 12f, rowDeg = 11.5f, halfWDeg = 4.2f, halfHDeg = 4.2f, viewCols = 6)
        /** The open screens as live cards. */
        val CARDS = WallSpec(rows = 2, colDeg = 22f, rowDeg = 17f, halfWDeg = 9f, halfHDeg = 5.6f, viewCols = 3)
    }
}

/**
 * Home's curved wall of floating tiles (OS3, Dylan 22 Dec: "apps floating around you in 3D"). It stands still
 * in the world where you opened it; you flick it sideways and pinch a tile. Tiles fill top to bottom, then
 * sideways, each facing you, some a little nearer than others so the wall has depth. Pure logic, tested.
 */
class HomeWall {
    var spec: WallSpec = WallSpec.ICONS
        private set
    var count = 0
        private set
    /** Where you stood and faced when Home opened. */
    var origin: Vec3 = Vec3.ZERO
        private set
    var yaw = 0f
        private set

    /** Columns scrolled past the left edge (fractional while moving). */
    var scroll = 0f
        private set
    private var velocity = 0f
    private var target: Float? = null

    // A pinch on the wall
    var held = false
        private set
    private var grabYaw = 0f
    private var grabScroll = 0f
    private var lastYaw = 0f
    private var lastMs = 0L
    private var flicking = false
    private var pressMs = 0L

    val columns: Int get() = if (count == 0) 0 else ceil(count / spec.rows.toFloat()).toInt()
    val maxScroll: Float get() = (columns - spec.viewCols).coerceAtLeast(0).toFloat()
    val moving: Boolean get() = held || abs(velocity) > 0.01f || target != null

    fun place(origin: Vec3, yaw: Float) { this.origin = origin; this.yaw = yaw }

    /** New content. [reset] goes back to the start; otherwise the scroll is kept (the list only refreshed). */
    fun show(count: Int, spec: WallSpec, reset: Boolean) {
        this.count = count
        // What fits in one row stands in one row at eye level, not in a column at the top.
        this.spec = if (count <= spec.viewCols) spec.copy(rows = 1) else spec
        if (reset) { scroll = 0f; velocity = 0f; target = null; held = false }
        else scroll = scroll.coerceIn(0f, maxScroll)
    }

    /** Degrees right of straight ahead for column [col]. */
    private fun colDegrees(col: Float): Float {
        val shown = minOf(columns, spec.viewCols)
        return (col - scroll - (shown - 1) / 2f) * spec.colDeg
    }

    /** Where tile [i] floats. */
    fun tileRect(i: Int): WorldRect {
        val col = i / spec.rows; val row = i % spec.rows
        val y = yaw - Math.toRadians(colDegrees(col.toFloat()).toDouble()).toFloat()
        val p = Math.toRadians((CENTER_PITCH_DEG + ((spec.rows - 1) / 2f - row) * spec.rowDeg).toDouble()).toFloat()
        val dist = RADIUS_M - DEPTH_M[Math.floorMod(i * 5 + col, DEPTH_M.size)]
        val q = Quat.fromYaw(y)
        val out = q.rotate(Vec3(0f, sin(p), -cos(p)))
        val right = q.rotate(Vec3.RIGHT)
        val up = right.cross(out).normalized()
        val hw = dist * tan(Math.toRadians(spec.halfWDeg.toDouble())).toFloat()
        val hh = dist * tan(Math.toRadians(spec.halfHDeg.toDouble())).toFloat()
        return WorldRect(origin + out * dist, right, up, hw, hh)
    }

    /** 1 in front of you, fading to 0 at the wall's ends. */
    fun tileAlpha(i: Int): Float {
        val d = abs(colDegrees((i / spec.rows).toFloat()))
        return ((EDGE_DEG + FADE_DEG - d) / FADE_DEG).coerceIn(0f, 1f)
    }

    /** Tiles that can be seen at all, so only those are drawn and get pictures. */
    fun visible(): IntRange {
        if (count == 0) return IntRange.EMPTY
        val shown = minOf(columns, spec.viewCols)
        val reach = (EDGE_DEG + FADE_DEG) / spec.colDeg
        val mid = scroll + (shown - 1) / 2f
        val first = ceil(mid - reach).toInt().coerceAtLeast(0)
        val last = (mid + reach).toInt().coerceAtMost(columns - 1)
        if (last < first) return IntRange.EMPTY
        return first * spec.rows..minOf(count - 1, last * spec.rows + spec.rows - 1)
    }

    /** The tile under [ray] with its distance (gaps between tiles belong to the nearer one, for easy aiming), or null. */
    fun hit(ray: Ray): Pair<Int, Float>? {
        var best: Pair<Int, Float>? = null
        var bestOff = Float.MAX_VALUE
        for (i in visible()) {
            if (tileAlpha(i) < 0.5f) continue
            val r = tileRect(i)
            val h = r.intersect(ray, margin = r.halfWidth * AIM_MARGIN) ?: continue
            val off = abs(h.localX) / r.halfWidth + abs(h.localY) / r.halfHeight
            if (off < bestOff) { bestOff = off; best = i to h.t }
        }
        return best
    }

    /** True when [ray] points at the wall's band, tile or not: a pinch there flicks the wall. */
    fun onWall(ray: Ray): Boolean {
        val deg = Math.toDegrees(yawOf(ray).toDouble()).toFloat()
        val pitch = Math.toDegrees(kotlin.math.asin(ray.direction.y.coerceIn(-1f, 1f)).toDouble()).toFloat()
        val halfBand = spec.rows * spec.rowDeg / 2f
        return abs(deg) < EDGE_DEG && abs(pitch - CENTER_PITCH_DEG) < halfBand
    }

    /** Heading of [ray] from straight ahead, positive to the right, radians. */
    private fun yawOf(ray: Ray): Float {
        val d = Quat.fromYaw(-yaw).rotate(ray.direction)
        return kotlin.math.atan2(d.x, -d.z)
    }

    fun press(ray: Ray, nowMs: Long) {
        held = true; velocity = 0f; target = null; flicking = false; pressMs = nowMs
        grabYaw = yawOf(ray); lastYaw = grabYaw; grabScroll = scroll; lastMs = nowMs
    }

    /** The wall follows the pinching hand, stiffly past its ends. */
    fun drag(ray: Ray, nowMs: Long) {
        if (!held) return
        val y = yawOf(ray)
        // Until it clearly moves the wall stays put, so a tile doesn't slide away under a pinch.
        if (!flicking) {
            if (abs(Math.toDegrees((y - grabYaw).toDouble())) < TAP_DEG) return
            flicking = true; grabYaw = y; lastYaw = y; lastMs = nowMs
            return
        }
        val moved = Math.toDegrees((y - grabYaw).toDouble()).toFloat()
        val raw = grabScroll - moved / spec.colDeg
        scroll = when {
            raw < 0f -> raw * RUBBER
            raw > maxScroll -> maxScroll + (raw - maxScroll) * RUBBER
            else -> raw
        }
        val dt = (nowMs - lastMs) / 1000f
        if (dt > 0f) {
            val v = -Math.toDegrees((y - lastYaw).toDouble()).toFloat() / spec.colDeg / dt
            velocity += (v - velocity) * 0.4f
            lastYaw = y; lastMs = nowMs
        }
    }

    /**
     * A pinch held in place this long opens its tile without waiting for the fingers to part: Dylan's pinches
     * last seconds and drift, and a release that comes late or gets lost must not cost him the click.
     */
    fun heldLongEnough(nowMs: Long): Boolean = held && !flicking && nowMs - pressMs >= HOLD_MS

    /** Lets go. True when it was a pinch in place (open the tile), false when the wall was flicked. */
    fun release(): Boolean {
        if (!held) return false
        held = false
        velocity = if (flicking) velocity.coerceIn(-MAX_SPEED, MAX_SPEED) else 0f
        return !flicking
    }

    /** The arrow buttons: one view to the left (-1) or right (+1). */
    fun page(step: Int) {
        velocity = 0f
        target = ((target ?: scroll).roundToInt() + step * (spec.viewCols - 1).coerceAtLeast(1)).toFloat().coerceIn(0f, maxScroll)
    }

    /** Once a frame: glide on after a flick, spring back from the ends, come to rest on a whole column. */
    fun step(dt: Float, reduceMotion: Boolean = false) {
        if (held || count == 0) return
        val goal = target
        if (goal != null || reduceMotion) {
            val g = goal ?: scroll.roundToInt().toFloat().coerceIn(0f, maxScroll)
            scroll = if (reduceMotion) g else scroll + (g - scroll) * (1f - exp(-dt * 10f))
            if (abs(g - scroll) < 0.004f) { scroll = g; target = null; velocity = 0f }
            return
        }
        scroll += velocity * dt
        velocity *= exp(-dt * 2.6f)
        if (scroll < 0f || scroll > maxScroll) { target = scroll.coerceIn(0f, maxScroll); velocity = 0f }
        else if (abs(velocity) < 0.6f && scroll != scroll.roundToInt().toFloat()) target = scroll.roundToInt().toFloat().coerceIn(0f, maxScroll)
        else if (abs(velocity) < 0.6f) velocity = 0f
    }

    companion object {
        const val RADIUS_M = 1.3f
        const val CENTER_PITCH_DEG = 3f
        /** Tiles are solid to here on either side, then fade out. */
        const val EDGE_DEG = 52f
        const val FADE_DEG = 14f
        /** A pinch that moves the hand less than this opens the tile; Dylan's hand drifts while he holds a pinch. */
        const val TAP_DEG = 3f
        const val HOLD_MS = 350L
        private const val RUBBER = 0.3f
        private const val MAX_SPEED = 26f
        private const val AIM_MARGIN = 0.4f
        /** How much nearer than the wall a tile floats (a fixed, scattered pattern: real depth, nothing moving). */
        private val DEPTH_M = floatArrayOf(0f, 0.09f, 0.03f, 0.13f, 0.05f, 0.11f, 0.02f)
    }
}
