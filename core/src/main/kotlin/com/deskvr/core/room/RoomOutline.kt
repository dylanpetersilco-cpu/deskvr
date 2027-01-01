package com.deskvr.core.room

import com.deskvr.core.math.Vec3
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Your room, rebuilt (Dylan, 21 Dec): the phone's view of your real room drawn as a glowing wireframe inside
 * the virtual places, so in orbit or on the mountain your real desk, walls and chair are still there in neon
 * outline and you don't knock your drink over.
 *
 * Two sources from ARCore, both in ARCore's own world coordinates (fixed to the room, so a recenter never moves
 * them; the app turns them into DeskVR's world when it draws):
 * - Flat surfaces it has found ([Surface]): the floor, desk tops and walls, as outlines with a grid inside.
 * - Depth points ([addPoints]): everything that isn't flat, such as a chair or a monitor, kept as 8 cm boxes
 *   ([VOXEL_M]) that have been seen at least [MIN_HITS] times, drawn as wire boxes.
 *
 * Plain Kotlin (no Android), so the sorting and the line building are unit-tested.
 */
class RoomOutline {
    enum class Kind { FLOOR, TABLE, WALL, CEILING, OBJECT }

    /** A flat surface ARCore found: its outline (convex, world points, in order) and its normal. */
    class Surface(val id: Int, val outline: List<Vec3>, val normal: Vec3, val horizontal: Boolean)

    private class Voxel(var hits: Int, var lastMs: Long)

    private val voxels = HashMap<Long, Voxel>()
    private var surfaces: List<Surface> = emptyList()
    /** Bumped whenever what's drawn changes, so the app re-uploads its lines only then. */
    var version = 0
        private set
    private var dirtyVoxels = false

    val surfaceCount: Int get() = surfaces.size
    val solidVoxelCount: Int get() = voxels.values.count { it.hits >= MIN_HITS }

    fun setSurfaces(list: List<Surface>) {
        surfaces = list.filter { it.outline.size >= 3 }
        version++
    }

    /**
     * Depth points (ARCore world, metres) seen at [nowMs] from [eye]. Points beyond [MAX_RANGE_M] are ignored, and so
     * are points nearer than [MIN_RANGE_M]: that is your own hands, arms and lap, which are in front of the camera
     * all the time while you gesture and used to pile up into a cloud of boxes right where the dock and screens are
     * (31 Dec recording, DECISIONS 144). Every point also clears the boxes its ray passed through on the way
     * ([carve]): if the camera sees the wall through a spot, nothing is standing there any more, so a hand, a person
     * walking by or a chair that moved leaves no ghost behind.
     */
    fun addPoints(points: List<Vec3>, eye: Vec3, nowMs: Long) {
        for (p in points) {
            val dist = p.distanceTo(eye)
            if (dist > MAX_RANGE_M || dist < MIN_RANGE_M || !dist.isFinite()) continue
            carve(eye, p, dist)
            val k = key(p)
            val v = voxels.getOrPut(k) { Voxel(0, nowMs) }
            val was = v.hits
            v.hits = min(v.hits + 1, MAX_HITS)
            v.lastMs = nowMs
            if (was < MIN_HITS && v.hits >= MIN_HITS) dirtyVoxels = true
        }
        if (voxels.size > MAX_VOXELS) {
            // Forget the oldest (the room, not the past: a chair that moved stops leaving a ghost behind forever).
            val old = voxels.entries.sortedBy { it.value.lastMs }.take(voxels.size - MAX_VOXELS * 9 / 10)
            for (e in old) voxels.remove(e.key)
            dirtyVoxels = true
        }
        if (dirtyVoxels) { dirtyVoxels = false; version++ }
    }

    /** Seen straight through: boxes on the ray from [eye] to just short of [p] lose [CARVE_HITS] sightings. */
    private fun carve(eye: Vec3, p: Vec3, dist: Float) {
        val dir = (p - eye) / dist
        val end = dist - VOXEL_M * 1.5f
        var t = MIN_RANGE_M * 0.5f
        var last = Long.MIN_VALUE
        while (t < end) {
            val k = key(eye + dir * t)
            if (k != last) {
                last = k
                val v = voxels[k]
                if (v != null) {
                    val was = v.hits
                    v.hits -= CARVE_HITS
                    if (v.hits <= 0) voxels.remove(k)
                    if (was >= MIN_HITS && v.hits < MIN_HITS) dirtyVoxels = true
                }
            }
            t += VOXEL_M * 0.5f
        }
    }

