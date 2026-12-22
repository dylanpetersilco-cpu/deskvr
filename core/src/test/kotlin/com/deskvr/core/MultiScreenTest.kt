package com.deskvr.core

import com.deskvr.core.net.PairingCode
import com.deskvr.core.screens.LayoutEngine
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.ScreenLimits
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState
import com.deskvr.core.screens.SnapLayout
import com.deskvr.core.stream.LowPowerAdvisor
import com.deskvr.core.stream.StreamDemand
import com.deskvr.core.stream.StreamPlanner
import com.deskvr.core.stream.StreamState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingCodeTest {
    @Test fun pairingCodeParses() {
        // Exactly what pc-server's deskvr_common.pairing_uri() writes.
        val p = PairingCode.parse("deskvr://pair?host=192.168.1.20&port=8765&code=042917&name=My%20PC")
        assertNotNull(p)
        assertEquals(PairingCode("192.168.1.20", 8765, "042917", "My PC"), p)
        assertNull(PairingCode.parse("https://example.com"))
        // Any QR code can end up in front of the camera: a broken escape is "not a pairing code", not a crash.
        assertNull(PairingCode.parse("deskvr://pair?host=%zz&port=80&code=123456"))
        assertNull(PairingCode.parse("deskvr://pair?host=1.2.3.4&port=99999&code=123456"))
        assertNull(PairingCode.parse("deskvr://pair?host=1.2.3.4&port=80"))
        assertNull(PairingCode.parse("deskvr://pair?host=1.2.3.4&port=80&code=12"))
    }
}

class StreamPlannerTest {
    private fun d(id: Int, inView: Boolean, px: Float, focused: Boolean = false, out: Float = 0f) =
        StreamDemand(id, inView, px, 16f / 9f, focused, out)

    @Test fun outOfViewScreensSlowThenPause() {
        val p = StreamPlanner()
        val plans = p.plan(listOf(d(1, true, 700f), d(2, false, 700f, out = 2f), d(3, false, 700f, out = 30f)))
        assertEquals(StreamState.ACTIVE, plans[0].state)
        assertEquals(30, plans[0].fps)
        assertEquals(StreamState.SLOW, plans[1].state)
        assertEquals(5, plans[1].fps)
        assertEquals(StreamState.PAUSED, plans[2].state)
        assertEquals(0L, plans[2].pixelsPerSecond)
    }

    @Test fun streamingScreensAreSentAtLeastAt1080() {
        val plan = StreamPlanner().plan(listOf(d(1, true, 200f)))[0]
        assertEquals(1080, plan.height)
        assertEquals(1920, plan.width)
    }

    @Test fun resolutionFollowsApparentSizeInSteps() {
        val p = StreamPlanner(activeMinHeight = 0)
        assertEquals(360, p.plan(listOf(d(1, true, 200f)))[0].height)
        assertEquals(1080, p.plan(listOf(d(1, true, 800f)))[0].height) // 800 * 1.25 = 1000 -> 1080
        assertEquals(1440, p.plan(listOf(d(1, true, 1100f)))[0].height) // 1375 -> 1440
        assertEquals(2160, p.plan(listOf(d(1, true, 3000f)))[0].height) // fills more than the view: 4K
        assertEquals(1920, p.plan(listOf(d(1, true, 800f)))[0].width)
    }

    @Test fun fourKIsOnlyAskedForWhenTheScreenIsHugeInView() {
        val p = StreamPlanner(budgetPixelsPerSec = StreamPlanner.budgetFromDecoder(3840L * 2160 * 60))
        // A screen 1300 eye pixels tall (about the whole supersampled eye picture) gets 1440p, not 4K.
        assertEquals(1440, p.plan(listOf(d(1, true, 1150f)))[0].height)
        assertEquals(2160, p.plan(listOf(d(1, true, 1800f)))[0].height)
        assertEquals(3840, p.plan(listOf(d(1, true, 1800f)))[0].width)
    }

    @Test fun threeMonitorsStayAt1080WithTheDecoderBudget() {
        // The old fixed 110 Mpix/s budget shrank three 1080p monitors to 900p. A decoder that reports
        // 4K60 (what Snapdragon 8 Gen 2 class phones list) leaves all three at full 1080p.
        val p = StreamPlanner(budgetPixelsPerSec = StreamPlanner.budgetFromDecoder(3840L * 2160 * 60))
        val plans = p.plan((1..3).map { d(it, true, 600f) })
        assertTrue(plans.all { it.height == 1080 })
        val old = StreamPlanner(budgetPixelsPerSec = 110_000_000L).plan((1..3).map { d(it, true, 600f) })
        assertTrue(old.any { it.height < 1080 })
    }

