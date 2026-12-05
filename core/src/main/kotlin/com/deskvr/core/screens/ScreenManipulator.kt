package com.deskvr.core.screens

import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.max

/** Pure math for moving and resizing screens with hand rays. */
object ScreenManipulator {

    fun rayYaw(dir: Vec3) = atan2(-dir.x, -dir.z)
    fun rayPitch(dir: Vec3) = asin(dir.y.coerceIn(-1f, 1f))

    /**
     * Drag with the bottom handle bar: the screen follows the ray's angular motion and is pushed/pulled
     * by the hand's change in distance from the head (times [depthGain]).
     */
    fun drag(
        startPose: ScreenPose, startDir: Vec3, startHandDist: Float,
        dir: Vec3, handDist: Float, depthGain: Float,
    ): ScreenPose {
        val yaw = startPose.yaw + LayoutEngine.wrapAngle(rayYaw(dir) - rayYaw(startDir))
        val pitch = startPose.pitch + (rayPitch(dir) - rayPitch(startDir))
        val dist = startPose.distance + (handDist - startHandDist) * depthGain
        return ScreenPose(yaw, pitch, dist).clamped()
    }

    /**
     * Resize from a corner handle. The ray is intersected with the screen's plane (unbounded);
     * the corner follows the hit point while the OPPOSITE corner stays fixed... simplified to a
     * centre-anchored resize (screen grows symmetrically), which keeps screens on their arc.
     * @param lockAspect keep the original aspect ratio (default; the other hand pinching unlocks it).
     */
    fun resizeFromCorner(screen: ScreenState, ray: Ray, lockAspect: Boolean): ScreenSize? {
        val plane = WorldRect(screen.pose.center, screen.pose.right, screen.pose.up, 1e4f, 1e4f)
        val hit = plane.intersect(ray) ?: return null
        val wM = max(abs(hit.localX) * 2f, 0.01f)
        val hM = max(abs(hit.localY) * 2f, 0.01f)
        var size = ScreenSize.fromMeters(wM, hM)
        if (lockAspect) {
            val aspect = screen.size.aspect
            // Use whichever dimension the hand pulled further (relative to current size).
            val sw = size.widthIn / screen.size.widthIn
            val sh = size.heightIn / screen.size.heightIn
            val k = max(sw, sh)
            size = ScreenSize(screen.size.widthIn * k, screen.size.widthIn * k / aspect)
        }
        return ScreenSize.clamp(size, lockAspect)
    }

    /** Two-handed scale: size multiplied by the change in distance between the hands. */
    fun twoHandScale(startSize: ScreenSize, startHandsDist: Float, handsDist: Float): ScreenSize {
        if (startHandsDist < 1e-3f) return startSize
        val k = (handsDist / startHandsDist).coerceIn(0.2f, 5f)
        return ScreenSize.clamp(ScreenSize(startSize.widthIn * k, startSize.heightIn * k), lockAspect = true)
    }
}