    fun clear() { voxels.clear(); surfaces = emptyList(); version++ }

    /** The floor's height: the lowest big horizontal surface facing up, or null before one is found. */
    fun floorY(): Float? = surfaces.filter { it.horizontal && it.normal.y > 0.5f }
        .filter { area(it) > 0.25f }.minOfOrNull { s -> s.outline.map { it.y }.average().toFloat() }

    fun kindOf(s: Surface, floor: Float?): Kind {
        if (!s.horizontal) return Kind.WALL
        val y = s.outline.map { it.y }.average().toFloat()
        if (s.normal.y < -0.5f) return Kind.CEILING
        return if (floor == null || y - floor < 0.15f) Kind.FLOOR else Kind.TABLE
    }

    /**
     * Line segments to draw, two points per segment, sorted by kind. Surfaces: their outline and a grid every
     * [GRID_M] inside. Objects: the edges of each solid box (shared edges once), leaving out boxes that are part
     * of a surface already drawn (the floor, a wall, a desk top).
     */
    fun lines(): Map<Kind, List<Vec3>> {
        val out = HashMap<Kind, MutableList<Vec3>>()
        val floor = floorY()
        for (s in surfaces) {
            val list = out.getOrPut(kindOf(s, floor)) { ArrayList() }
            val o = s.outline
            for (i in o.indices) { list += o[i]; list += o[(i + 1) % o.size] }
            gridInside(s, list)
        }
        val objects = out.getOrPut(Kind.OBJECT) { ArrayList() }
        val edges = HashSet<Long>()
        for ((k, v) in voxels) {
            if (v.hits < MIN_HITS) continue
            val ix = unpackX(k); val iy = unpackY(k); val iz = unpackZ(k)
            val c = Vec3((ix + 0.5f) * VOXEL_M, (iy + 0.5f) * VOXEL_M, (iz + 0.5f) * VOXEL_M)
            if (floor != null && c.y < floor + VOXEL_M) continue
            if (surfaces.any { onSurface(c, it) }) continue
            boxEdges(ix, iy, iz, edges, objects)
        }
        return out
    }

    /** A point within one box of a surface's plane, inside its outline. */
    private fun onSurface(p: Vec3, s: Surface): Boolean {
        val o = s.outline
        if (abs((p - o[0]).dot(s.normal)) > VOXEL_M) return false
        return insideConvex(p, o, s.normal)
    }

    private fun gridInside(s: Surface, out: MutableList<Vec3>) {
        // Two directions in the surface's plane: for floors and desks the room's own x and z, for walls
        // across and up, so grid lines line up between neighbouring surfaces.
        val n = s.normal.normalized()
        val a = if (s.horizontal) Vec3(1f, 0f, 0f) else Vec3.UP.cross(n).normalized()
        val b = n.cross(a).normalized()
        val o = s.outline
        val origin = o[0]
        var minA = Float.MAX_VALUE; var maxA = -Float.MAX_VALUE; var minB = Float.MAX_VALUE; var maxB = -Float.MAX_VALUE
        for (p in o) {
            val pa = (p - origin).dot(a); val pb = (p - origin).dot(b)
            minA = min(minA, pa); maxA = max(maxA, pa); minB = min(minB, pb); maxB = max(maxB, pb)
        }
        val base = origin + n * 0f
        // Absolute grid (multiples of GRID_M along each direction) so it doesn't slide as the outline grows.
        val offA = origin.dot(a); val offB = origin.dot(b)
        var g = floor((offA + minA) / GRID_M) * GRID_M + GRID_M
        while (g < offA + maxA && out.size < MAX_GRID_POINTS) {
            val la = g - offA
            clipLine(base + a * la + b * minB, base + a * la + b * maxB, o, n)?.let { out += it.first; out += it.second }
            g += GRID_M
        }
        g = floor((offB + minB) / GRID_M) * GRID_M + GRID_M
        while (g < offB + maxB && out.size < MAX_GRID_POINTS) {
            val lb = g - offB
            clipLine(base + b * lb + a * minA, base + b * lb + a * maxA, o, n)?.let { out += it.first; out += it.second }
            g += GRID_M
        }
    }

