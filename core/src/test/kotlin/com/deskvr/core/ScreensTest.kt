package com.deskvr.core

import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.AspectPreset
import com.deskvr.core.screens.ContentResolution
import com.deskvr.core.screens.ContentSizing
import com.deskvr.core.screens.LayoutCodec
import com.deskvr.core.screens.LayoutEngine
import com.deskvr.core.screens.ResizeMode
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.ScreenLimits
import com.deskvr.core.screens.ScreenManipulator
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState
import com.deskvr.core.screens.SizePresets
import com.deskvr.core.screens.SnapLayout
import com.deskvr.core.screens.WorldRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ScreensTest {
    private fun screen(id: Int, yaw: Float = 0f, size: ScreenSize = ScreenSize.fromDiagonal(32f, 16f / 9f), kind: ScreenKind = ScreenKind.BROWSER) =
        ScreenState(id, kind, ScreenPose(yaw, 0f, 1.2f), size)

    // ---- ray vs rectangle ----
    @Test fun rayHitsCentreOfScreenAhead() {
        val r = WorldRect.forScreen(ScreenPose(0f, 0f, 1.2f), ScreenSize.fromDiagonal(32f, 16f / 9f), false)
        val hit = r.intersect(Ray(Vec3.ZERO, Vec3(0f, 0f, -1f)))!!
        assertEquals(1.2f, hit.t, 1e-5f)
        assertEquals(0.5f, hit.u, 1e-5f); assertEquals(0.5f, hit.v, 1e-5f)
    }

    @Test fun uvCornersAreOriented() {
        val size = ScreenSize(40f, 20f)
        val r = WorldRect.forScreen(ScreenPose(0f, 0f, 1f), size, false)
        // Aim at the top-left corner region: u small, v small.
        val target = Vec3(-size.widthM / 2f * 0.9f, size.heightM / 2f * 0.9f, -1f)
        val hit = r.intersect(Ray(Vec3.ZERO, target.normalized()))!!
        assertTrue(hit.u < 0.1f && hit.v < 0.1f)
    }

    @Test fun rayMissesBesideAndBehind() {
        val r = WorldRect.forScreen(ScreenPose(0f, 0f, 1.2f), ScreenSize(20f, 12f), false)
        assertNull(r.intersect(Ray(Vec3.ZERO, Vec3(1f, 0f, -1f).normalized())))
        assertNull(r.intersect(Ray(Vec3.ZERO, Vec3(0f, 0f, 1f))))
        assertNull(r.intersect(Ray(Vec3.ZERO, Vec3(1f, 0f, 0f))))
        // Margin makes a near-miss grabbable.
        val near = Vec3(r.halfWidth + 0.01f, 0f, -1.2f).normalized()
        assertNull(r.intersect(Ray(Vec3.ZERO, near)))
        assertNotNull(r.intersect(Ray(Vec3.ZERO, near), margin = 0.03f))
    }

    @Test fun rayHitsYawedScreen() {
        val pose = ScreenPose(Math.toRadians(60.0).toFloat(), 0f, 2f)
        val r = WorldRect.forScreen(pose, ScreenSize(30f, 20f), false)
        val hit = r.intersect(Ray(Vec3.ZERO, pose.direction))!!
        assertEquals(2f, hit.t, 1e-4f); assertEquals(0.5f, hit.u, 1e-4f)
    }

    @Test fun curvedScreenHitAndSurfaceAgree() {
        val pose = ScreenPose(0.3f, 0f, 1.5f)
        // forScreen never curves (DECISIONS 140); the curved geometry itself still has to agree.
        assertEquals(0f, WorldRect.forScreen(pose, ScreenSize(45f, 20f), curved = true).curveRadius, 0f)
        val f = WorldRect.forScreen(pose, ScreenSize(45f, 20f), curved = false)
        val r = WorldRect(f.center, f.right, f.up, f.halfWidth, f.halfHeight, curveRadius = pose.distance)
        for (lx in listOf(-0.4f, 0f, 0.25f)) {
            val p = r.pointAt(lx, 0.1f)
            // Surface stays at the curve radius from the head (axis at origin).
            assertEquals(1.5f, kotlin.math.sqrt(p.x * p.x + p.z * p.z), 1e-4f)
            val hit = r.intersect(Ray(Vec3.ZERO, p.normalized()))!!
            assertEquals(lx, hit.localX, 1e-3f)
            assertEquals(0.1f, hit.localY, 1e-3f)
        }
        // Positive local x is on the screen's right.
        assertTrue((r.pointAt(0.3f, 0f) - r.center).dot(r.right) > 0f)
    }

    // ---- size clamping: phone (5 in diagonal) to 50 in ----
    @Test fun requiredSizesAreSupported() {
        val strip = ScreenSize.clamp(ScreenSize(10f, 30f), lockAspect = true)
        assertEquals(10f, strip.widthIn, 1e-4f); assertEquals(30f, strip.heightIn, 1e-4f)
        val s24 = ScreenSize.fromDiagonal(24f, 16f / 9f)
        assertEquals(24f, s24.diagonalIn, 1e-3f)
        val s50 = ScreenSize.fromDiagonal(50f, 16f / 9f)
        assertEquals(50f, s50.diagonalIn, 1e-3f)
        val portrait = ScreenSize.clamp(ScreenSize(20f, 35f), lockAspect = true)
        assertEquals(20f, portrait.widthIn, 1e-4f); assertEquals(35f, portrait.heightIn, 1e-4f)
    }

    @Test fun sizesRunFromPhoneTo110Inches() {
        // A 6 in phone-sized panel and a 45 in monitor are both reachable with the aspect kept.
        val phone = ScreenSize.fromDiagonal(6f, 9f / 19.5f)
        assertEquals(6f, phone.diagonalIn, 1e-3f)
        val big45 = ScreenSize.fromDiagonal(45f, 21f / 9f)
        assertEquals(45f, big45.diagonalIn, 1e-3f)
        // Too big: scaled down uniformly, aspect kept.
        // Max doubled on 12 Dec (Dylan): 100 in per side, 110 in diagonal.
        assertEquals(80f, ScreenSize.clamp(ScreenSize(80f, 45f), lockAspect = true).widthIn, 1e-3f)
        val big = ScreenSize.clamp(ScreenSize(160f, 90f), lockAspect = true)
        assertTrue(big.widthIn <= 100f + 1e-4f && big.diagonalIn <= 110f + 1e-3f)
        assertEquals(160f / 90f, big.aspect, 1e-3f)
        // Too small: grown to the 5 in diagonal, aspect kept.
        val tiny = ScreenSize.clamp(ScreenSize(2.4f, 1.8f), lockAspect = true)
        assertEquals(5f, tiny.diagonalIn, 1e-3f); assertEquals(2.4f / 1.8f, tiny.aspect, 1e-3f)
        // Impossible aspect (100:1) falls back to per-side clamping.
        val odd = ScreenSize.clamp(ScreenSize(200f, 2f), lockAspect = true)
        assertEquals(100f, odd.widthIn, 1e-4f); assertEquals(2f, odd.heightIn, 1e-4f)
        val free = ScreenSize.clamp(ScreenSize(30f, 0.5f), lockAspect = false)
        assertEquals(30f, free.widthIn, 1e-4f); assertEquals(2f, free.heightIn, 1e-4f)
    }

    @Test fun smallScreensKeepAUsableResolution() {
        val r = ContentSizing.forSize(ScreenSize.fromDiagonal(6f, 16f / 9f))
        assertTrue(minOf(r.width, r.height) >= 718)
    }

    @Test fun presetsRotateAndCycle() {
        val s = ScreenSize.fromDiagonal(32f, 16f / 9f)
        assertTrue(s.rotated().isPortrait)
        assertEquals(45f, SizePresets.next(s).diagonalIn, 0.5f)
        assertEquals(70f, SizePresets.next(ScreenSize.fromDiagonal(50f, 16f / 9f)).diagonalIn, 0.5f)
        assertEquals(6f, SizePresets.next(ScreenSize.fromDiagonal(90f, 16f / 9f)).diagonalIn, 0.5f)
        val wide = SizePresets.withAspect(s, AspectPreset.R21_9)
        assertEquals(21f / 9f, wide.aspect, 1e-3f)
        assertEquals(s, SizePresets.withAspect(s, AspectPreset.FREE))
    }

    @Test fun contentResolutionDensityAndCap() {
        val r32 = ContentSizing.forSize(ScreenSize.fromDiagonal(32f, 16f / 9f))
        assertEquals(1920, r32.width); assertEquals(1080, r32.height)
        val r50 = ContentSizing.forSize(ScreenSize.fromDiagonal(50f, 16f / 9f))
        assertTrue(r50.width <= 2560 && r50.height <= 1440)
        val zoomed = ContentSizing.onResize(ResizeMode.ZOOM, ScreenSize.fromDiagonal(50f, 16f / 9f), r32)
        assertEquals(r32, zoomed)
        val reflowed = ContentSizing.onResize(ResizeMode.REFLOW, ScreenSize.fromDiagonal(24f, 16f / 9f), r32)
        assertTrue(reflowed.width < r32.width)
        val rotZoom = ContentSizing.onResize(ResizeMode.ZOOM, ScreenSize.fromDiagonal(32f, 9f / 16f), r32)
        assertEquals(ContentResolution(1080, 1920), rotZoom)
    }

    // ---- layouts ----
    @Test fun arcHasNoOverlapAndIsCentred() {
        val screens = (1..3).map { screen(it) }
        val laid = LayoutEngine.arc(screens, 0f, 1.2f)
        assertEquals(0f, laid[1].pose.yaw, 1e-4f)
        assertTrue(laid[0].pose.yaw > laid[1].pose.yaw) // first is left
        for (i in laid.indices) for (j in i + 1 until laid.size) assertFalse(LayoutEngine.overlaps(laid[i], laid[j]))
    }

    @Test fun snapRowOfThree() {
        val screens = (1..3).map { screen(it, yaw = it * 0.1f) }
        val laid = LayoutEngine.snap(screens, SnapLayout.ROW_OF_3, 0.5f, 1.2f)
        assertEquals(3, laid.size)
        assertTrue(laid.all { abs(it.pose.pitch) < 1e-5f })
        assertEquals(0.5f, laid.map { it.pose.yaw }.average().toFloat(), 1e-3f)
        for (i in laid.indices) for (j in i + 1 until laid.size) assertFalse(LayoutEngine.overlaps(laid[i], laid[j]))
    }

    @Test fun snapGrid2x2() {
        val laid = LayoutEngine.snap((1..4).map { screen(it) }, SnapLayout.GRID_2X2, 0f, 1.2f)
        assertEquals(2, laid.count { it.pose.pitch > 0f })
        assertEquals(2, laid.count { it.pose.pitch < 0f })
        // Rows don't overlap vertically.
        val top = laid.first { it.pose.pitch > 0f }
        val bottomEdgeOfTop = top.pose.center.y - top.size.heightM / 2f
        val bottom = laid.first { it.pose.pitch < 0f }
        val topEdgeOfBottom = bottom.pose.center.y + bottom.size.heightM / 2f
        assertTrue(bottomEdgeOfTop > topEdgeOfBottom)
    }

    @Test fun snapCenterPlusSides() {
        val laid = LayoutEngine.snap((1..3).map { screen(it) }, SnapLayout.CENTER_PLUS_SIDES, 0f, 1.5f)
        val centre = laid.minByOrNull { abs(it.pose.yaw) }!!
        assertFalse(centre.size.isPortrait)
        assertEquals(2, laid.count { it.size.isPortrait })
        for (i in laid.indices) for (j in i + 1 until laid.size) assertFalse(LayoutEngine.overlaps(laid[i], laid[j]))
    }

    @Test fun gatherBringsScreensInFrontOfGaze() {
        val screens = listOf(screen(1, yaw = 2.5f), screen(2, yaw = -2f), screen(3, yaw = 3f))
        val laid = LayoutEngine.gather(screens, headYaw = 1f, distance = 1.2f)
        assertEquals(1f, laid.map { it.pose.yaw }.average().toFloat(), 1e-3f)
        assertTrue(laid.all { abs(LayoutEngine.wrapAngle(it.pose.yaw - 1f)) < 1.2f })
    }

    @Test fun webScreenCap() {
        val four = (1..4).map { screen(it) }
        assertFalse(ScreenLimits.canAdd(four, ScreenKind.YOUTUBE))
        assertTrue(ScreenLimits.canAdd(four, ScreenKind.PC_MONITOR))
    }

    // ---- manipulation ----
    @Test fun dragFollowsRayAndDepth() {
        val start = ScreenPose(0f, 0f, 1.2f)
        val d0 = Vec3(0f, 0f, -1f)
        val d1 = ScreenPose(0.3f, 0.1f, 1f).direction
        val moved = ScreenManipulator.drag(start, d0, 0.4f, d1, 0.5f, 3f)
        assertEquals(0.3f, moved.yaw, 1e-4f); assertEquals(0.1f, moved.pitch, 1e-4f)
        assertEquals(1.5f, moved.distance, 1e-4f)
        val far = ScreenManipulator.drag(start, d0, 0.4f, d0, 2f, 3f)
        assertEquals(4f, far.distance, 1e-6f) // clamped
        val near = ScreenManipulator.drag(start, d0, 0.4f, d0, 0f, 3f)
        assertEquals(0.5f, near.distance, 1e-6f)
    }

    @Test fun cornerResizeKeepsAspectAndClamps() {
        val s = screen(1)
        // Point at a spot 0.4 m right, 0.1 m up on the screen plane at 1.2 m.
        val ray = Ray(Vec3.ZERO, Vec3(0.4f, 0.1f, -1.2f).normalized())
        val locked = ScreenManipulator.resizeFromCorner(s, ray, lockAspect = true)!!
        assertEquals(s.size.aspect, locked.aspect, 1e-3f)
        val free = ScreenManipulator.resizeFromCorner(s, ray, lockAspect = false)!!
        assertEquals(0.8f / 0.0254f, free.widthIn, 0.05f)
        assertEquals(0.2f / 0.0254f, free.heightIn, 0.05f) // 0.2 m = 7.9 in: freeform, any height down to 2 in
    }

    @Test fun twoHandScale() {
        val s = ScreenSize.fromDiagonal(32f, 16f / 9f)
        assertEquals(43f, ScreenManipulator.twoHandScale(s, 0.3f, 0.3f * 43f / 32f).diagonalIn, 0.05f)
        assertTrue(ScreenManipulator.twoHandScale(s, 0.1f, 1f).widthIn <= ScreenSize.MAX_SIDE_IN)
    }

    // ---- persistence ----
    @Test fun layoutCodecRoundTrip() {
        val screens = listOf(
            screen(1).copy(source = "https://example.com/a|b%c", curved = true),
            screen(2, yaw = -0.4f, kind = ScreenKind.PC_MONITOR).copy(source = "2"),
        )
        val decoded = LayoutCodec.decode(LayoutCodec.encode(screens))
        assertEquals(2, decoded.size)
        assertEquals(screens[0].source, decoded[0].source)
        assertTrue(decoded[0].curved)
        assertEquals(screens[1].pose, decoded[1].pose)
        assertEquals(ScreenKind.PC_MONITOR, decoded[1].kind)
        assertTrue(LayoutCodec.decode("garbage").isEmpty())
    }
}
