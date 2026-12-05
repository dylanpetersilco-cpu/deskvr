package com.deskvr.core.head

import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object HeadMath {
    /**
     * Converts a row-major 3x3 rotation matrix from Android's sensor world frame
     * (X east, Y north, Z up), already remapped so its columns are the SCREEN axes
     * (x right, y up, z out of the screen toward the user), into an OpenGL-world quaternion
     * (X right, Y up, -Z forward). With the phone held in the headset, the user looks along -z of the screen.
     */
    fun sensorScreenMatrixToGlWorld(r: FloatArray): Quat {
        // GL world = C * sensor world, C maps (x, y, z)_sensor -> (x, z, -y)_gl
        val g = FloatArray(9)
        for (col in 0 until 3) {
            val sx = r[0 * 3 + col]; val sy = r[1 * 3 + col]; val sz = r[2 * 3 + col]
            g[0 * 3 + col] = sx
            g[1 * 3 + col] = sz
            g[2 * 3 + col] = -sy
        }
        return Quat.fromRotationMatrix(g)
    }
}

/** Stores a yaw offset so "forward" can be reset to the current head direction. */
class Recenter {
    var yawOffset = 0f
        private set

    fun recenter(rawHead: Quat) { yawOffset = rawHead.yaw() }

    /** Head orientation after recentering (yaw only, so the horizon stays level). */
    fun apply(rawHead: Quat): Quat = (Quat.fromYaw(-yawOffset) * rawHead).normalized()
}

/**
 * Predicts head orientation about one frame ahead from the angular velocity of the last two samples.
 */
class HeadPosePredictor(private val maxPredictNs: Long = 50_000_000L) {
    private var q0 = Quat.IDENTITY
    private var t0 = -1L
    private var q1 = Quat.IDENTITY
    private var t1 = -1L
    private var omega = Vec3.ZERO // world-frame angular velocity, rad/s

    val latest get() = q1
    val latestTimeNs get() = t1
    val angularVelocity get() = omega

    fun addSample(q: Quat, timeNs: Long) {
        q0 = q1; t0 = t1
        q1 = q.normalized(); t1 = timeNs
        if (t0 > 0 && t1 > t0) {
            val dt = (t1 - t0) / 1e9f
            var d = (q1 * q0.conjugate()).normalized()
            if (d.w < 0f) d = Quat(-d.w, -d.x, -d.y, -d.z)
            val sinHalf = sqrt(d.x * d.x + d.y * d.y + d.z * d.z)
            val angle = 2f * kotlin.math.atan2(sinHalf, d.w)
            val axis = if (sinHalf < 1e-7f) Vec3.ZERO else Vec3(d.x, d.y, d.z) / sinHalf
            val newOmega = axis * (angle / dt)
            // Light smoothing of the velocity estimate.
            omega = if (omega == Vec3.ZERO) newOmega else omega.lerp(newOmega, 0.5f)
        }
    }

    /** Orientation predicted at [targetNs]. */
    fun predict(targetNs: Long): Quat {
        if (t1 < 0) return Quat.IDENTITY
        val ahead = (targetNs - t1).coerceIn(0L, maxPredictNs) / 1e9f
        val speed = omega.length()
        if (speed < 1e-5f || ahead <= 0f) return q1
        val angle = speed * ahead
        val axis = omega / speed
        val s = sin(angle / 2f)
        val dq = Quat(cos(angle / 2f), axis.x * s, axis.y * s, axis.z * s)
        return (dq * q1).normalized()
    }
}

/** Short history of head orientations so hand frames can use the head pose at capture time. */
class HeadHistory(private val capacity: Int = 256) {
    private val times = LongArray(capacity)
    private val quats = arrayOfNulls<Quat>(capacity)
    private var count = 0
    private var head = 0

    @Synchronized
    fun add(q: Quat, timeNs: Long) {
        times[head] = timeNs; quats[head] = q
        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    /** Orientation nearest in time to [timeNs] (slerped between neighbours). */
    @Synchronized
    fun at(timeNs: Long): Quat? {
        if (count == 0) return null
        var bestBefore = -1; var bestAfter = -1
        for (i in 0 until count) {
            val idx = (head - 1 - i + capacity) % capacity
            if (times[idx] <= timeNs) { bestBefore = idx; break }
            bestAfter = idx
        }
        if (bestBefore < 0) return quats[bestAfter]
        if (bestAfter < 0) return quats[bestBefore]
        val t0 = times[bestBefore]; val t1 = times[bestAfter]
        val f = if (t1 == t0) 0f else (timeNs - t0).toFloat() / (t1 - t0)
        return Quat.slerp(quats[bestBefore]!!, quats[bestAfter]!!, f)
    }
}
