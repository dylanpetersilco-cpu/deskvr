package com.deskvr.core.math

import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Unit quaternion (w, x, y, z) for rotations. */
data class Quat(val w: Float, val x: Float, val y: Float, val z: Float) {

    operator fun times(o: Quat) = Quat(
        w * o.w - x * o.x - y * o.y - z * o.z,
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w,
    )

    fun conjugate() = Quat(w, -x, -y, -z)

    fun norm() = sqrt(w * w + x * x + y * y + z * z)

    fun normalized(): Quat {
        val n = norm()
        return if (n < 1e-9f) IDENTITY else Quat(w / n, x / n, y / n, z / n)
    }

    fun dot(o: Quat) = w * o.w + x * o.x + y * o.y + z * o.z

    /** Rotates a vector by this quaternion. */
    fun rotate(v: Vec3): Vec3 {
        // v' = v + 2w(q x v) + 2 q x (q x v)
        val q = Vec3(x, y, z)
        val t = q.cross(v) * 2f
        return v + t * w + q.cross(t)
    }

    /** Forward (-Z) direction after rotation. */
    fun forward() = rotate(Vec3.FORWARD)

    /** Heading angle around +Y in radians; 0 = looking down -Z, positive = turned left. */
    fun yaw(): Float {
        val f = forward()
        return atan2(-f.x, -f.z)
    }

    /** Pitch angle in radians; positive = looking up. */
    fun pitch(): Float {
        val f = forward()
        return atan2(f.y, sqrt(f.x * f.x + f.z * f.z))
    }

    /** Column-major 4x4 rotation matrix suitable for OpenGL. */
    fun toMatrix(out: FloatArray = FloatArray(16)): FloatArray {
        val xx = x * x; val yy = y * y; val zz = z * z
        val xy = x * y; val xz = x * z; val yz = y * z
        val wx = w * x; val wy = w * y; val wz = w * z
        out[0] = 1f - 2f * (yy + zz); out[1] = 2f * (xy + wz); out[2] = 2f * (xz - wy); out[3] = 0f
        out[4] = 2f * (xy - wz); out[5] = 1f - 2f * (xx + zz); out[6] = 2f * (yz + wx); out[7] = 0f
        out[8] = 2f * (xz + wy); out[9] = 2f * (yz - wx); out[10] = 1f - 2f * (xx + yy); out[11] = 0f
        out[12] = 0f; out[13] = 0f; out[14] = 0f; out[15] = 1f
        return out
    }

    /** Rotation angle in radians (0..pi). */
    fun angle(): Float {
        val cw = clamp(kotlin.math.abs(w), 0f, 1f)
        return 2f * acos(cw)
    }

    companion object {
        val IDENTITY = Quat(1f, 0f, 0f, 0f)

        fun fromAxisAngle(axis: Vec3, radians: Float): Quat {
            val a = axis.normalized()
            val s = sin(radians / 2f)
            return Quat(cos(radians / 2f), a.x * s, a.y * s, a.z * s)
        }

        fun fromYaw(radians: Float) = fromAxisAngle(Vec3.UP, radians)

        /** From a row-major 3x3 rotation matrix (m[row*3+col]). */
        fun fromRotationMatrix(m: FloatArray): Quat {
            val m00 = m[0]; val m01 = m[1]; val m02 = m[2]
            val m10 = m[3]; val m11 = m[4]; val m12 = m[5]
            val m20 = m[6]; val m21 = m[7]; val m22 = m[8]
            val trace = m00 + m11 + m22
            val q = if (trace > 0f) {
                val s = sqrt(trace + 1f) * 2f
                Quat(0.25f * s, (m21 - m12) / s, (m02 - m20) / s, (m10 - m01) / s)
            } else if (m00 > m11 && m00 > m22) {
                val s = sqrt(1f + m00 - m11 - m22) * 2f
                Quat((m21 - m12) / s, 0.25f * s, (m01 + m10) / s, (m02 + m20) / s)
            } else if (m11 > m22) {
                val s = sqrt(1f + m11 - m00 - m22) * 2f
                Quat((m02 - m20) / s, (m01 + m10) / s, 0.25f * s, (m12 + m21) / s)
            } else {
                val s = sqrt(1f + m22 - m00 - m11) * 2f
                Quat((m10 - m01) / s, (m02 + m20) / s, (m12 + m21) / s, 0.25f * s)
            }
            return q.normalized()
        }

        fun slerp(a: Quat, bIn: Quat, t: Float): Quat {
            var b = bIn
            var d = a.dot(b)
            if (d < 0f) { b = Quat(-b.w, -b.x, -b.y, -b.z); d = -d }
            if (d > 0.9995f) {
                return Quat(
                    a.w + (b.w - a.w) * t, a.x + (b.x - a.x) * t,
                    a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t,
                ).normalized()
            }
            val theta0 = acos(d)
            val theta = theta0 * t
            val sinT0 = sin(theta0)
            val s0 = cos(theta) - d * sin(theta) / sinT0
            val s1 = sin(theta) / sinT0
            return Quat(
                a.w * s0 + b.w * s1, a.x * s0 + b.x * s1,
                a.y * s0 + b.y * s1, a.z * s0 + b.z * s1,
            ).normalized()
        }
    }
}