    @Test fun decoderBudgetFallsBackAndIsBounded() {
        assertEquals(StreamPlanner.DEFAULT_BUDGET, StreamPlanner.budgetFromDecoder(0))
        assertEquals(StreamPlanner.MAX_BUDGET, StreamPlanner.budgetFromDecoder(10_000_000_000L))
        assertEquals(StreamPlanner.LOW_POWER_BUDGET, StreamPlanner.budgetFromDecoder(1000))
    }

    @Test fun eightScreensFitTheDecodeBudgetAndFocusedKeepsQuality() {
        val p = StreamPlanner(budgetPixelsPerSec = StreamPlanner.DEFAULT_BUDGET)
        val demands = (1..8).map { d(it, true, 900f, focused = it == 3) }
        val plans = p.plan(demands)
        assertTrue(plans.sumOf { it.pixelsPerSecond } <= p.budgetPixelsPerSec)
        val focused = plans.first { it.id == 3 }
        assertTrue("focused stays the sharpest", plans.all { it.height <= focused.height })
        assertTrue(plans.all { it.state == StreamState.ACTIVE })
    }

    @Test fun tinyBudgetLowersFrameRateOfUnfocused() {
        val p = StreamPlanner(budgetPixelsPerSec = 3L * 640 * 360 * 30)
        val plans = p.plan((1..6).map { d(it, true, 900f, focused = it == 1) })
        assertTrue(plans.filter { it.id != 1 }.any { it.fps < 30 })
        assertEquals(30, plans.first { it.id == 1 }.fps)
    }

    @Test fun apparentHeight() {
        val px = StreamPlanner.apparentHeightPx(0.3f, 1.0f, 1080, Math.toRadians(90.0).toFloat())
        assertTrue(px in 200f..230f)
    }

    @Test fun lowPowerAdvisorSuggestsOnSustainedSlowFrames() {
        val a = LowPowerAdvisor(windowSec = 1f, cooldownSec = 60f)
        var t = 0L
        var suggested = false
        repeat(200) { t += 25; if (a.onFrame(t, 25f, 60, false)) suggested = true }
        assertTrue(suggested)
        // Not again within the cooldown.
        var again = false
        repeat(100) { t += 25; if (a.onFrame(t, 25f, 60, false)) again = true }
        assertFalse(again)
        val ok = LowPowerAdvisor(windowSec = 1f)
        var t2 = 0L
        var any = false
        repeat(200) { t2 += 16; if (ok.onFrame(t2, 16f, 60, false)) any = true }
        assertFalse(any)
    }
}

class DeskLayoutTest {
    private fun screens(n: Int) = (1..n).map {
        ScreenState(it, ScreenKind.PC_MONITOR, ScreenPose(0f, 0f, 1.2f), ScreenSize.fromDiagonal(27f, 16f / 9f), source = "monitor:$it")
    }

    @Test fun eightPcScreensAllowed() {
        assertTrue(ScreenLimits.canAdd(screens(9), ScreenKind.PC_MONITOR))
        assertFalse(ScreenLimits.canAdd(screens(ScreenLimits.MAX_PC_SCREENS), ScreenKind.PC_MONITOR))
    }

    @Test fun grid2x3HasTwoRowsWithoutOverlap() {
        val laid = LayoutEngine.desk(screens(6), SnapLayout.DESK_GRID_2X3, 0f, 1.2f)
        assertEquals(3, laid.count { it.pose.pitch > 0f })
        assertEquals(3, laid.count { it.pose.pitch < 0f })
        for (a in laid) for (b in laid) if (a !== b) assertFalse(LayoutEngine.overlaps(a, b))
        assertTrue(laid.all { kotlin.math.abs(it.size.diagonalIn - 24f) < 0.5f })
        // Order kept: first screen is top-left (largest yaw, positive pitch).
        assertTrue(laid[0].pose.pitch > 0f && laid[0].pose.yaw > laid[1].pose.yaw)
    }

    @Test fun arcHasNoOverlapAndKeepsPortraitAspect() {
        val list = screens(5).toMutableList()
        list[2] = list[2].copy(size = ScreenSize.fromDiagonal(27f, 9f / 16f))
        val laid = LayoutEngine.desk(list, SnapLayout.DESK_ARC, 0f, 1.2f)
        for (a in laid) for (b in laid) if (a !== b) assertFalse(LayoutEngine.overlaps(a, b))
        assertTrue(laid[2].size.heightM > laid[2].size.widthM)
        assertTrue(laid.all { it.pose.pitch == 0f })
    }

    @Test fun moreThanSixGoesToASecondRow() {
        val laid = LayoutEngine.desk(screens(8), SnapLayout.DESK_ARC, 0f, 1.2f)
        assertEquals(2, laid.map { it.pose.pitch }.distinct().size)
    }
}
