package com.deskvr.core

import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandGeometry
import com.deskvr.core.hand.HandProjector
import com.deskvr.core.hand.Handedness
import com.deskvr.core.hand.ImageMapping
import com.deskvr.core.hand.Intrinsics
import com.deskvr.core.hand.PointerRay
import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class ProjectionTest {
    private val k = Intrinsics.fromHorizontalFov(70f, 640, 480)

    @Test fun centerPixelLooksStraightAhead() {
        val r = k.pixelToRay(320f, 240f)
        assertEquals(0f, r.x, 1e-6f); assertEquals(0f, r.y, 1e-6f); assertEquals(-1f, r.z, 1e-6f)
    }

    @Test fun rightAndUpPixelsMapToRightAndUp() {
        val r = k.pixelToRay(640f, 0f)
        assertTrue(r.x > 0f && r.y > 0f && r.z < 0f)
        // Right edge is at half the horizontal FOV.
        val edge = k.pixelToRay(640f, 240f)
        val angle = Math.toDegrees(kotlin.math.atan2(edge.x.toDouble(), -edge.z.toDouble()))
        assertEquals(35.0, angle, 1e-3)
    }

    @Test fun depthFromPalmWidth() {
        // Palm 0.085 m seen at 0.5 m spans fx*0.085/0.5 px.
        val px = k.fx * 0.085f / 0.5f
        assertEquals(0.5f, k.depthFromSize(px, 0.085f), 1e-4f)
        val p = k.pixelToPoint(320f, 240f, 0.5f)
        assertEquals(0f, p.x, 1e-6f); assertEquals(0f, p.y, 1e-6f); assertEquals(-0.5f, p.z, 1e-6f)
    }

    @Test fun intrinsicsFromPhysicalSensor() {
        // 4:3 sensor 6.4x4.8 mm, 5.4 mm lens, 640x480 image.
        val i = Intrinsics.fromPhysical(5.4f, 6.4f, 4.8f, 640, 480)
        assertEquals(540f, i.fx, 1e-3f)
        // 16:9 image crops height, keeps full width.
        val j = Intrinsics.fromPhysical(5.4f, 6.4f, 4.8f, 1280, 720)
        assertEquals(1080f, j.fx, 1e-3f)
    }

    @Test fun rotationMappingOfNormalisedPoints() {
        assertEquals(Pair(1f, 0f), ImageMapping.toUpright(0f, 0f, 90))
        assertEquals(Pair(1f, 1f), ImageMapping.toUpright(1f, 0f, 90))
        assertEquals(Pair(1f, 1f), ImageMapping.toUpright(0f, 0f, 180))
        assertEquals(Pair(0f, 1f), ImageMapping.toUpright(0f, 0f, 270))
        assertEquals(Pair(0.25f, 0.75f), ImageMapping.toUpright(0.25f, 0.75f, 0))
        assertEquals(Pair(480, 640), ImageMapping.uprightSize(640, 480, 90))
    }

    @Test fun intrinsicsRotateConsistentlyWithPoints() {
        val raw = Intrinsics(500f, 520f, 300f, 200f, 640, 480)
        val up = raw.rotated(90)
        // Principal point must map like any other point.
        val (nx, ny) = ImageMapping.toUpright(300f / 640, 200f / 480, 90)
        assertEquals(nx * up.width, up.cx, 1e-3f)
        assertEquals(ny * up.height, up.cy, 1e-3f)
        assertEquals(520f, up.fx, 1e-6f)
    }

    @Test fun handednessIsSwappedForUnmirroredRearCamera() {
        assertEquals(Hand.RIGHT, Handedness.actualHand("Left", imageMirrored = false))
        assertEquals(Hand.LEFT, Handedness.actualHand("Right", imageMirrored = false))
        assertEquals(Hand.LEFT, Handedness.actualHand("Left", imageMirrored = true))
        assertEquals(Hand.RIGHT, Handedness.actualHand("Right", imageMirrored = true))
    }

    @Test fun palmFacingUsesHandedness() {
        assertTrue(HandGeometry.palmFacesCamera(HandFixtures.openPalm(Hand.RIGHT)))
        assertTrue(HandGeometry.palmFacesCamera(HandFixtures.openPalm(Hand.LEFT)))
        // A right hand labelled as left (back of hand geometry) is not palm-facing.
        val h = HandFixtures.openPalm(Hand.RIGHT)
        val asLeft = com.deskvr.core.hand.HandLandmarks(h.xyz, Hand.LEFT, h.imageWidth, h.imageHeight)
        assertTrue(!HandGeometry.palmFacesCamera(asLeft))
    }

    @Test fun projectorPlacesHandInFrontAndRotatesWithHead() {
        val proj = HandProjector(k, 0.085f, Vec3.ZERO)
        val h = HandFixtures.openPalm()
        val depth = proj.palmDepth(h)
        assertTrue(depth > 0.1f && depth < 2f)
        val world = proj.landmarksInWorld(h, Quat.IDENTITY)
        assertTrue(world[0].z < 0f)
        // Head turned 90 degrees left: hand ends up on the left (-X).
        val turned = proj.landmarksInWorld(h, Quat.fromYaw((PI / 2).toFloat()))
        assertTrue(turned[0].x < -0.1f)
    }

    @Test fun pointerRayGoesFromShoulderThroughFingertip() {
        val s = PointerRay.shoulderPoint(Hand.RIGHT, 0f, 0.18f, -0.3f)
        assertEquals(0.18f, s.x, 1e-6f)
        val tip = Vec3(0.2f, -0.1f, -0.5f)
        val ray = PointerRay.build(s, tip)!!
        assertEquals(tip, ray.origin)
        assertTrue(ray.direction.z < 0f && ray.direction.y > 0f)
        assertEquals(1f, ray.direction.length(), 1e-5f)
    }
}