    private fun boxEdges(ix: Int, iy: Int, iz: Int, seen: HashSet<Long>, out: MutableList<Vec3>) {
        // 12 edges as (corner offset, axis): each edge is keyed by its lower corner and axis so a shared edge is drawn once.
        for (axis in 0..2) for (u in 0..1) for (v in 0..1) {
            val (dx, dy, dz) = when (axis) { 0 -> Triple(0, u, v); 1 -> Triple(u, 0, v); else -> Triple(u, v, 0) }
            val cx = ix + dx; val cy = iy + dy; val cz = iz + dz
            val ek = pack(cx, cy, cz) * 3 + axis
            if (!seen.add(ek)) continue
            val p0 = Vec3(cx * VOXEL_M, cy * VOXEL_M, cz * VOXEL_M)
            val p1 = when (axis) { 0 -> p0 + Vec3(VOXEL_M, 0f, 0f); 1 -> p0 + Vec3(0f, VOXEL_M, 0f); else -> p0 + Vec3(0f, 0f, VOXEL_M) }
            out += p0; out += p1
        }
    }

    companion object {
        const val VOXEL_M = 0.08f
        const val MIN_HITS = 3
        const val MAX_HITS = 50
        const val MAX_VOXELS = 6000
        const val MAX_RANGE_M = 4.0f
        /** Nearer than this is you (hands, arms, lap), not the room. */
        const val MIN_RANGE_M = 0.8f
        /** Sightings a box loses each time the camera sees straight through it. */
        const val CARVE_HITS = 2
        const val GRID_M = 0.30f
        const val MAX_GRID_POINTS = 20000

        private const val BIAS = 1 shl 20
        fun key(p: Vec3): Long = pack(floor(p.x / VOXEL_M).toInt(), floor(p.y / VOXEL_M).toInt(), floor(p.z / VOXEL_M).toInt())
        fun pack(x: Int, y: Int, z: Int): Long =
            ((x + BIAS).toLong() and 0x1FFFFF) or (((y + BIAS).toLong() and 0x1FFFFF) shl 21) or (((z + BIAS).toLong() and 0x1FFFFF) shl 42)
        fun unpackX(k: Long) = (k and 0x1FFFFF).toInt() - BIAS
        fun unpackY(k: Long) = ((k shr 21) and 0x1FFFFF).toInt() - BIAS
        fun unpackZ(k: Long) = ((k shr 42) and 0x1FFFFF).toInt() - BIAS

        fun area(s: Surface): Float {
            val o = s.outline
            var acc = Vec3.ZERO
            for (i in 1 until o.size - 1) acc = acc + (o[i] - o[0]).cross(o[i + 1] - o[0])
            return acc.length() / 2f
        }

        /** [p] (on the plane) inside the convex outline [o] whose normal is [n] (either winding). */
        fun insideConvex(p: Vec3, o: List<Vec3>, n: Vec3): Boolean {
            var sign = 0
            for (i in o.indices) {
                val e = o[(i + 1) % o.size] - o[i]
                val s = e.cross(p - o[i]).dot(n)
                if (abs(s) < 1e-7f) continue
                val sg = if (s > 0f) 1 else -1
                if (sign == 0) sign = sg else if (sg != sign) return false
            }
            return true
        }

        /** The part of segment [a]-[b] (on the plane) inside the convex outline [o], or null. */
        fun clipLine(a: Vec3, b: Vec3, o: List<Vec3>, n: Vec3): Pair<Vec3, Vec3>? {
            // Cyrus-Beck against each edge, with the outline's own winding.
            var wind = 0f
            for (i in 1 until o.size - 1) wind += (o[i] - o[0]).cross(o[i + 1] - o[0]).dot(n)
            val sgn = if (wind >= 0f) 1f else -1f
            var t0 = 0f; var t1 = 1f
            val d = b - a
            for (i in o.indices) {
                val p = o[i]; val e = o[(i + 1) % o.size] - p
                val inward = n.cross(e) * sgn             // points into the outline
                val num = (a - p).dot(inward)
                val den = d.dot(inward)
                if (abs(den) < 1e-9f) { if (num < 0f) return null; continue }
                val t = -num / den
                if (den > 0f) t0 = max(t0, t) else t1 = min(t1, t)
                if (t0 > t1) return null
            }
            return (a + d * t0) to (a + d * t1)
        }
    }
}
