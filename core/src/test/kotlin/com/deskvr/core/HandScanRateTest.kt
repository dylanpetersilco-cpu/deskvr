package com.deskvr.core

import com.deskvr.core.hand.HandScanRate
import org.junit.Test
import org.junit.Assert.assertEquals

class HandScanRateTest {
    @Test fun fullRateWhileHandsAreSeen() {
        assertEquals(30, HandScanRate.fps(30, 0L, holding = false))
        assertEquals(30, HandScanRate.fps(30, 999L, holding = false))
        assertEquals(60, HandScanRate.fps(60, 500L, holding = false))
    }

    @Test fun idleRateWithNoHandForASecond() {
        assertEquals(15, HandScanRate.fps(30, 1000L, holding = false))
        assertEquals(15, HandScanRate.fps(30, Long.MAX_VALUE, holding = false))
        assertEquals(30, HandScanRate.fps(60, 5000L, holding = false))
    }

    @Test fun neverSlowerThanAUserChoseAndNeverSlowedWhileHolding() {
        assertEquals(10, HandScanRate.fps(10, 5000L, holding = false))
        assertEquals(30, HandScanRate.fps(30, 5000L, holding = true))
    }

    /**
     * A simulated 10-minute session on a 30 fps camera: hands in view 45% of the time in 4-20 s spells
     * (typing on a real keyboard, watching video, reaching for screens). Counts model runs with and without the
     * idle rate, and the worst extra wait for a raised hand to be first seen.
     */
    @Test fun simulatedSessionRunsTheModelLessOftenAndPicksHandsUpQuickly() {
        val rnd = java.util.Random(7)
        val frameMs = 1000.0 / 30
        val spells = ArrayList<Pair<Long, Long>>()
        var t = 0L
        while (t < 600_000L) {
            val off = 4_000L + rnd.nextInt(16_000); val on = 4_000L + rnd.nextInt(14_000)
            spells += (t + off) to (t + off + on); t += off + on
        }
        fun handAt(ms: Long) = spells.any { ms >= it.first && ms < it.second }
        fun run(idle: Boolean): Pair<Int, Long> {
            var runs = 0; var lastRun = -1_000_000L; var lastHand = Long.MIN_VALUE / 2; var worstWait = 0L
            var cam = 0.0
            var spellIdx = 0
            while (cam < 600_000.0) {
                val now = cam.toLong()
                val fps = if (idle) HandScanRate.fps(30, now - lastHand, false) else 30
                if (now - lastRun >= HandScanRate.intervalMs(fps) - 1) {
                    lastRun = now; runs++
                    if (handAt(now)) {
                        while (spellIdx < spells.size && spells[spellIdx].second <= now) spellIdx++
                        if (now - lastHand > 200) worstWait = maxOf(worstWait, now - spells[spellIdx].first)
                        lastHand = now
                    }
                }
                cam += frameMs
            }
            return runs to worstWait
        }
        val (always, waitAlways) = run(idle = false)
        val (withIdle, waitIdle) = run(idle = true)
        println("HandScanRate sim: model runs ${always} -> ${withIdle} (-${(always - withIdle) * 100 / always}%), " +
            "worst first-sight wait ${waitAlways} ms -> ${waitIdle} ms")
        org.junit.Assert.assertTrue(withIdle < always * 0.8)
        org.junit.Assert.assertTrue(waitIdle <= 70L)
    }
}
