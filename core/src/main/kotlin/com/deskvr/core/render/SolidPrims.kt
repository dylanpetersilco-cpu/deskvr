package com.deskvr.core.render

import com.deskvr.core.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/** One solid mesh: interleaved position + normal ([SolidPrims.FLOATS_PER_VERTEX] floats a vertex) and fixed indices. */
class SolidPart(val vertices: FloatArray, val indices: ShortArray) {
    /** Floats written by the last build (equals vertices.size after a full build). */
    var w = 0
        internal set
    /** Starts a rebuild. */
    fun begin() { w = 0 }
}

/**
 * Rounded blobs and tubes for small solid models (the third-person avatar, the floating camera). A part's
 * topology is fixed when it is made ([part]); each frame it is refilled in the same order without allocating.
 */
object SolidPrims {
    const val FLOATS_PER_VERTEX = 6
    private const val SLICES = 16
    private const val STACKS = 10
    private const val BLOB_VERTS = (STACKS + 1) * SLICES
    private const val TUBE_VERTS = SLICES * 2
    private val COS = FloatArray(SLICES) { cos(2.0 * PI * it / SLICES).toFloat() }
    private val SIN = FloatArray(SLICES) { sin(2.0 * PI * it / SLICES).toFloat() }

    private fun spow(v: Float, e: Float): Float = if (e == 1f) v else sign(v) * abs(v).pow(e)


    private fun put(p: SolidPart, x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float) {
        val v = p.vertices; val w = p.w
        v[w] = x; v[w + 1] = y; v[w + 2] = z; v[w + 3] = nx; v[w + 4] = ny; v[w + 5] = nz
        p.w = w + FLOATS_PER_VERTEX
    }

    /** A superellipsoid: [e] = 1 an ellipsoid, smaller = boxier (0.35 = a rounded box). */
    fun blob(p: SolidPart, c: Vec3, r: Vec3, u: Vec3, f: Vec3, ax: Float, ay: Float, az: Float, e: Float) {
        for (st in 0..STACKS) {
            val phi = PI * st / STACKS
            val cp = spow(cos(phi).toFloat(), e); val sp = spow(sin(phi).toFloat(), e)
            for (sl in 0 until SLICES) {
                val th = 2.0 * PI * sl / SLICES
                val ct = spow(cos(th).toFloat(), e); val stt = spow(sin(th).toFloat(), e)
                val lx = sp * ct * ax; val ly = cp * ay; val lz = sp * stt * az
                // Normal of the matching ellipsoid (good enough for soft shading).
                val nlx = sin(phi).toFloat() * cos(th).toFloat() / ax
                val nly = cos(phi).toFloat() / ay
                val nlz = sin(phi).toFloat() * sin(th).toFloat() / az
                val pos = c + r * lx + u * ly + f * lz
                val n = (r * nlx + u * nly + f * nlz).normalized()
                put(p, pos.x, pos.y, pos.z, n.x, n.y, n.z)
            }
        }
    }

    fun tube(p: SolidPart, a: Vec3, b: Vec3, ra: Float, rb: Float, around: Vec3? = null, flatten: Vec3? = null) {
        val axis = (b - a).normalized().let { if (it == Vec3.ZERO) Vec3.UP else it }
        val ref = around?.takeIf { abs(it.dot(axis)) < 0.9f } ?: if (abs(axis.y) < 0.9f) Vec3.UP else Vec3.RIGHT
        val uu = axis.cross(ref).normalized()
        val vv = axis.cross(uu)
        for ((pt, rad) in arrayOf(a to ra, b to rb)) {
            for (sl in 0 until SLICES) {
                val c = COS[sl]; val s = SIN[sl]
                var n = uu * c + vv * s
                var off = n * rad
                if (flatten != null) {
                    // A chest is deeper side to side than front to back.
                    val d = off.dot(flatten)
                    off = off - flatten * (d * 0.45f)
                    n = (n - flatten * (n.dot(flatten) * 0.3f)).normalized()
                }
                put(p, pt.x + off.x, pt.y + off.y, pt.z + off.z, n.x, n.y, n.z)
            }
        }
    }

    fun part(blobs: Int, tubes: Int): SolidPart {
        val verts = blobs * BLOB_VERTS + tubes * TUBE_VERTS
        val idx = ArrayList<Int>()
        var base = 0
        repeat(blobs) {
            for (st in 0 until STACKS) for (sl in 0 until SLICES) {
                val a = base + st * SLICES + sl; val b = base + st * SLICES + (sl + 1) % SLICES
                idx += listOf(a, a + SLICES, b, b, a + SLICES, b + SLICES)
            }
            base += BLOB_VERTS
        }
        repeat(tubes) {
            for (sl in 0 until SLICES) {
                val a = base + sl; val b = base + (sl + 1) % SLICES
                idx += listOf(a, a + SLICES, b, b, a + SLICES, b + SLICES)
            }
            base += TUBE_VERTS
        }
        return SolidPart(FloatArray(verts * FLOATS_PER_VERTEX), ShortArray(idx.size) { idx[it].toShort() })
    }

}

/** The floating camera you place for third-person videos: a small rounded body, a lens toward you, a tally light. */
class CameraModelMesh {
    val body: SolidPart = SolidPrims.part(blobs = 2, tubes = 2)
    val light: SolidPart = SolidPrims.part(blobs = 1, tubes = 0)

    /** Rebuilds at [pos] looking along [forward] (unit). */
    fun build(pos: Vec3, forward: Vec3) {
        var r = forward.cross(Vec3.UP)
        r = if (r.length() < 1e-4f) Vec3.RIGHT else r.normalized()
        val u = r.cross(forward)
        body.begin(); light.begin()
        // Body: 12 x 8 x 7 cm, rounded box; a small grip bump on top.
        SolidPrims.blob(body, pos - forward * 0.01f, r, u, forward, 0.06f, 0.04f, 0.035f, 0.3f)
        SolidPrims.blob(body, pos + u * 0.045f - forward * 0.02f, r, u, forward, 0.02f, 0.012f, 0.016f, 0.4f)
        // Lens barrel and its hood.
        SolidPrims.tube(body, pos + forward * 0.02f, pos + forward * 0.06f, 0.026f, 0.026f, around = u)
        SolidPrims.tube(body, pos + forward * 0.06f, pos + forward * 0.075f, 0.031f, 0.031f, around = u)
        SolidPrims.blob(light, pos + u * 0.03f + r * 0.045f + forward * 0.02f, r, u, forward, 0.007f, 0.007f, 0.007f, 1f)
    }

    companion object {
        /** Radius (m) that counts as touching the camera with a pinch. */
        const val GRAB_RADIUS_M = 0.09f
    }
}
