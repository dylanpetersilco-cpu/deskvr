package com.deskvr.core.hand

import com.deskvr.core.math.Quat
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import kotlin.math.atan
import kotlin.math.tan

/**
 * Pinhole intrinsics for the UPRIGHT analysis image (pixels).
 * Camera frame matches the head/screen frame: +X right, +Y up, camera looks down -Z
 * (the rear camera looks the same way the user does).
 */
data class Intrinsics(val fx: Float, val fy: Float, val cx: Float, val cy: Float, val width: Int, val height: Int) {

    val horizontalFovDeg: Float get() = Math.toDegrees(2.0 * atan(width / (2.0 * fx))).toFloat()

    /** Unit direction of the ray through pixel (u, v) (v grows downward). */
    fun pixelToRay(u: Float, v: Float): Vec3 = Vec3((u - cx) / fx, -(v - cy) / fy, -1f).normalized()

    /** Point at metric [depth] (distance along -Z) through pixel (u, v). */
    fun pixelToPoint(u: Float, v: Float, depth: Float): Vec3 =
        Vec3((u - cx) / fx * depth, -(v - cy) / fy * depth, -depth)

    /** Depth from an object of known metric size appearing [sizePx] pixels wide. */
    fun depthFromSize(sizePx: Float, sizeMeters: Float): Float =
        if (sizePx <= 1e-3f) Float.NaN else fx * sizeMeters / sizePx

    /** Same intrinsics for an image scaled to (w, h). */
    fun scaledTo(w: Int, h: Int): Intrinsics {
        val sx = w.toFloat() / width; val sy = h.toFloat() / height
        return Intrinsics(fx * sx, fy * sy, cx * sx, cy * sy, w, h)
    }

    /** Swap axes for a 90/270 rotated image. */
    fun rotated(rotationDegrees: Int): Intrinsics = when (((rotationDegrees % 360) + 360) % 360) {
        90 -> Intrinsics(fy, fx, height - cy, cx, height, width)
        180 -> Intrinsics(fx, fy, width - cx, height - cy, width, height)
        270 -> Intrinsics(fy, fx, cy, width - cx, height, width)
        else -> this
    }

    companion object {
        /** Fallback from a horizontal field of view (square pixels, centred principal point). */
        fun fromHorizontalFov(hFovDeg: Float, width: Int, height: Int): Intrinsics {
            val fx = (width / 2f) / tan(Math.toRadians(hFovDeg / 2.0)).toFloat()
            return Intrinsics(fx, fx, width / 2f, height / 2f, width, height)
        }

        /**
         * From Camera2 LENS_INFO focal length (mm) and SENSOR_INFO_PHYSICAL_SIZE (mm) for a frame
         * that is a centred crop of the active array with aspect width/height.
         */
        fun fromPhysical(focalMm: Float, sensorWidthMm: Float, sensorHeightMm: Float, width: Int, height: Int): Intrinsics {
            val sensorAspect = sensorWidthMm / sensorHeightMm
            val imageAspect = width.toFloat() / height
            // Crop: if the image is wider than the sensor, height is cropped; otherwise width is.
            val usedWidthMm = if (imageAspect >= sensorAspect) sensorWidthMm else sensorHeightMm * imageAspect
            val fx = focalMm / usedWidthMm * width
            return Intrinsics(fx, fx, width / 2f, height / 2f, width, height)
        }
    }
}

object ImageMapping {
    /**
     * Converts a normalised point in the RAW buffer to the UPRIGHT image, where [rotationDegrees]
     * is the clockwise rotation needed to make the buffer upright (CameraX ImageInfo.rotationDegrees).
     */
    fun toUpright(x: Float, y: Float, rotationDegrees: Int): Pair<Float, Float> =
        when (((rotationDegrees % 360) + 360) % 360) {
            90 -> Pair(1f - y, x)
            180 -> Pair(1f - x, 1f - y)
            270 -> Pair(y, 1f - x)
            else -> Pair(x, y)
        }

    /** Upright image size for a raw buffer size. */
    fun uprightSize(w: Int, h: Int, rotationDegrees: Int): Pair<Int, Int> =
        if (((rotationDegrees % 180) + 180) % 180 == 90) Pair(h, w) else Pair(w, h)

    /** Converts every landmark in-place from raw to upright normalised coordinates (z untouched). */
    fun landmarksToUpright(xyz: FloatArray, rotationDegrees: Int, mirrored: Boolean) {
        for (i in 0 until xyz.size / 3) {
            var (x, y) = toUpright(xyz[i * 3], xyz[i * 3 + 1], rotationDegrees)
            if (mirrored) x = 1f - x
            xyz[i * 3] = x; xyz[i * 3 + 1] = y
        }
    }
}

object Handedness {
    /**
     * MediaPipe labels handedness ASSUMING THE IMAGE IS MIRRORED (a selfie camera).
     * The rear camera image is NOT mirrored, so its labels must be swapped to get the user's real hand.
     * @param label MediaPipe category name, "Left" or "Right".
     * @param imageMirrored true only if the frame given to MediaPipe was horizontally mirrored.
     */
    fun actualHand(label: String, imageMirrored: Boolean): Hand {
        val labelled = if (label.equals("Left", ignoreCase = true)) Hand.LEFT else Hand.RIGHT
        return if (imageMirrored) labelled else labelled.other()
    }
}

/**
 * Converts 2D hand landmarks into 3D positions in the head frame and world frame.
 * Head frame: origin between the eyes. The rear camera sits at [cameraOffset] in the head frame.
 */
class HandProjector(
    var intrinsics: Intrinsics,
    var palmWidthMeters: Float = 0.085f,
    var cameraOffset: Vec3 = Vec3(0f, 0.03f, -0.02f),
) {
    /** Estimated distance of the palm from the camera in metres. */
    fun palmDepth(h: HandLandmarks): Float = intrinsics.depthFromSize(h.palmScalePx(), palmWidthMeters)

    /** Landmark [index] in the head frame (metres), using the palm depth for all points. */
    fun landmarkInHead(h: HandLandmarks, index: Int, depth: Float = palmDepth(h)): Vec3 {
        // Points other than the palm get a small depth correction from MediaPipe's relative z
        // (z is roughly in units of image width; negative = closer to camera).
        val zRel = h.xyz[index * 3 + 2] * h.imageWidth / intrinsics.fx * depth
        val d = (depth + zRel).coerceAtLeast(0.05f)
        return cameraOffset + intrinsics.pixelToPoint(h.px(index), h.py(index), d)
    }

    /** All 21 landmarks in the world frame given head rotation at capture time. */
    fun landmarksInWorld(h: HandLandmarks, head: Quat): Array<Vec3> {
        val depth = palmDepth(h)
        return Array(LM.COUNT) { head.rotate(landmarkInHead(h, it, depth)) }
    }
}

/** Builds the pointing ray: from a shoulder point (head-yaw frame) through the index fingertip. */
object PointerRay {
    fun shoulderPoint(hand: Hand, headYaw: Float, offsetX: Float, offsetY: Float): Vec3 {
        val side = if (hand == Hand.RIGHT) 1f else -1f
        val local = Vec3(side * offsetX, offsetY, 0f)
        return Quat.fromYaw(headYaw).rotate(local)
    }

    fun build(shoulder: Vec3, indexTipWorld: Vec3): Ray? {
        val d = indexTipWorld - shoulder
        if (d.length() < 0.05f) return null
        return Ray(indexTipWorld, d.normalized())
    }
}
