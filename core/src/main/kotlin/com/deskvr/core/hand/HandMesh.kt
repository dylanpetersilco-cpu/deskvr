package com.deskvr.core.hand

import com.deskvr.core.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * A solid 3D hand built every frame from the 21 tracked joints, the "animated hand" look (DECISIONS 123).
 *
 * Shape: a rounded slab for the palm, a sphere at every knuckle and a tapered tube for every finger bone,
 * plus a short forearm stub that the shader fades out (headset hands end at the wrist). Drawn with a depth
 * pre-pass, the overlapping pieces read as one smooth see-through surface. The joints drive it directly, so
 * every finger bends exactly as tracked: no rig to fit, nothing to drift from the pinch point.
 *
 * The topology never changes, so [indices] is built once and only [vertices] (x, y, z, nx, ny, nz) is
 * rewritten by [build]. About 1,500 vertices per hand: trivial on the phone's GPU.
 */
class HandMesh {
    /** Interleaved position + normal, [FLOATS_PER_VERTEX] floats per vertex. */
    val vertices: FloatArray
    val indices: ShortArray
    val vertexCount: Int
    /** World-space size factor used for the last build (1 = an average adult hand). */
    var scale = 1f; private set

    private var w = 0 // write cursor (floats)

    init {
        val v = SPHERES.size * SPHERE_VERTS + TUBE_COUNT * TUBE_VERTS + PALM_VERTS
        vertexCount = v
        vertices = FloatArray(v * FLOATS_PER_VERTEX)
        indices = buildIndices()
    }

    /**
     * Rebuilds the mesh around [joints] (21 world points, MediaPipe order, metres). Returns false (mesh
     * unchanged) when the joints are unusable (missing or collapsed to a point).
     */
    fun build(joints: Array<Vec3>): Boolean {
        if (joints.size < LM.COUNT) return false
        val palmW = joints[LM.INDEX_MCP].distanceTo(joints[LM.PINKY_MCP])
        val palmL = joints[LM.WRIST].distanceTo(joints[LM.MIDDLE_MCP])
        val size = max(palmW / PALM_WIDTH_M, palmL / PALM_LENGTH_M)
        if (!size.isFinite() || size < 0.05f) return false
        scale = size.coerceIn(0.7f, 1.4f)
        w = 0
        // Knuckle and fingertip spheres. Tips are pulled back by their radius so the hand ends where the
        // tracked fingertip is, not a sphere's radius past it.
        for (s in SPHERES) {
            val r = RADIUS[s] * scale
            var c = joints[s]
            if (s in TIPS) c = c + (joints[s - 1] - c).normalized() * (r * 0.85f)
            sphere(c, r)
        }
        // Finger bones (and the palm's border, which rounds the slab's edges).
        for (i in 0 until TUBE_COUNT) {
            val a = TUBES[i * 2]; val b = TUBES[i * 2 + 1]
            if (i < FINGER_TUBES) {
                var pb = joints[b]
                if (b in TIPS) pb = pb + (joints[b - 1] - pb).normalized() * (RADIUS[b] * scale * 0.85f)
                tube(joints[a], pb, RADIUS[a] * scale * TUBE_INSET, RADIUS[b] * scale * TUBE_INSET)
            } else if (a == FOREARM) {
                // Short forearm stub, faded to nothing by the shader.
                val back = (joints[LM.WRIST] - joints[LM.MIDDLE_MCP]).normalized()
                tube(joints[LM.WRIST], joints[LM.WRIST] + back * (FOREARM_M * scale), RADIUS[LM.WRIST] * scale, RADIUS[LM.WRIST] * scale * 1.1f)
            } else {
                tube(joints[a], joints[b], PALM_HALF_THICK * scale, PALM_HALF_THICK * scale)
            }
        }
        palm(joints)
        return true
    }

    // ---------------------------------------------------------------- geometry

    private fun put(px: Float, py: Float, pz: Float, nx: Float, ny: Float, nz: Float) {
        val v = vertices
        v[w] = px; v[w + 1] = py; v[w + 2] = pz; v[w + 3] = nx; v[w + 4] = ny; v[w + 5] = nz
        w += FLOATS_PER_VERTEX
    }

    private fun sphere(c: Vec3, r: Float) {
        for (st in 0..SPHERE_STACKS) {
            val sp = SIN_STACK[st]; val cp = COS_STACK[st]
            for (sl in 0 until SLICES) {
                val nx = sp * COS_SLICE[sl]; val ny = cp; val nz = sp * SIN_SLICE[sl]
                put(c.x + nx * r, c.y + ny * r, c.z + nz * r, nx, ny, nz)
            }
        }
    }

    private fun tube(a: Vec3, b: Vec3, ra: Float, rb: Float) {
        val axis = (b - a).normalized().let { if (it == Vec3.ZERO) Vec3.UP else it }
        val ref = if (kotlin.math.abs(axis.y) < 0.9f) Vec3.UP else Vec3.RIGHT
        val u = axis.cross(ref).normalized()
        val v = axis.cross(u)
        for ((p, r) in arrayOf(a to ra, b to rb)) {
            for (sl in 0 until SLICES) {
                val c = COS_SLICE[sl]; val s = SIN_SLICE[sl]
                val nx = u.x * c + v.x * s; val ny = u.y * c + v.y * s; val nz = u.z * c + v.z * s
                put(p.x + nx * r, p.y + ny * r, p.z + nz * r, nx, ny, nz)
            }
        }
    }

