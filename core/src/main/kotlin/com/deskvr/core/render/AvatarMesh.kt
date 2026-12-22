package com.deskvr.core.render

import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/**
 * The stand-in for you in third-person camera videos: the phone's camera looks outward and can't film you,
 * so the camera sees this instead. Built in the same pale, see-through style as the animated hands, from
 * the head tracking alone: a head wearing goggles, a neck and (in the [Style.HEAD_AND_SHOULDERS] look)
 * shoulders and an upper chest that fade out below, turning lazily after the head like a body does.
 *
 * Two meshes share one topology rule: [skin] (head, neck, shoulders) and [goggles] (the dark visor), each
 * interleaved position + normal, rebuilt by [build] without allocating.
 */
class AvatarMesh(val style: Style = Style.HEAD_AND_SHOULDERS) {
    enum class Style(val label: String) {
        HEAD_AND_SHOULDERS("Head, goggles and shoulders"),
        HEAD_ONLY("Floating head and hands"),
        NONE("Hands and screens only"),
    }

    val skin: SolidPart = SolidPrims.part(blobs = if (style == Style.NONE) 0 else 1 + (if (style == Style.HEAD_AND_SHOULDERS) 2 else 0),
        tubes = if (style == Style.HEAD_AND_SHOULDERS) 3 else 0)
    val goggles: SolidPart = SolidPrims.part(blobs = if (style == Style.NONE) 0 else 1, tubes = if (style == Style.NONE) 0 else 1)

    /** Body yaw (radians): follows the head's yaw lazily, as shoulders do. */
    var bodyYaw = Float.NaN
        private set
    /** Where the chest fades out (world y): the renderer fades the skin below it. */
    var fadeY = 0f
        private set
    var built = false
        private set

    /**
     * Rebuilds around the eyes at [eyes] looking with [headQ]. [dtSec] drives the body's lazy turn.
     */
    fun build(eyes: Vec3, headQ: Quat, dtSec: Float) {
        if (style == Style.NONE) { built = false; return }
        val yaw = headQ.yaw()
        bodyYaw = if (bodyYaw.isNaN()) yaw else {
            var d = yaw - bodyYaw
            while (d > PI) d -= (2 * PI).toFloat()
            while (d < -PI) d += (2 * PI).toFloat()
            // Shoulders turn only once the head has turned well past them, then catch up softly.
            val k = if (abs(d) > BODY_DEADZONE_RAD) (1f - kotlin.math.exp(-dtSec / 0.35f)) else 0f
            bodyYaw + (d - sign(d) * BODY_DEADZONE_RAD * 0.5f) * k
        }
        val hr = headQ.rotate(Vec3.RIGHT); val hu = headQ.rotate(Vec3.UP); val hf = headQ.rotate(Vec3.FORWARD)
        // The tracked point is between the eyes; the skull's centre is a little behind and above the nose line.
        val skull = eyes - hf * 0.075f + hu * 0.01f
        skin.begin(); goggles.begin()
        SolidPrims.blob(skin, skull, hr, hu, hf, 0.078f, 0.108f, 0.098f, 1f)
        // Goggles: a rounded box over the eyes, and a strap round the head.
        SolidPrims.blob(goggles, eyes + hf * 0.035f - hu * 0.005f, hr, hu, hf, 0.098f, 0.052f, 0.048f, 0.35f)
        SolidPrims.tube(goggles, skull - hr * 0.081f + hf * 0.01f, skull + hr * 0.081f + hf * 0.01f, 0.012f, 0.012f, around = hu)
        if (style == Style.HEAD_AND_SHOULDERS) {
            val br = Vec3(kotlin.math.cos(bodyYaw), 0f, -kotlin.math.sin(bodyYaw))
            val bf = Vec3(-kotlin.math.sin(bodyYaw), 0f, -kotlin.math.cos(bodyYaw))
            val neckTop = skull - hu * 0.07f
            // The neck base stays under the head even when you look down (no pivot at the eyes).
            val neckBase = Vec3(skull.x, skull.y - 0.2f, skull.z) - bf * 0.02f
            SolidPrims.tube(skin, neckTop, neckBase, 0.045f, 0.05f)
            val shoulderY = neckBase - Vec3(0f, 0.04f, 0f)
            val lS = shoulderY - br * 0.17f; val rS = shoulderY + br * 0.17f
            SolidPrims.tube(skin, lS, rS, 0.06f, 0.06f, around = Vec3.UP)
            SolidPrims.blob(skin, lS, br, Vec3.UP, bf, 0.065f, 0.065f, 0.065f, 1f)
            SolidPrims.blob(skin, rS, br, Vec3.UP, bf, 0.065f, 0.065f, 0.065f, 1f)
            SolidPrims.tube(skin, shoulderY, shoulderY - Vec3(0f, 0.34f, 0f), 0.15f, 0.13f, around = Vec3.UP, flatten = bf)
            fadeY = shoulderY.y - 0.2f
        } else fadeY = -1e4f
        built = true
    }

    companion object {
        const val FLOATS_PER_VERTEX = SolidPrims.FLOATS_PER_VERTEX
        private const val BODY_DEADZONE_RAD = 0.5f
    }
}
