package com.deskvr.core

import com.deskvr.core.env.DoubleTapDetector
import com.deskvr.core.env.Environment
import com.deskvr.core.env.RoomFade
import com.deskvr.core.head.PositionFusion
import com.deskvr.core.math.Vec3
import com.deskvr.core.room.RoomFrame
import com.deskvr.core.room.YawPose
import com.deskvr.core.screens.LayoutCodec
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class EnvironmentsAndRoomTest {
    private fun near(a: Vec3, b: Vec3, eps: Float = 1e-3f) {
        assertTrue("$a != $b", a.distanceTo(b) < eps)
    }

    // ---------------------------------------------------------------- environments and the fade

    @Test fun roomIsDefaultAndFullyVisible() {
        val f = RoomFade()
        assertEquals(Environment.ROOM, f.environment)
        assertEquals(1f, f.roomVisibility, 0f)
        assertFalse(f.environmentVisible)
    }

    @Test fun choosingAnEnvironmentIsAWaveNotACut() {
        val f = RoomFade(enterMs = 600f)
        f.choose(Environment.MOUNTAIN)
        assertTrue(f.placeInside)
        f.step(16f)
        assertTrue("first frame barely changes (${f.roomVisibility})", f.roomVisibility > 0.99f)
        assertTrue(f.environmentVisible && f.inTransition)
        var last = f.front
        repeat(30) { f.step(10f); assertTrue(f.front >= last); last = f.front }
        assertTrue(last > 0.2f && last < 0.8f) // 316 ms of 600: about half way round
        repeat(40) { f.step(10f) }
        assertEquals(1f, f.front, 1e-6f)
        assertTrue(f.roomHidden)
        assertFalse(f.inTransition)
    }

    @Test fun enteringIsSlowAndGrandLeavingQuicker() {
        val f = RoomFade()
        assertTrue(f.enterMs >= 2000f)
        assertTrue(f.leaveMs < f.enterMs)
        assertTrue(f.peekInMs < f.leaveMs)
    }

    @Test fun goingBackToTheRoomKeepsDrawingThePlaceUntilTheWaveHasPassed() {
        // The old code switched to ROOM at once, so the place vanished in one frame.
        val f = RoomFade(leaveMs = 400f)
        f.choose(Environment.VOLCANO, instant = true)
        f.choose(Environment.ROOM)
        assertEquals(Environment.VOLCANO, f.environment)
        assertEquals(Environment.ROOM, f.pending)
        assertFalse(f.placeInside) // the room comes in behind the front
        f.step(100f)
        assertTrue(f.environmentVisible && f.inTransition)
        assertTrue(f.front > 0f && f.front < 1f)
        repeat(40) { f.step(10f) }
        assertEquals(Environment.ROOM, f.environment)
        assertEquals(Environment.ROOM, f.takeSwitch())
        assertNull(f.takeSwitch())
        assertFalse(f.environmentVisible)
    }

    @Test fun placeToPlaceWavesOutThenIn() {
        val f = RoomFade(switchOutMs = 200f, enterMs = 400f)
        f.choose(Environment.AURORA, instant = true)
        f.choose(Environment.WARP)
        assertEquals(Environment.AURORA, f.environment)
        assertEquals(200f, f.durationMs, 0f)
        repeat(25) { f.step(10f) }
        assertEquals(Environment.WARP, f.environment)
        assertEquals(Environment.WARP, f.takeSwitch())
        assertTrue(f.placeInside)
        assertEquals(400f, f.durationMs, 0f)
        repeat(45) { f.step(10f) }
        assertTrue(f.roomHidden)
    }

    @Test fun changingYourMindMidWaveRunsTheFrontBack() {
        val f = RoomFade(switchOutMs = 400f)
        f.choose(Environment.SPACE, instant = true)
        f.choose(Environment.STORM)
        repeat(10) { f.step(10f) }
        val mid = f.front
        f.choose(Environment.SPACE)   // back to where you are
        assertNull(f.pending)
        f.step(10f)
        assertTrue("front ran back without a jump", kotlin.math.abs(f.front - mid) < 0.1f && f.front < mid)
    }

    @Test fun peekBringsTheRoomBackFastAndTogglesBack() {
        val f = RoomFade(peekInMs = 300f, peekOutMs = 600f)
        f.choose(Environment.SPACE, instant = true)
        assertEquals(0f, f.roomVisibility, 0f)
        assertTrue(f.togglePeek())
        repeat(31) { f.step(10f) }
        assertEquals(1f, f.roomVisibility, 1e-6f) // 300 ms in
        assertTrue(f.togglePeek())
        assertEquals(600f, f.durationMs, 0f)
        repeat(31) { f.step(10f) }
        assertTrue(f.roomVisibility > 0.2f) // still going back
        repeat(40) { f.step(10f) }
        assertEquals(0f, f.roomVisibility, 1e-6f)
    }

    @Test fun peekDoesNothingInTheRealRoom() {
        val f = RoomFade()
        assertFalse(f.togglePeek())
        assertFalse(f.peek)
    }

    @Test fun environmentNamesParseSafely() {
        assertEquals(Environment.CINEMA, Environment.parse("CINEMA"))
        assertEquals(Environment.ROOM, Environment.parse("nonsense"))
        assertEquals(Environment.ROOM, Environment.parse(null))
        assertEquals(Environment.BLACK_HOLE, Environment.parse("BLACK_HOLE"))
        assertEquals(
            listOf(Environment.MOUNTAIN, Environment.SPACE, Environment.CINEMA, Environment.AURORA, Environment.OCEAN,
                Environment.NEON, Environment.BLACK_HOLE, Environment.ALIEN, Environment.VOLCANO, Environment.STORM,
                Environment.WARP, Environment.CRYSTAL, Environment.BLOSSOM, Environment.JARVIS),
            Environment.virtual,
        )
    }

    @Test fun everyPlaceHasAnIconAndAShader() {
        // The app bakes assets/env/env_<name lowercase>.glsl; a missing file would only show up on the phone.
        val envDir = listOf("../app/src/main/assets/env", "app/src/main/assets/env").map { java.io.File(it) }.first { it.isDirectory }
        for (env in Environment.entries) {
            assertTrue("icon ${env.icon}", com.deskvr.core.ui.GlassIconData.paths.containsKey(env.icon))
            if (!env.isVirtual) continue
            val shader = java.io.File(envDir, "env_${env.name.lowercase()}.glsl")
            assertTrue("missing $shader", shader.isFile)
            assertTrue("$shader has no environment()", shader.readText().contains("vec3 environment(vec3 d)"))
            // The ground drawn with depth must sit where the shader paints it.
            if (env.hasFloor) assertTrue("$shader ground ${env.floorY}",
                shader.readText().contains(String.format(java.util.Locale.US, "%.1f", -env.floorY)))
            val live = java.io.File(envDir, "env_${env.name.lowercase()}_live.glsl")
            if (live.isFile) assertTrue("$live has no live()", live.readText().contains("vec3 live(vec3 col, vec3 d, vec3 eye, float t)"))
        }
        assertFalse(Environment.SPACE.hasFloor)
        assertTrue(Environment.NEON.hasFloor)
    }

    // ---------------------------------------------------------------- double tap

    private class Feed(val d: DoubleTapDetector) {
        var t = 0L
        var fired = 0
        /** Gravity on Y plus a little head sway. */
        fun calm(ms: Long) { repeat((ms / 5).toInt()) { sample(0f) } }
        fun tap(peak: Float = 12f) {
            // ~20 ms sharp jolt then back
            for (k in listOf(0.5f, 1f, 0.6f, 0.2f)) sample(peak * k)
        }
        fun sample(extraX: Float) {
            val sway = 0.3f * sin(t / 400.0 * 2 * PI).toFloat()
            if (d.onAccel(extraX + sway, 9.81f, 0f, t)) fired++
            t += 5
        }
    }

    @Test fun twoTapsMakeADoubleTap() {
        val f = Feed(DoubleTapDetector())
        f.calm(500); f.tap(); f.calm(200); f.tap(); f.calm(300)
        assertEquals(1, f.fired)
    }

    @Test fun oneTapIsNotADoubleTap() {
        val f = Feed(DoubleTapDetector())
        f.calm(500); f.tap(); f.calm(1000)
        assertEquals(0, f.fired)
    }

    @Test fun tapsTooFarApartDoNotCount() {
        val f = Feed(DoubleTapDetector())
        f.calm(500); f.tap(); f.calm(700); f.tap(); f.calm(500)
        assertEquals(0, f.fired)
    }

    @Test fun headMovementIsNotATap() {
        val d = DoubleTapDetector()
        var t = 0L; var fired = 0
        // Nodding / turning: up to 4 m/s^2, slow (a few Hz).
        repeat(2000) {
            val a = 4f * sin(t / 250.0 * 2 * PI).toFloat()
            if (d.onAccel(a, 9.81f + a * 0.5f, a * 0.3f, t)) fired++
            t += 5
        }
        assertEquals(0, fired)
    }

    @Test fun aLongBumpIsNotATap() {
        val f = Feed(DoubleTapDetector())
        f.calm(500)
        repeat(30) { f.sample(12f) } // 150 ms shove
        f.calm(150)
        repeat(30) { f.sample(12f) }
        f.calm(500)
        assertEquals(0, f.fired)
    }

    @Test fun fastHeadTurnBlocksTaps() {
        val d = DoubleTapDetector()
        val f = Feed(d)
        f.calm(500)
        d.onTurnRate(4f, f.t)
        f.tap(); f.calm(150); f.tap(); f.calm(300)
        assertEquals(0, f.fired)
    }

    // ---------------------------------------------------------------- room frame

    @Test fun yawPoseRoundTrips() {
        val p = YawPose(Vec3(1f, 0.2f, -3f), 0.7f)
        val x = Vec3(0.3f, 1f, 2f)
        near(x, p.inverseApply(p.apply(x)))
        near(x, p.inverse().apply(p.apply(x)))
        val q = YawPose(Vec3(-2f, 0f, 1f), -1.2f)
        near((p * q).apply(x), p.apply(q.apply(x)))
        // +X turned by yaw comes back as that yaw
        val xAxis = com.deskvr.core.math.Quat.fromYaw(0.9f).rotate(Vec3(1f, 0f, 0f))
        assertEquals(0.9f, YawPose.yawOfXAxis(xAxis), 1e-4f)
    }

    /**
     * The whole point: pin in one session, take the goggles off, come back in a new ARCore world (moved and
     * turned arbitrarily), see the same landmark, and the screen is back on the same spot of the room.
     */
    @Test fun pinnedSpotSurvivesANewSession() {
        // Session 1: ARCore world A1 happens to be the room itself.
        val room = RoomFrame()
        room.startHere()
        val wallPicture = YawPose(Vec3(0.2f, 0.4f, -2.5f), 0.1f) // poster on the wall, seen in A1
        assertTrue(room.addLandmark("lm1", 0.4f, wallPicture))
        val claudeAboveDesk = Vec3(0f, 0.5f, -2.3f)              // pinned screen, in A1
        val saved = room.toRoom(claudeAboveDesk)!!
        val text = room.encode()

        // Session 2: a new ARCore world, offset 3 m and turned 100 degrees from A1.
        val a1ToA2 = YawPose(Vec3(3f, -0.1f, 1.5f), (100 * PI / 180).toFloat())
        val again = RoomFrame().apply { decode(text) }
        assertFalse(again.locked)
        assertNull(again.toAr(saved))
        assertTrue(again.sighted("lm1", a1ToA2 * wallPicture))
        near(a1ToA2.apply(claudeAboveDesk), again.toAr(saved)!!)
        // A second sighting (or a wrong one) never moves a locked room.
        assertFalse(again.sighted("lm1", YawPose(Vec3(9f, 9f, 9f), 2f)))
        near(a1ToA2.apply(claudeAboveDesk), again.toAr(saved)!!)
    }

    @Test fun unknownLandmarkAndCorruptTextAreIgnored() {
        val r = RoomFrame()
        r.decode("deskvr-room-v1\nlandmark|a|0.3|nan|0|0|0\nlandmark|b|-1|0|0|0|0\njunk\nlandmark|c|0.5|1|2|3|0.5")
        assertEquals(listOf("c"), r.landmarks.map { it.name })
        assertFalse(r.sighted("zzz", YawPose.IDENTITY))
        r.decode("not a room")
        assertTrue(r.landmarks.isEmpty())
    }

    @Test fun implausiblePlacementIsRejected() {
        val head = Vec3(0f, 0f, 0f)
        assertTrue(RoomFrame.plausible(listOf(Vec3(0f, 0.4f, -2f), Vec3(2f, -0.5f, -1f)), head))
        assertFalse(RoomFrame.plausible(listOf(Vec3(0f, -2.5f, -1f)), head))  // in the floor
        assertFalse(RoomFrame.plausible(listOf(Vec3(12f, 0f, 0f)), head))     // other side of the house
        assertFalse(RoomFrame.plausible(listOf(Vec3(0f, 3f, -1f)), head))     // through the ceiling
    }

    @Test fun landmarksAreCapped() {
        val r = RoomFrame(); r.startHere()
        for (i in 0 until 6) r.addLandmark("l$i", 0.3f, YawPose(Vec3(i.toFloat(), 0f, 0f), 0f))
        assertEquals(RoomFrame.MAX_LANDMARKS, r.landmarks.size)
        assertEquals("l5", r.landmarks.last().name)
    }

    @Test fun fusionConvertsBetweenArCoreAndDeskVrWorlds() {
        val f = PositionFusion(smoothS = 0f)
        assertNull(f.worldToAr(Vec3.ZERO))
        // ARCore heading 0.5 rad off from DeskVR, head at (1, 0, 2) in ARCore's world.
        f.update(Vec3(1f, 0f, 2f), -0.5f, 0f, 0.016f)
        val w = Vec3(0.3f, 0.2f, -1.5f)
        val a = f.worldToAr(w)!!
        near(w, f.arToWorld(a)!!)
        // The head itself maps to DeskVR's origin.
        near(Vec3.ZERO, f.arToWorld(Vec3(1f, 0f, 2f))!!)
    }

    // ---------------------------------------------------------------- saved layouts

    @Test fun pinnedScreensAreSavedAndRestored() {
        val a = ScreenState(1, ScreenKind.CLAUDE, ScreenPose(0.2f, 0.3f, 1.4f), ScreenSize(30f, 17f), source = "https://claude.ai",
            pinned = true, roomPos = Vec3(0.1f, 0.5f, -2.3f))
        val b = ScreenState(2, ScreenKind.YOUTUBE, ScreenPose(-0.6f, 0.1f, 1.2f), ScreenSize(30f, 17f), source = "https://youtube.com",
            pinned = true, roomPos = null)
        val c = ScreenState(3, ScreenKind.BROWSER, ScreenPose(0f, 0f, 1.2f), ScreenSize(30f, 17f))
        val back = LayoutCodec.decode(LayoutCodec.encode(listOf(a, b, c)))
        assertEquals(3, back.size)
        assertTrue(back[0].pinned); near(a.roomPos!!, back[0].roomPos!!)
        assertTrue(back[1].pinned); assertNull(back[1].roomPos)
        assertFalse(back[2].pinned); assertNull(back[2].roomPos)
        assertEquals(0.2f, back[0].pose.yaw, 1e-5f)
    }

    @Test fun olderLayoutsStillLoadUnpinned() {
        val v2 = "deskvr-layout-v2\nCLAUDE|0.1|0.2|1.3|30.0|17.0|0|1920|1080|https://claude.ai|0|0|1|0\n"
        val s = LayoutCodec.decode(v2)
        assertEquals(1, s.size)
        assertFalse(s[0].pinned)
        assertNotNull(s[0].pose)
    }
}
