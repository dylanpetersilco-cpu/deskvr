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
        val r = screen.rect
        val plane = WorldRect(r.center, r.right, r.up, 1e4f, 1e4f)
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

    /**
     * Where the hand pointed on the screen's plane when a corner grab began, and the size then.
     * Resizing is measured from here, so the screen never jumps at the start of a grab (the hand is
     * rarely exactly on the corner: the hover target is forgiving by a few degrees).
     */
    data class ResizeAnchor(val size: ScreenSize, val halfX: Float, val halfY: Float)

    /** Anchor for [resizeRelative], or null if the ray misses the screen's plane. */
    fun resizeAnchor(screen: ScreenState, ray: Ray): ResizeAnchor? {
        val r = screen.rect
        val hit = WorldRect(r.center, r.right, r.up, 1e4f, 1e4f).intersect(ray) ?: return null
        // Never anchor on (almost) the centre line: a tiny start would turn hand tremor into huge size changes.
        val minHalfX = r.halfWidth * 0.25f; val minHalfY = r.halfHeight * 0.25f
        return ResizeAnchor(screen.size, max(abs(hit.localX), minHalfX), max(abs(hit.localY), minHalfY))
    }

    /**
     * Corner resize relative to [anchor]: the screen grows and shrinks (about its centre) in proportion
     * to how far the hand moved out from or in toward the centre since the grab began.
     * With [lockAspect] the change is measured along the corner's diagonal, so moving the hand only
     * sideways (or only up/down) resizes too, both bigger and smaller. Without it, width and height
     * follow the hand separately.
     */
    fun resizeRelative(screen: ScreenState, ray: Ray, lockAspect: Boolean, anchor: ResizeAnchor): ScreenSize? {
        val r = screen.rect
        val hit = WorldRect(r.center, r.right, r.up, 1e4f, 1e4f).intersect(ray) ?: return null
        val x = abs(hit.localX); val y = abs(hit.localY)
        val ax = anchor.halfX; val ay = anchor.halfY
        val size = if (lockAspect) {
            // Projection of the hand's offset onto the anchor diagonal, relative to that diagonal.
            val k = ((x * ax + y * ay) / (ax * ax + ay * ay)).coerceIn(0.05f, 20f)
            ScreenSize(anchor.size.widthIn * k, anchor.size.heightIn * k)
        } else {
            ScreenSize(anchor.size.widthIn * (x / ax).coerceIn(0.05f, 20f), anchor.size.heightIn * (y / ay).coerceIn(0.05f, 20f))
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
