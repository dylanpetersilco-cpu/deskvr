package com.deskvr.core.head

import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import kotlin.math.abs
import kotlin.math.min

/**
 * Keeps the motion-sensor view (fast, DECISIONS 143) fixed to the real room (DECISIONS 145).
 *
 * The rotation sensor (game rotation vector: gyro + accelerometer) drifts slowly in heading, a few degrees over
 * minutes. ARCore's camera heading doesn't drift but is 50-100 ms late. So the sensor is used for the view and its
 * heading is nudged toward the camera's only while the head is still (where the lateness doesn't matter), a
 * fraction of a degree a second: too slow to see, fast enough that screens never slide off the real room and the
 * camera picture, hands and room outline stay lined up with everything virtual.
 */
class YawDriftCorrector(
    /** Share of the remaining difference removed per second while still. */
    private val followPerS: Float = 0.5f,
    /** Below this turn rate (rad/s) the head counts as still. */
    private val stillRadPerS: Float = 0.15f,
) {
    /** Heading correction added to the sensor (radians). */
    var correction = 0f
        private set
    private var lastYaw = Float.NaN

    fun reset() { correction = 0f; lastYaw = Float.NaN }

    /** The corrected view rotation for [sensor]; [camera] = the camera's orientation in the same world, or null. */
    fun apply(sensor: Quat, camera: Quat?, dtS: Float): Quat {
        val corrected = (Quat.fromYaw(correction) * sensor).normalized()
        val yaw = corrected.yaw()
        val rate = if (lastYaw.isNaN() || dtS <= 0f) Float.MAX_VALUE else abs(PositionFusion.wrap(yaw - lastYaw)) / dtS
        lastYaw = yaw
        if (camera == null || rate > stillRadPerS || dtS <= 0f) return corrected
        val diff = PositionFusion.wrap(camera.yaw() - yaw)
        // A big difference is not drift (tracking just came back, or a recenter): leave it to them.
        if (abs(diff) > MAX_DRIFT_RAD) return corrected
        correction = PositionFusion.wrap(correction + diff * min(1f, followPerS * dtS))
        return (Quat.fromYaw(correction) * sensor).normalized()
    }

    companion object { const val MAX_DRIFT_RAD = 0.35f }
}

/**
 * Head position with no lag when you turn (DECISIONS 145). Turning your head moves your eyes (they sit in front
 * of and above the neck), and ARCore reports that movement ~60-100 ms late, so near things (the dock, a screen
 * at arm's length) swam a little with every turn. Here only the slow part (your body/neck moving) comes from
 * ARCore; the part caused by turning is worked out at once from the fast sensor rotation.
 */
object NeckModel {
    /** Neck pivot -> the phone camera/eyes, head-relative (metres): up and forward. */
    val NECK = Vec3(0f, 0.08f, -0.09f)

    /**
     * @param cameraPos ARCore's (eased) camera position in DeskVR's world.
     * @param cameraRot the camera's orientation for that position.
     * @param viewRot the fast sensor rotation the view uses now.
     */
    fun headPosition(cameraPos: Vec3, cameraRot: Quat, viewRot: Quat): Vec3 =
        cameraPos - cameraRot.rotate(NECK) + viewRot.rotate(NECK)
}
