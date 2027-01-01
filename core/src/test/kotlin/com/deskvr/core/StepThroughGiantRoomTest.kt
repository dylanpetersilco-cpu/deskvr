package com.deskvr.core

import com.deskvr.core.math.Vec3
import com.deskvr.core.room.RoomOutline
import com.deskvr.core.screens.GiantMode
import com.deskvr.core.screens.PushDetector
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.StepThrough
import com.deskvr.core.screens.WorldRect
import com.deskvr.core.screens.palmAtSurface
import kotlin.math.abs
import org.junit.Assert
import org.junit.Test

private fun assertTrue(c: Boolean, msg: String = "") = Assert.assertTrue(msg, c)
private fun assertFalse(c: Boolean) = Assert.assertFalse(c)
private fun assertEquals(e: Any?, a: Any?) = Assert.assertEquals(e, a)
private fun assertEquals(e: Float, a: Float, d: Float) = Assert.assertEquals(e, a, d)
private fun assertNull(a: Any?) = Assert.assertNull(a)
private fun <T : Any> assertNotNull(a: T?): T { Assert.assertNotNull(a); return a!! }

class StepThroughGiantRoomTest {
    private fun screen(): WorldRect {
        val pose = ScreenPose(0f, 0f, 1.2f)
        return WorldRect(pose.center, pose.right, pose.up, 0.354f, 0.2f)
    }

    // ------------------------------------------------------------------ giant mode

    @Test fun spreadingHandsGrowsTheScreensAndSqueezingShrinksThem() {
        val g = GiantMode()
        assertTrue(g.update(Vec3(-0.1f, 0f, -0.4f), Vec3(0.1f, 0f, -0.4f)))
        g.update(Vec3(-0.4f, 0f, -0.4f), Vec3(0.4f, 0f, -0.4f))       // 4x the spread
        assertTrue(g.target > 15f, "target ${g.target}")
        repeat(200) { g.step(16f, false) }
        val big = g.scaled(screen())
        assertTrue(big.halfWidth * 2 > 10f, "a 32-inch screen goes past 10 m wide: ${big.halfWidth * 2}")
        assertTrue(big.center.length() > 10f && big.center.length() < 14f)
        g.update(null, null)
        assertEquals(GiantMode.MAX_SCALE, g.target)                       // stays big after letting go

        // Squeeze to the bottom: a phone in your palm, not inside your head.
        g.update(Vec3(-0.3f, 0f, -0.4f), Vec3(0.3f, 0f, -0.4f))
        g.update(Vec3(-0.01f, 0f, -0.4f), Vec3(0.02f, 0f, -0.4f))
        g.update(null, null)
        repeat(300) { g.step(16f, false) }
        val tiny = g.scaled(screen())
        assertTrue(tiny.halfWidth * 2 < 0.10f, "phone-sized: ${tiny.halfWidth * 2}")
        assertTrue(tiny.center.length() >= GiantMode.MIN_DISTANCE_M - 1e-4f)
    }

    @Test fun nearNormalSnapsBackToExactlyNormal() {
        val g = GiantMode()
        g.update(Vec3(-0.2f, 0f, 0f), Vec3(0.2f, 0f, 0f))
        g.update(Vec3(-0.21f, 0f, 0f), Vec3(0.21f, 0f, 0f))
        g.update(null, null)
        assertEquals(1f, g.target)
        repeat(100) { g.step(16f, false) }
        assertEquals(screen(), g.scaled(screen()))
        assertFalse(g.active)
    }

    @Test fun oneHandAloneIsNotAGesture() {
        val g = GiantMode()
        assertFalse(g.update(Vec3(0f, 0f, -0.4f), null))
        assertFalse(g.gesturing)
    }

    // ------------------------------------------------------------------ push into a screen

    @Test fun aQuickReachHeldAtFullStretchOpensTheScreen() {
        val p = PushDetector()
        var t = 0L
        assertNull(p.update(t, true, 7, 0.4f))
        t += 150; assertNull(p.update(t, true, 7, 0.7f))
        t += 150; assertNull(p.update(t, true, 7, 0.92f))
        var fired: Int? = null
        while (fired == null && t < 2000) { t += 33; fired = p.update(t, true, 7, 0.93f) }
        assertEquals(7, fired)
        assertTrue(t in 700L..1000L, "opens after the hold, not at once: $t")
    }

