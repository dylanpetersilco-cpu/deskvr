package com.deskvr.core

import com.deskvr.core.env.Environment
import com.deskvr.core.hand.PalmSwipe
import com.deskvr.core.screens.LayoutCodec
import com.deskvr.core.screens.Scene
import com.deskvr.core.screens.SceneCodec
import com.deskvr.core.screens.SceneTransition
import com.deskvr.core.screens.Scenes
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.ScreenLimits
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState
import com.deskvr.core.screens.Workspaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ScenesTest {
    private fun s(id: Int, kind: ScreenKind, source: String, yaw: Float = 0f, w: Float = 30f) =
        ScreenState(id, kind, ScreenPose(yaw, 0f, 1.2f), ScreenSize(w, w * 9f / 16f), source = source)

    @Test fun sceneRoundTripKeepsNameEnvironmentAndScreens() {
        val scene = Scene("Film", listOf(s(1, ScreenKind.YOUTUBE, "https://m.youtube.com/watch?v=1|2"), s(2, ScreenKind.JARVIS, "")), Environment.CINEMA)
        val back = SceneCodec.decode(SceneCodec.encode(scene), slot = 1)
        assertEquals("Film", back.name)
        assertEquals(Environment.CINEMA, back.environment)
        assertEquals(2, back.screens.size)
        assertEquals("https://m.youtube.com/watch?v=1|2", back.screens[0].source)
        assertEquals(ScreenKind.JARVIS, back.screens[1].kind)
    }

    @Test fun oldWorkspaceTextOpensAsSceneWithDefaultName() {
        val old = LayoutCodec.encode(listOf(s(1, ScreenKind.PC_MONITOR, "monitor:2")))
        val scene = SceneCodec.decode(old, slot = 2)
        assertEquals("Gaming", scene.name)
        assertNull(scene.environment)
        assertEquals(1, scene.screens.size)
        assertEquals("1 PC", Workspaces.summary(old))
    }

    @Test fun emptyOrGarbageIsAnEmptySceneNotACrash() {
        assertTrue(SceneCodec.decode("", 0).isEmpty)
        assertEquals("Work", SceneCodec.decode("", 0).name)
        val weird = SceneCodec.decode("deskvr-scene-v1\nname=\nenv=NOT_A_PLACE\ngarbage", 3)
        assertEquals("Scene 4", weird.name)
        assertNull(weird.environment)
        assertTrue(weird.isEmpty)
        assertEquals("Empty", Scenes.summary(weird))
    }

    @Test fun namesAreCleanedAndMatchedLoosely() {
        assertEquals("Study Time", Scenes.cleanName("  study\n   time "))
        assertEquals(Scenes.MAX_NAME, Scenes.cleanName("x".repeat(50)).length)
        val names = listOf("Work", "Film", "Gaming", "Study Time", "Scene 5", "Scene 6")
        assertEquals(1, Scenes.slotNamed("the film scene", names))
        assertEquals(3, Scenes.slotNamed("STUDY time", names))
        assertNull(Scenes.slotNamed("party", names))
        // A new name goes in the first empty slot; an existing name is overwritten in place.
        val empty = listOf(false, false, false, false, true, true)
        assertEquals(4, Scenes.slotForNewName("Party", names, empty))
        assertEquals(0, Scenes.slotForNewName("work", names, empty))
        assertNull(Scenes.slotForNewName("Party", names, List(6) { false }))
    }

    @Test fun cyclingSkipsEmptySlotsAndWraps() {
        val empty = listOf(false, true, false, true, true, false)
        assertEquals(2, Scenes.cycle(0, 1, empty))
        assertEquals(5, Scenes.cycle(2, 1, empty))
        assertEquals(0, Scenes.cycle(5, 1, empty))
        assertEquals(5, Scenes.cycle(0, -1, empty))
        assertEquals(0, Scenes.cycle(-1, 1, empty))
        assertEquals(5, Scenes.cycle(-1, -1, empty))
        assertNull(Scenes.cycle(0, 1, List(6) { true }))
    }

    @Test fun transitionMovesMatchingScreensAndOpensOrClosesTheRest() {
        val current = listOf(s(1, ScreenKind.PC_MONITOR, "monitor:1"), s(2, ScreenKind.YOUTUBE, "https://m.youtube.com/watch?v=abc"),
            s(3, ScreenKind.BROWSER, "https://www.google.com/"))
        val target = listOf(s(10, ScreenKind.YOUTUBE, "https://m.youtube.com/", yaw = 0.5f, w = 60f), s(11, ScreenKind.PC_MONITOR, "monitor:1", yaw = -0.4f),
            s(12, ScreenKind.CLAUDE, "https://claude.ai/"))
        val plan = SceneTransition.plan(current, target)
        assertEquals(setOf(1, 2), plan.moves.map { it.id }.toSet())
        assertEquals(listOf(3), plan.close)
        assertEquals(listOf(ScreenKind.CLAUDE), plan.open.map { it.kind })
    }

    @Test fun eachScreenIsMatchedOnce() {
        val current = listOf(s(1, ScreenKind.PC_MONITOR, "monitor:1"))
        val target = listOf(s(10, ScreenKind.PC_MONITOR, "monitor:1"), s(11, ScreenKind.PC_MONITOR, "monitor:1"))
        val plan = SceneTransition.plan(current, target)
        assertEquals(1, plan.moves.size)
        assertEquals(1, plan.open.size)
    }

    @Test fun animationEasesTheShortWayRoundAndLandsExactly() {
        val from = s(1, ScreenKind.PC_MONITOR, "monitor:1", yaw = 3.0f, w = 30f)
        val to = s(9, ScreenKind.PC_MONITOR, "monitor:1", yaw = -3.0f, w = 60f)
        val mid = SceneTransition.at(from, to, 0.5f)
        // 3.0 to -3.0 is 0.28 rad the short way (through pi), not 6 rad the long way.
        assertTrue(abs(mid.pose.yaw) > 3.0f)
        assertEquals(45f, mid.size.widthIn, 0.01f)
        assertEquals(1, mid.id)
        val end = SceneTransition.at(from, to, 1f)
        assertEquals(to.pose, end.pose)
        assertEquals(1, end.id)
        assertEquals(0f, SceneTransition.ease(0f), 1e-6f)
        assertEquals(1f, SceneTransition.ease(1f), 1e-6f)
        assertTrue(SceneTransition.same(end, to.copy(id = 1)))
        assertFalse(SceneTransition.same(from, to))
    }

    @Test fun siteIgnoresWwwMobileAndPaths() {
        assertEquals("youtube.com", SceneTransition.site("https://m.youtube.com/watch?v=1"))
        assertEquals("youtube.com", SceneTransition.site("https://www.youtube.com"))
        assertEquals("", SceneTransition.site("monitor:2"))
    }

    @Test fun onlyOneJarvisScreen() {
        assertTrue(ScreenLimits.canAdd(emptyList(), ScreenKind.JARVIS))
        assertFalse(ScreenLimits.canAdd(listOf(s(1, ScreenKind.JARVIS, "")), ScreenKind.JARVIS))
    }

    @Test fun palmSwipeNeedsFastStraightTravel() {
        val sw = PalmSwipe()
        // Fast swipe right: 30 cm in 300 ms.
        var r = 0
        for (i in 0..10) r = maxOf(r, sw.update(true, i * 0.03f, 0f, 1000L + i * 30L))
        assertEquals(1, r)
        // Cooldown: an immediate swipe back doesn't fire.
        var back = 0
        for (i in 0..5) back = minOf(back, sw.update(true, 0.3f - i * 0.06f, 0f, 1340L + i * 30L))
        assertEquals(0, back)
        // After the cooldown, a swipe left fires -1.
        val sw2 = PalmSwipe()
        var l = 0
        for (i in 0..10) l = minOf(l, sw2.update(true, -i * 0.03f, 0f, 5000L + i * 30L))
        assertEquals(-1, l)
    }

    @Test fun slowDriftWaveOrStillPalmIsNotASwipe() {
        val slow = PalmSwipe()
        for (i in 0..100) assertEquals(0, slow.update(true, i * 0.004f, 0f, i * 30L)) // 40 cm over 3 s
        val wave = PalmSwipe()
        for (i in 0..10) assertEquals(0, wave.update(true, i * 0.025f, if (i % 2 == 0) 0f else 0.2f, i * 30L))
        val still = PalmSwipe()
        for (i in 0..60) assertEquals(0, still.update(true, 0.001f * (i % 3), 0f, i * 30L))
        val closed = PalmSwipe()
        for (i in 0..10) assertEquals(0, closed.update(false, i * 0.05f, 0f, i * 30L))
    }

    @Test fun oneBlurredResultDoesNotBreakASwipe() {
        val sw = PalmSwipe()
        var r = 0
        for (i in 0..10) r = maxOf(r, sw.update(i != 4, i * 0.03f, 0f, i * 30L))
        assertEquals(1, r)
    }
}

class HotkeyTest {
    @org.junit.Test
    fun parsesShortcutsAsAppsShowThem() {
        val h = com.deskvr.core.input.Hotkey
        org.junit.Assert.assertEquals(com.deskvr.core.input.Hotkey("space", ctrl = true, win = true), h.parse(h.WISPR_DEFAULT))
        org.junit.Assert.assertEquals(com.deskvr.core.input.Hotkey("d", ctrl = true, alt = true), h.parse("Ctrl + Alt + D"))
        org.junit.Assert.assertEquals(com.deskvr.core.input.Hotkey("f9", shift = true, win = true), h.parse("Windows+Shift+F9"))
        org.junit.Assert.assertNull(h.parse("ctrl+win"))      // modifiers only: has to be held, can't be tapped
        org.junit.Assert.assertNull(h.parse("a"))             // a bare letter would type it
        org.junit.Assert.assertNull(h.parse("ctrl+a+b"))
        org.junit.Assert.assertNull(h.parse(""))
    }
}