    private fun palm(j: Array<Vec3>) {
        val wrist = j[LM.WRIST]
        var n = (j[LM.INDEX_MCP] - wrist).cross(j[LM.PINKY_MCP] - wrist).normalized()
        if (n == Vec3.ZERO) n = Vec3.FORWARD
        var cx = 0f; var cy = 0f; var cz = 0f
        for (p in PALM) { cx += j[p].x; cy += j[p].y; cz += j[p].z }
        val k = 1f / PALM.size
        val t = PALM_HALF_THICK * scale
        for (side in intArrayOf(1, -1)) {
            val ox = n.x * t * side; val oy = n.y * t * side; val oz = n.z * t * side
            val nx = n.x * side; val ny = n.y * side; val nz = n.z * side
            put(cx * k + ox, cy * k + oy, cz * k + oz, nx, ny, nz)
            for (p in PALM) put(j[p].x + ox, j[p].y + oy, j[p].z + oz, nx, ny, nz)
        }
    }

    private fun buildIndices(): ShortArray {
        val out = ArrayList<Int>()
        var base = 0
        repeat(SPHERES.size) {
            for (st in 0 until SPHERE_STACKS) for (sl in 0 until SLICES) {
                val a = base + st * SLICES + sl; val b = base + st * SLICES + (sl + 1) % SLICES
                val c = a + SLICES; val d = b + SLICES
                out += listOf(a, c, b, b, c, d)
            }
            base += SPHERE_VERTS
        }
        repeat(TUBE_COUNT) {
            for (sl in 0 until SLICES) {
                val a = base + sl; val b = base + (sl + 1) % SLICES
                out += listOf(a, a + SLICES, b, b, a + SLICES, b + SLICES)
            }
            base += TUBE_VERTS
        }
        val ring = PALM.size
        repeat(2) {
            for (i in 0 until ring) out += listOf(base, base + 1 + i, base + 1 + (i + 1) % ring)
            base += ring + 1
        }
        check(base == vertexCount && base < 65536)
        return ShortArray(out.size) { out[it].toShort() }
    }

    companion object {
        const val FLOATS_PER_VERTEX = 6

        /** Average adult palm width (index to pinky knuckle) and wrist-to-middle-knuckle length, metres. */
        const val PALM_WIDTH_M = 0.080f
        const val PALM_LENGTH_M = 0.095f
        private const val PALM_HALF_THICK = 0.0118f
        private const val FOREARM_M = 0.05f
        private const val FOREARM = -1
        /** Bones a hair thinner than their knuckle spheres, so the two never fight for the same pixels. */
        private const val TUBE_INSET = 0.96f

        private const val SLICES = 12
        private const val SPHERE_STACKS = 6
        private const val SPHERE_VERTS = (SPHERE_STACKS + 1) * SLICES
        private const val TUBE_VERTS = SLICES * 2

        /** Joint radii (metres, average hand), MediaPipe order. */
        val RADIUS = floatArrayOf(
            0.0200f,                                  // wrist
            0.0135f, 0.0120f, 0.0105f, 0.0090f,       // thumb
            0.0110f, 0.0095f, 0.0083f, 0.0074f,       // index
            0.0113f, 0.0098f, 0.0085f, 0.0076f,       // middle
            0.0107f, 0.0092f, 0.0080f, 0.0071f,       // ring
            0.0095f, 0.0080f, 0.0070f, 0.0063f,       // pinky
        )
        private val TIPS = setOf(LM.THUMB_TIP, LM.INDEX_TIP, LM.MIDDLE_TIP, LM.RING_TIP, LM.PINKY_TIP)
        private val SPHERES = IntArray(LM.COUNT) { it }
        /** Palm outline, in order around the palm. */
        private val PALM = intArrayOf(LM.WRIST, LM.THUMB_CMC, LM.INDEX_MCP, LM.MIDDLE_MCP, LM.RING_MCP, LM.PINKY_MCP)
        private const val PALM_VERTS = 2 * (6 + 1)
        /** Finger bones first, then the palm border, then the forearm stub. */
        private val TUBES = intArrayOf(
            0, 1, 1, 2, 2, 3, 3, 4,
            5, 6, 6, 7, 7, 8,
            9, 10, 10, 11, 11, 12,
            13, 14, 14, 15, 15, 16,
            17, 18, 18, 19, 19, 20,
            // palm border
            0, 1, 1, 5, 5, 9, 9, 13, 13, 17, 17, 0,
            // forearm
            FOREARM, FOREARM,
        )
        private const val FINGER_TUBES = 16
        private val TUBE_COUNT = TUBES.size / 2

        private val COS_SLICE = FloatArray(SLICES) { cos(2.0 * PI * it / SLICES).toFloat() }
        private val SIN_SLICE = FloatArray(SLICES) { sin(2.0 * PI * it / SLICES).toFloat() }
        private val COS_STACK = FloatArray(SPHERE_STACKS + 1) { cos(PI * it / SPHERE_STACKS).toFloat() }
        private val SIN_STACK = FloatArray(SPHERE_STACKS + 1) { sin(PI * it / SPHERE_STACKS).toFloat() }
    }
}
