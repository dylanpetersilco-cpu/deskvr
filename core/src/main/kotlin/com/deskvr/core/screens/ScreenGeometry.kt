package com.deskvr.core.screens

import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Where a screen sits, in spherical coordinates around the (fixed) head position.
 * yaw: radians around +Y (0 = straight ahead along -Z, positive = to the left).
 * pitch: radians, positive = up. distance: metres from the head.
 * Screens always face the head in yaw and stay upright.
 */
data class ScreenPose(val yaw: Float, val pitch: Float, val distance: Float) {
    val direction: Vec3 get() = Vec3(-sin(yaw) * cos(pitch), sin(pitch), -cos(yaw) * cos(pitch))
    val center: Vec3 get() = direction * distance
    /** Unit normal pointing back toward the head (horizontal only: upright screens). */
    val normal: Vec3 get() = Vec3(sin(yaw), 0f, cos(yaw))
    val right: Vec3 get() = Vec3(cos(yaw), 0f, -sin(yaw))
    val up: Vec3 get() = Vec3.UP

    fun clamped() = copy(pitch = pitch.coerceIn(-MAX_PITCH, MAX_PITCH), distance = distance.coerceIn(MIN_DISTANCE, MAX_DISTANCE))

    companion object {
        const val MIN_DISTANCE = 0.5f
        const val MAX_DISTANCE = 4.0f
        /** Highest / lowest a screen goes: 85 degrees, so one can sit on the ceiling or the floor (Dylan, 10 Dec). */
        // Screens stay upright (no tilt), so they stop where they can still be read from below or above.
        const val MAX_PITCH = 1.0f

        fun fromPoint(p: Vec3): ScreenPose {
            val d = p.length()
            return ScreenPose(atan2(-p.x, -p.z), asin((p.y / d).coerceIn(-1f, 1f)), d)
        }
    }
}

/** Result of hitting a rectangle: distance along the ray, uv in 0..1 (v down) and the hit point. */
data class RectHit(val t: Float, val u: Float, val v: Float, val point: Vec3, val localX: Float, val localY: Float)

