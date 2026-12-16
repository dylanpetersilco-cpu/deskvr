package com.deskvr.core

import com.deskvr.core.hand.Hand
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.menu.MenuConfig
import com.deskvr.core.menu.WebMenuController
import com.deskvr.core.render.FramePacer
import com.deskvr.core.render.RecordingSpec
import com.deskvr.core.screens.ScreenKind
import kotlin.math.atan
import kotlin.math.tan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingAndMenuTest {
    // ---------------------------------------------------------------- Spider-Man menu: Disney+ and Instagram

    @Test fun menuHasDisneyPlusAndInstagramInBothModes() {
        for (items in listOf(MenuConfig.DEFAULT_ITEMS, MenuConfig.DEX_ITEMS)) {
            val labels = items.map { it.label }
            assertTrue(labels.toString(), "Disney+" in labels && "Instagram" in labels)
            assertTrue(items.size <= MenuConfig.MAX_SLOTS)
            // The original four are still there.
            assertTrue(listOf("Browser", "Claude", "YouTube").all { it in labels })
        }
        assertTrue(MenuConfig.DEFAULT_ITEMS.any { it.kind == ScreenKind.PC_MONITOR })
        assertEquals("https://www.disneyplus.com/", MenuConfig.DISNEY_PLUS.url)
        assertEquals("com.instagram.android", MenuConfig.INSTAGRAM.androidPackage)
    }

    @Test fun everyButtonOfTheTwoRowMenuCanBeHitAndNoneOverlap() {
        val m = WebMenuController(MenuConfig.DEFAULT_ITEMS)
        m.open(Hand.LEFT, Vec3(-0.2f, 0f, -0.45f), 0f, 0)
        val n = m.items.size
        assertTrue(n > MenuConfig.ROW_LIMIT)
        val eye = Vec3(0f, 0.05f, 0f)
        for (i in 0 until n) {
            val c = m.buttonCenter(i)
            assertEquals("button $i", i, m.hitTest(Ray(eye, (c - eye).normalized())))
            for (j in i + 1 until n) {
                // One button hovers (grows) at a time: it must still not touch its neighbour.
                assertTrue("buttons $i and $j overlap",
                    c.distanceTo(m.buttonCenter(j)) > WebMenuController.BUTTON_RADIUS * (1f + WebMenuController.HOVER_SCALE))
            }
        }
        // Two rows: the first buttons sit above the last ones.
        assertTrue(m.buttonCenter(0).y > m.buttonCenter(n - 1).y + 0.05f)
        // Not wider than the old five-button arc.
        val width = m.buttonCenter(0).distanceTo(m.buttonCenter((n + 1) / 2 - 1))
        assertTrue("width $width", width <= WebMenuController.SPACING * 4 + 1e-4f)
    }

    @Test fun fiveButtonsStayOneArc() {
        val m = WebMenuController(MenuConfig.DEFAULT_ITEMS.take(5))
        m.open(Hand.LEFT, Vec3(-0.2f, 0f, -0.45f), 0f, 0)
        val ys = (0 until 5).map { m.buttonCenter(it).y }
        assertTrue(ys.max() - ys.min() < 0.03f)
    }

    // ---------------------------------------------------------------- first-person recording

    @Test fun recordingIsAFlat1080pVideo() {
        assertEquals(1920, RecordingSpec.WIDTH); assertEquals(1080, RecordingSpec.HEIGHT)
        assertEquals(16f / 9f, RecordingSpec.ASPECT, 1e-4f)
        assertEquals(30, RecordingSpec.FPS)
    }

    @Test fun recordingNeverShowsBeyondTheCameraPicture() {
        // A 70° camera at 4:3, quad at 20 m (as the renderer places it).
        val w = 2f * 20f * tan(Math.toRadians(35.0)).toFloat(); val h = w * 3f / 4f
        val hfov = RecordingSpec.horizontalFovDeg(true, w, h, 0f, 0f, 20f)
        assertEquals(70f, hfov, 0.05f)
        val vfov = RecordingSpec.verticalFovDeg(hfov)
        // Vertical edge of the video lies inside the picture.
        assertTrue(20f * tan(Math.toRadians(vfov / 2.0)).toFloat() <= h / 2f + 1e-3f)
        // Shifted picture: narrower so the void doesn't show on the shifted side.
        assertTrue(RecordingSpec.horizontalFovDeg(true, w, h, 2f, 0f, 20f) < hfov)
        // A tall-narrow picture limits by height.
        val tall = RecordingSpec.horizontalFovDeg(true, w, w * 0.4f, 0f, 0f, 20f)
        val vTall = RecordingSpec.verticalFovDeg(tall)
        assertTrue(20f * tan(Math.toRadians(vTall / 2.0)).toFloat() <= w * 0.2f + 1e-2f || tall == RecordingSpec.MIN_HFOV_DEG)
        // No camera picture: the default view.
        assertEquals(RecordingSpec.DEFAULT_HFOV_DEG, RecordingSpec.horizontalFovDeg(false, w, h, 0f, 0f, 20f), 0f)
    }

    @Test fun verticalFovMatchesSixteenNine() {
        val v = RecordingSpec.verticalFovDeg(90f)
        val back = Math.toDegrees(2.0 * atan(tan(Math.toRadians(v / 2.0)) * 16.0 / 9.0)).toFloat()
        assertEquals(90f, back, 0.01f)
    }

    @Test fun pacerTakesThirtyEvenFramesASecondFromA120HzLoop() {
        val p = FramePacer(30)
        var taken = 0
        val frameNs = 1_000_000_000L / 120
        var t = 5_000_000_000L
        repeat(120 * 10) { if (p.due(t)) taken++; t += frameNs }
        assertTrue("taken $taken", taken in 299..301)
    }

    @Test fun pacerDoesNotBurstAfterAStall() {
        val p = FramePacer(30)
        assertTrue(p.due(0))
        assertTrue(p.due(1_000_000_000L)) // one frame after a 1 s stall...
        assertFalse(p.due(1_000_000_000L + 8_000_000L)) // ...not a burst of catch-up frames
    }

    @Test fun fileNameAndElapsed() {
        assertEquals("DeskVR_2026-12-16_09-04-03.mp4", RecordingSpec.fileName(2026, 12, 16, 9, 4, 3))
        assertEquals("1:05", RecordingSpec.elapsedText(65_000))
        assertEquals("1:00:00", RecordingSpec.elapsedText(3_600_000))
    }
}