    @Test fun aReachThatBecomesAFistNeverOpens() {
        val p = PushDetector()
        var t = 0L
        p.update(t, true, 3, 0.3f); t += 200
        p.update(t, true, 3, 0.95f); t += 200
        assertNull(p.update(t, false, 3, 0.95f))      // fist formed mid-hold
        repeat(40) { t += 33; assertNull(p.update(t, false, 3, 0.95f)) }
    }

    @Test fun aHandResting_atFullStretchWithoutAPushNeverOpens() {
        val p = PushDetector()
        var t = 0L
        repeat(100) { t += 33; assertNull(p.update(t, true, 3, 0.95f)) }
    }

    @Test fun palmOnTheSurfaceCountsWhenYouWalkedUp() {
        val r = screen()
        assertTrue(palmAtSurface(r.center + r.normal * 0.02f, r))
        assertTrue(palmAtSurface(r.center - r.normal * 0.1f, r))
        assertFalse(palmAtSurface(r.center + r.normal * 0.3f, r))
        assertFalse(palmAtSurface(r.center + r.right * 0.5f, r))
    }

    // ------------------------------------------------------------------ the doorway

    @Test fun doorwayOpensInFrontOfYouAndLeaningThroughTakesYouInAndBackOutShrinksIt() {
        val s = StepThrough()
        val head = Vec3.ZERO
        s.open(1, screen(), head, 16f / 9f)
        var ev = StepThrough.Event.NONE
        repeat(60) { if (ev == StepThrough.Event.NONE) ev = s.step(16f, head, true, false) }
        assertEquals(StepThrough.Event.OPENED, ev)
        val door = assertNotNull(s.door)
        assertTrue(abs(door.center.z + StepThrough.DOOR_DISTANCE_M) < 1e-4f)
        assertTrue(door.normal.z > 0.99f, "faces you")
        // Lean 40 cm forward: through.
        assertEquals(StepThrough.Event.STEPPED_IN, s.step(16f, Vec3(0f, -0.05f, -0.40f), true, false))
        assertEquals(0f, s.othersAlpha())
        // A small wobble at the doorway doesn't flip you back out.
        assertEquals(StepThrough.Event.NONE, s.step(16f, Vec3(0f, 0f, -0.30f), true, false))
        // Lean back: it shrinks back to the window.
        assertEquals(StepThrough.Event.STEPPED_OUT, s.step(16f, Vec3(0f, 0f, 0f), true, false))
        repeat(60) { ev = s.step(16f, Vec3.ZERO, true, false) }
        assertFalse(s.active)
    }

    @Test fun walkingPastTheDoorwayOutsideItsFrameIsNotGoingThrough() {
        val s = StepThrough()
        s.open(1, screen(), Vec3.ZERO, 16f / 9f)
        repeat(60) { s.step(16f, Vec3.ZERO, true, false) }
        assertEquals(StepThrough.Event.NONE, s.step(16f, Vec3(1.2f, 0f, -0.5f), true, false))
        assertFalse(s.inside)
    }

    @Test fun withoutPositionTrackingAButtonStepsInAndOut() {
        val s = StepThrough()
        s.open(1, screen(), Vec3.ZERO, 16f / 9f)
        repeat(60) { s.step(16f, Vec3.ZERO, false, false) }
        s.stepIn(); assertTrue(s.inside)
        assertEquals(StepThrough.Event.NONE, s.step(16f, Vec3.ZERO, false, false))
        s.stepOut(); assertEquals(StepThrough.State.CLOSING, s.state)
    }

    @Test fun theWindowGrowsSmoothlyIntoTheDoorway() {
        val s = StepThrough()
        val r = screen()
        s.open(4, r, Vec3.ZERO, 16f / 9f)
        assertTrue(s.rectFor(4, r)!!.center.distanceTo(r.center) < 1e-5f)
        repeat(20) { s.step(16f, Vec3.ZERO, true, false) }
        val mid = s.rectFor(4, r)!!
        assertTrue(mid.center.z > -1.2f && mid.center.z < -StepThrough.DOOR_DISTANCE_M)
        assertNull(s.rectFor(5, r))
    }

