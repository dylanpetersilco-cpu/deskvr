package com.deskvr.core

import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.ContentFit
import com.deskvr.core.screens.LayoutCodec
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.ScreenManipulator
import com.deskvr.core.screens.ScreenOrientation
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState
import com.deskvr.core.screens.WindowOps
import com.deskvr.core.screens.Workspaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class WorkspaceTest {
    private fun screen(pitch: Float = 0f, size: ScreenSize = ScreenSize.fromDiagonal(27f, 16f / 9f)) =
        ScreenState(1, ScreenKind.PC_MONITOR, ScreenPose(0f, pitch, 1.2f), size, source = "monitor:2")

    private fun near(a: Float, b: Float, eps: Float = 1e-3f) = assertTrue("$a vs $b", abs(a - b) < eps)

    @Test fun uprightScreenFacesHeadAndKeepsOldBasis() {
        val r = screen().rect
        near(r.normal.z, 1f); near(r.up.y, 1f)
    }

    @Test fun faceMeTiltPointsNormalAtTheHead() {
        // A screen 30 degrees above eye level, tilted to face you: its normal points back along the view line.
        val s = screen(pitch = 0.52f).copy(tilt = ScreenOrientation.FACE_ME.angles(ScreenPose(0f, 0.52f, 1.2f)).first)
        val r = s.rect
        val toHead = (-s.pose.center).normalized()
        near(r.normal.dot(toHead), 1f)
        // Still a proper rectangle: right and up are perpendicular unit vectors.
        near(r.right.dot(r.up), 0f); near(r.up.length(), 1f)
    }

    @Test fun leanBackTiltsTopAwayAndTurnRotatesAboutVertical() {
        val lean = screen().copy(tilt = ScreenOrientation.LEAN_RAD).rect
        assertTrue("top moves away (more -z)", lean.up.z < 0f)
        assertTrue("face points up a little", lean.normal.y > 0f)
        val turned = screen().copy(turn = ScreenOrientation.TURN_RAD).rect
        assertTrue("faces left", turned.normal.x < 0f)
        near(turned.up.y, 1f)
        assertEquals("turned screens are drawn flat", 0f, screen().copy(curved = true, turn = 0.3f).rect.curveRadius)
    }

    @Test fun orientCycleVisitsEveryPresetAndSkipsFaceMeAtEyeLevel() {
        var s = screen(pitch = 0.4f)
        val seen = mutableListOf(ScreenOrientation.of(s))
        repeat(5) { s = ScreenOrientation.next(s); seen += ScreenOrientation.of(s) }
        assertEquals(ScreenOrientation.entries + ScreenOrientation.UPRIGHT, seen)
        val eye = ScreenOrientation.next(screen(pitch = 0f))
        assertEquals(ScreenOrientation.LEAN_BACK, ScreenOrientation.of(eye))
    }

    @Test fun faceMeFollowsAMove() {
        val before = ScreenOrientation.next(screen(pitch = 0.4f))
        assertEquals(ScreenOrientation.FACE_ME, ScreenOrientation.of(before))
        val moved = before.copy(pose = before.pose.copy(pitch = -0.3f))
        near(ScreenOrientation.follow(before, moved).tilt, 0.3f)
    }

    @Test fun freeformCornerResizeChangesAspectOnlyWhenUnlocked() {
        val s = screen()
        // Pull the corner much wider than tall.
        val corner = s.rect.pointAt(s.rect.halfWidth * 1.5f, s.rect.halfHeight * 1.0f)
        val ray = Ray(Vec3.ZERO, corner.normalized())
        val locked = ScreenManipulator.resizeFromCorner(s, ray, lockAspect = s.aspectLocked)!!
        near(locked.aspect, s.size.aspect)
        val free = ScreenManipulator.resizeFromCorner(s.copy(aspectLocked = false), ray, lockAspect = false)!!
        assertTrue(free.aspect > s.size.aspect * 1.3f)
    }

    @Test fun cornerResizeWorksOnATiltedScreen() {
        val s = screen(pitch = 0.4f).copy(tilt = -0.4f)
        val corner = s.rect.pointAt(s.rect.halfWidth * 1.2f, s.rect.halfHeight * 1.2f)
        val size = ScreenManipulator.resizeFromCorner(s, Ray(Vec3.ZERO, corner.normalized()), lockAspect = true)!!
        near(size.diagonalIn, s.size.diagonalIn * 1.2f, 0.05f)
    }

    @Test fun contentFitLetterboxesWithoutStretching() {
        // 16:9 content on a square panel: full width, 9/16 of the height.
        val (sx, sy) = ContentFit.scale(1f, 16f / 9f)
        near(sx, 1f); near(sy, 9f / 16f)
        // Pillarbox the other way.
        val (px, py) = ContentFit.scale(32f / 9f, 16f / 9f)
        near(px, 0.5f); near(py, 1f)
        // Touch mapping: centre stays centre, the bars map to nothing, edges map to edges.
        assertEquals(0.5f to 0.5f, ContentFit.toContent(0.5f, 0.5f, 1f, 16f / 9f))
        assertNull(ContentFit.toContent(0.5f, 0.05f, 1f, 16f / 9f))
        val top = ContentFit.toContent(0.5f, 0.5f - 9f / 32f, 1f, 16f / 9f)!!
        near(top.second, 0f)
        assertEquals(1f to 1f, ContentFit.scale(Float.NaN, 1f))
    }

    @Test fun maximizeMakesA45InchScreenInFrontAndIsRecognised() {
        val m = WindowOps.maximized(screen(pitch = 0.5f).copy(tilt = 0.2f, minimized = true), headYaw = 0.7f, headPitch = 0.1f)
        near(m.size.diagonalIn, 45f, 0.01f)
        near(m.pose.yaw, 0.7f); near(m.pose.distance, 1.1f)
        assertEquals(0f, m.tilt); assertFalse(m.minimized)
        assertTrue(WindowOps.isMaximized(m))
        assertFalse(WindowOps.isMaximized(screen()))
        assertTrue(WindowOps.showAll(listOf(screen().copy(minimized = true))).none { it.minimized })
    }

    @Test fun layoutV2RoundTripsOrientationLockAndMinimized() {
        val s = screen(pitch = 0.3f).copy(tilt = -0.3f, turn = 0.2f, aspectLocked = false, minimized = true, source = "a|b%c")
        val back = LayoutCodec.decode(LayoutCodec.encode(listOf(s))).single()
        near(back.tilt, -0.3f); near(back.turn, 0.2f)
        assertFalse(back.aspectLocked); assertTrue(back.minimized)
        assertEquals("a|b%c", back.source)
    }

    @Test fun layoutV1StillDecodes() {
        val v1 = "deskvr-layout-v1\nPC_MONITOR|0.1|0.0|1.2|23.5|13.2|0|1600|900|monitor:3\n"
        val s = LayoutCodec.decode(v1).single()
        assertEquals("monitor:3", s.source)
        assertTrue(s.aspectLocked); assertFalse(s.minimized); assertEquals(0f, s.tilt)
    }

    @Test fun workspaceSummary() {
        val a = screen(); val b = screen().copy(kind = ScreenKind.BROWSER, source = "https://example.com")
        assertEquals("2 PC + 1 web", Workspaces.summary(LayoutCodec.encode(listOf(a, a.copy(id = 2), b))))
        assertEquals("Empty", Workspaces.summary(""))
        assertNotNull(Workspaces.slotName(0))
    }
}
