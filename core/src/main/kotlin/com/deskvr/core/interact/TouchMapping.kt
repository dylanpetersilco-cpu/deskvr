package com.deskvr.core.interact

import com.deskvr.core.math.Quat
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import kotlin.math.tan

/**
 * Where a camera pixel appears in the headset.
 *
 * Passthrough is drawn head-locked on a quad [distance] metres ahead, [width] x [height] metres,
 * centred at ([centerX], [centerY]) in head space. So whatever the fingertip appears to touch in
 * your view lies on the line from your eyes through the fingertip's spot on that quad. Hover and
 * touch use that line, so targeting matches what you see even though one camera can't measure the
 * fingertip's true depth.
 *
 * Image coordinates are the upright, unmirrored camera image normalised to 0..1 (x right, y down).
 */
data class PassthroughGeometry(
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float,
    val distance: Float = 20f,
) {
    /** Head-space point on the passthrough quad for image point (x, y). */
    fun pointFor(x: Float, y: Float): Vec3 =
        Vec3(centerX + (x - 0.5f) * width, centerY + (0.5f - y) * height, -distance)

    /** Head-space unit direction of image point (x, y). */
    fun directionFor(x: Float, y: Float): Vec3 = pointFor(x, y).normalized()

    /** Inverse: image coordinates where a head-space direction appears (null if behind). */
    fun imageFor(dirHead: Vec3): Pair<Float, Float>? {
        if (dirHead.z >= -1e-4f) return null
        val k = distance / -dirHead.z
        val px = dirHead.x * k; val py = dirHead.y * k
        return Pair((px - centerX) / width + 0.5f, 0.5f - (py - centerY) / height)
    }

    companion object {
        /** Same formula the renderer uses: quad width from camera FOV and the zoom/offset settings. */
        fun from(hFovDeg: Float, uprightAspect: Float, zoom: Float, offsetX: Float, offsetY: Float, distance: Float = 20f): PassthroughGeometry {
            val w = 2f * distance * tan(Math.toRadians(hFovDeg / 2.0)).toFloat() * zoom
            val h = w / uprightAspect
            return PassthroughGeometry(offsetX * w, offsetY * h, w, h, distance)
        }
    }
}

/**
 * Small correction learned by reach calibration: the point you actually touch with is slightly
 * offset from the landmark (finger pad vs tip, camera vs eye position, preview vs analysis crop).
 * Applied to image coordinates around the image centre: x' = 0.5 + (x - 0.5) * scale + offsetX.
 */
data class TouchCalibration(val offsetX: Float = 0f, val offsetY: Float = 0f, val scale: Float = 1f) {
    fun apply(x: Float, y: Float): Pair<Float, Float> =
        Pair(0.5f + (x - 0.5f) * scale + offsetX, 0.5f + (y - 0.5f) * scale + offsetY)

    companion object { val NONE = TouchCalibration() }
}

/** Builds the world-space "touch ray" for a fingertip seen at image point (x, y). */
object TouchRay {
    /** [origin]: the head position (zero unless position tracking is on). */
    fun build(x: Float, y: Float, geom: PassthroughGeometry, cal: TouchCalibration, head: Quat, origin: Vec3 = Vec3.ZERO): Ray {
        val (cx, cy) = cal.apply(x, y)
        return Ray(origin, head.rotate(geom.directionFor(cx, cy)))
    }
}