    @Test fun twoToOnePicturesPlayAsFull360AndOthersAsAFrontSky() {
        assertEquals(StepThrough.SkyMode.FULL_360, StepThrough.guessMode(3840f / 1920f))
        assertEquals(StepThrough.SkyMode.FRONT, StepThrough.guessMode(16f / 9f))
        // Straight ahead is the middle of the picture either way.
        val c = StepThrough.skyUv(Vec3(0f, 0f, -1f), StepThrough.SkyMode.FULL_360, 2f)!!
        assertEquals(0.5f, c.first, 1e-4f); assertEquals(0.5f, c.second, 1e-4f)
        val f = StepThrough.skyUv(Vec3(0f, 0f, -1f), StepThrough.SkyMode.FRONT, 16f / 9f)!!
        assertEquals(0.5f, f.first, 1e-4f)
        // Behind you: the 360 picture's seam; the front sky has nothing there.
        assertNotNull(StepThrough.skyUv(Vec3(0f, 0f, 1f), StepThrough.SkyMode.FULL_360, 2f))
        assertNull(StepThrough.skyUv(Vec3(0f, 0f, 1f), StepThrough.SkyMode.FRONT, 16f / 9f))
        // Looking right moves right in the picture, looking up moves up.
        val r = StepThrough.skyUv(Vec3(0.5f, 0f, -1f), StepThrough.SkyMode.FRONT, 16f / 9f)!!
        val u = StepThrough.skyUv(Vec3(0f, 0.5f, -1f), StepThrough.SkyMode.FRONT, 16f / 9f)!!
        assertTrue(r.first > 0.5f); assertTrue(u.second < 0.5f)
        // A 16:9 front sky is 100 degrees tall and ~178 wide.
        val (w, h) = StepThrough.frontSkySize(16f / 9f)
        assertEquals(100f, Math.toDegrees(h.toDouble()).toFloat(), 0.1f)
        assertEquals(177.8f, Math.toDegrees(w.toDouble()).toFloat(), 0.5f)
    }

    // ------------------------------------------------------------------ room rebuilt

    private fun quad(y: Float, x0: Float, x1: Float, z0: Float, z1: Float) =
        listOf(Vec3(x0, y, z0), Vec3(x1, y, z0), Vec3(x1, y, z1), Vec3(x0, y, z1))

    @Test fun floorDeskAndWallAreSortedAndOutlined() {
        val room = RoomOutline()
        room.setSurfaces(listOf(
            RoomOutline.Surface(1, quad(-1.2f, -2f, 2f, -2f, 1f), Vec3.UP, true),
            RoomOutline.Surface(2, quad(-0.45f, -0.6f, 0.6f, -0.9f, -0.3f), Vec3.UP, true),
            RoomOutline.Surface(3, listOf(Vec3(-2f, -1.2f, -2f), Vec3(2f, -1.2f, -2f), Vec3(2f, 1.2f, -2f), Vec3(-2f, 1.2f, -2f)), Vec3(0f, 0f, 1f), false),
        ))
        assertEquals(-1.2f, room.floorY()!!, 1e-4f)
        val lines = room.lines()
        assertTrue(lines[RoomOutline.Kind.FLOOR]!!.size > 8)
        val desk = lines[RoomOutline.Kind.TABLE]!!
        assertTrue(desk.size >= 8)
        assertTrue(desk.all { abs(it.y + 0.45f) < 1e-4f && it.x in -0.6001f..0.6001f && it.z in -0.9001f..-0.2999f }, "desk grid stays inside the desk")
        assertTrue(lines[RoomOutline.Kind.WALL]!!.isNotEmpty())
    }

    @Test fun aChairSeenAFewTimesBecomesWireBoxesButOneStrayPointDoesNot() {
        val room = RoomOutline()
        room.setSurfaces(listOf(RoomOutline.Surface(1, quad(-1.2f, -2f, 2f, -2f, 1f), Vec3.UP, true)))
        val chair = ArrayList<Vec3>()
        for (x in 0..3) for (y in 0..5) chair += Vec3(0.5f + x * 0.08f, -1.1f + y * 0.08f, -0.5f)
        val before = room.version
        repeat(RoomOutline.MIN_HITS) { room.addPoints(chair, Vec3.ZERO, 1000L) }
        room.addPoints(listOf(Vec3(-1f, 0.5f, -1f)), Vec3.ZERO, 1000L)
        assertTrue(room.version > before)
        val obj = room.lines()[RoomOutline.Kind.OBJECT]!!
        assertTrue(obj.isNotEmpty())
        assertTrue(obj.none { it.x < 0f }, "the stray point isn't drawn")
        // Shared edges once: fewer than 12 per box.
        assertTrue(obj.size / 2 < room.solidVoxelCount * 12)
    }

