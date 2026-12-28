package com.deskvr.core

import com.deskvr.core.menu.MenuConfig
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
    // ---------------------------------------------------------------- first favourites: Disney+ and Instagram

    @Test fun favouritesStartWithDisneyPlusAndInstagram() {
        val labels = MenuConfig.DEFAULT_ITEMS.map { it.label }
        assertTrue(labels.toString(), listOf("Browser", "Claude", "YouTube", "Disney+", "Instagram").all { it in labels })
        assertTrue(MenuConfig.DEFAULT_ITEMS.any { it.kind == ScreenKind.PC_MONITOR })
        assertEquals("https://www.disneyplus.com/", MenuConfig.DISNEY_PLUS.url)
        assertEquals("com.instagram.android", MenuConfig.INSTAGRAM.androidPackage)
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