/** An oriented rectangle (or a cylinder-curved strip) in world space. */
data class WorldRect(
    val center: Vec3,
    val right: Vec3,
    val up: Vec3,
    val halfWidth: Float,
    val halfHeight: Float,
    /** If > 0 the rectangle is bent around a vertical cylinder of this radius (centre toward the viewer). */
    val curveRadius: Float = 0f,
) {
    val normal: Vec3 get() = right.cross(up)

    /**
     * Intersects a ray. [margin] (metres) enlarges the accepted area for easier grabbing of edges.
     * Returns null if missed or behind the ray origin.
     */
    fun intersect(ray: Ray, margin: Float = 0f): RectHit? =
        if (curveRadius > 0f) intersectCurved(ray, margin) else intersectFlat(ray, margin)

    private fun intersectFlat(ray: Ray, margin: Float): RectHit? {
        val n = normal
        val denom = ray.direction.dot(n)
        if (abs(denom) < 1e-6f) return null
        val t = (center - ray.origin).dot(n) / denom
        if (t <= 0f) return null
        val p = ray.at(t)
        val local = p - center
        val x = local.dot(right); val y = local.dot(up)
        if (abs(x) > halfWidth + margin || abs(y) > halfHeight + margin) return null
        return RectHit(t, x / (2f * halfWidth) + 0.5f, 0.5f - y / (2f * halfHeight), p, x, y)
    }

    private fun intersectCurved(ray: Ray, margin: Float): RectHit? {
        val r = curveRadius
        val n = normal
        val axis = center + n * r // cylinder axis passes here, vertical
        // Solve in the horizontal plane.
        val ox = ray.origin.x - axis.x; val oz = ray.origin.z - axis.z
        val dx = ray.direction.x; val dz = ray.direction.z
        val a = dx * dx + dz * dz
        if (a < 1e-9f) return null
        val b = 2f * (ox * dx + oz * dz)
        val c = ox * ox + oz * oz - r * r
        val disc = b * b - 4f * a * c
        if (disc < 0f) return null
        val sq = sqrt(disc)
        // Far root: the viewer is inside the cylinder looking at its inner surface.
        val candidates = floatArrayOf((-b + sq) / (2f * a), (-b - sq) / (2f * a))
        for (t in candidates) {
            if (t <= 0f) continue
            val p = ray.at(t)
            val hx = p.x - axis.x; val hz = p.z - axis.z
            // Angle relative to the screen centre direction (-n) around the axis.
            val toCenter = -n
            val angCenter = atan2(toCenter.x, toCenter.z)
            var ang = atan2(hx, hz) - angCenter
            while (ang > Math.PI) ang -= (2 * Math.PI).toFloat()
            while (ang < -Math.PI) ang += (2 * Math.PI).toFloat()
            // Right is clockwise viewed from above, so x = -ang * r with right = toCenter rotated.
            val x = arcSign() * ang * r
            val y = p.y - center.y
            if (abs(x) > halfWidth + margin || abs(y) > halfHeight + margin) continue
            return RectHit(t, x / (2f * halfWidth) + 0.5f, 0.5f - y / (2f * halfHeight), p, x, y)
        }
        return null
    }

    /** Sign relating positive arc angle to the +right direction. */
    private fun arcSign(): Float {
        val n = normal
        val toCenter = -n
        val angCenter = atan2(toCenter.x, toCenter.z)
        val probe = center + right * 0.01f
        val axis = center + n * curveRadius
        val angProbe = atan2(probe.x - axis.x, probe.z - axis.z) - angCenter
        return if (angProbe >= 0f) 1f else -1f
    }

    /** World position of a local (x right, y up) point on the (possibly curved) surface. */
    fun pointAt(localX: Float, localY: Float): Vec3 {
        if (curveRadius <= 0f) return center + right * localX + up * localY
        val n = normal
        val axis = center + n * curveRadius
        val ang = localX / (curveRadius * arcSign())
        val tc = -n
        val c = cos(ang); val s = sin(ang)
        val dir = Vec3(tc.x * c + tc.z * s, 0f, -tc.x * s + tc.z * c)
        return Vec3(axis.x + dir.x * curveRadius, center.y + localY, axis.z + dir.z * curveRadius)
    }

    companion object {
        /**
         * The rectangle of a screen at [pose]. [turn] rotates it about its own vertical axis (radians,
         * positive = right edge toward you, so it faces more to your left) and [tilt] about its own
         * horizontal axis (positive = top leans away from you). Curving needs an upright, unturned
         * screen (the cylinder is vertical and centred on the head), so a turned or tilted screen is flat.
         */
        fun forScreen(pose: ScreenPose, size: ScreenSize, curved: Boolean, tilt: Float = 0f, turn: Float = 0f): WorldRect {
            val (right, up) = orientedBasis(pose, tilt, turn)
            return WorldRect(
                center = pose.center, right = right, up = up,
                halfWidth = size.widthM / 2f, halfHeight = size.heightM / 2f,
                // Screens are always flat (DECISIONS 140): a curve bends around one fixed point, so it
                // warps whenever the head is anywhere else. [curved] is kept only so old layouts load.
                curveRadius = 0f,
            )
        }

        /** Right and up vectors of a screen after [turn] (about its up axis) then [tilt] (about its new right axis). */
        fun orientedBasis(pose: ScreenPose, tilt: Float, turn: Float): Pair<Vec3, Vec3> {
            if (tilt == 0f && turn == 0f) return pose.right to pose.up
            val r0 = pose.right; val n0 = pose.normal; val u0 = pose.up
            val ct = cos(turn); val st = sin(turn)
            val r1 = r0 * ct + n0 * st
            val n1 = n0 * ct - r0 * st
            val cl = cos(tilt); val sl = sin(tilt)
            val u2 = u0 * cl - n1 * sl
            return r1.normalized() to u2.normalized()
        }
    }
}