    /**
     * DECISIONS 144, the 31 Dec recording: a mass of magenta boxes round the dock and screens. Replays a hand
     * sweeping to and fro 0.4 m in front of the camera (as when pinching the dock) while the camera also sees a
     * wall 2.5 m away, at the real rate of four depth reads a second for 20 s.
     */
    @Test fun yourOwnHandsLeaveNoCloudOfBoxes() {
        val room = RoomOutline()
        val wall = (0..20).flatMap { i -> (0..10).map { j -> Vec3(-1f + i * 0.1f, -0.5f + j * 0.1f, -2.5f) } }
        var near = 0
        for (read in 0 until 80) {
            val hx = -0.3f + 0.6f * ((read % 10) / 9f)
            val hand = (0..6).flatMap { i -> (0..4).map { j -> Vec3(hx + i * 0.02f, -0.2f + j * 0.02f, -0.4f) } }
            room.addPoints(hand + wall, Vec3.ZERO, read * 250L)
        }
        val obj = room.lines()[RoomOutline.Kind.OBJECT].orEmpty()
        near = obj.count { it.length() < 0.7f } / 2
        println("Room outline, hand sweep 20 s: $near box edges at arm's length, ${room.solidVoxelCount} boxes in all")
        assertTrue(near == 0, "no boxes at arm's length, found $near edges")
        assertTrue(room.solidVoxelCount > 0, "the wall is still there")
    }

    @Test fun somethingThatMovedAwayIsClearedWhenSeenThrough() {
        val room = RoomOutline()
        val chair = (0..3).flatMap { i -> (0..3).map { j -> Vec3(-0.12f + i * 0.08f, -0.12f + j * 0.08f, -1.5f) } }
        repeat(6) { room.addPoints(chair, Vec3.ZERO, 0L) }
        val had = room.solidVoxelCount
        assertTrue(had > 0)
        // The chair is wheeled away: the camera now sees the wall behind where it stood.
        val wallBehind = (0..12).flatMap { i -> (0..12).map { j -> Vec3(-0.3f + i * 0.05f, -0.3f + j * 0.05f, -3f) } }
        repeat(6) { room.addPoints(wallBehind, Vec3.ZERO, 1000L) }
        val left = room.lines()[RoomOutline.Kind.OBJECT].orEmpty().count { it.z > -2f } / 2
        println("Room outline, chair moved away: $left of its box edges left")
        assertTrue(left == 0, "no ghost of the chair, found $left edges")
    }

    @Test fun pointsOnAWallDontDoubleTheWallOutline() {
        val room = RoomOutline()
        val wall = listOf(Vec3(-2f, -1.2f, -2f), Vec3(2f, -1.2f, -2f), Vec3(2f, 1.2f, -2f), Vec3(-2f, 1.2f, -2f))
        room.setSurfaces(listOf(RoomOutline.Surface(3, wall, Vec3(0f, 0f, 1f), false)))
        val pts = (0..10).map { Vec3(-0.5f + it * 0.1f, 0f, -1.98f) }
        repeat(5) { room.addPoints(pts, Vec3.ZERO, 0L) }
        assertTrue(room.lines()[RoomOutline.Kind.OBJECT].isNullOrEmpty())
    }

    @Test fun clipKeepsOnlyTheInsideOfTheOutline() {
        val sq = quad(0f, 0f, 1f, 0f, 1f)
        val c = RoomOutline.clipLine(Vec3(-1f, 0f, 0.5f), Vec3(2f, 0f, 0.5f), sq, Vec3.UP)!!
        assertEquals(0f, minOf(c.first.x, c.second.x), 1e-4f)
        assertEquals(1f, maxOf(c.first.x, c.second.x), 1e-4f)
        assertNull(RoomOutline.clipLine(Vec3(-1f, 0f, 2f), Vec3(2f, 0f, 2f), sq, Vec3.UP))
        assertNotNull(RoomOutline.clipLine(Vec3(-1f, 0f, 0.5f), Vec3(2f, 0f, 0.5f), sq.reversed(), Vec3.UP))
    }
}
