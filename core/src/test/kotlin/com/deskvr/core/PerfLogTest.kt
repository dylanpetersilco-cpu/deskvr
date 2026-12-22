package com.deskvr.core

import com.deskvr.core.perf.PerfLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfLogTest {
    @Test fun medianAndPercentiles() {
        val p = PerfLog()
        for (i in 1..100) p.add("fps", i.toFloat())
        val s = p.stats("fps")!!
        assertEquals(100, s.count); assertEquals(1f, s.min); assertEquals(100f, s.max)
        assertEquals(50f, s.median, 1f); assertEquals(95f, s.p95, 1f)
    }

    @Test fun unmeasuredValuesAreIgnored() {
        val p = PerfLog()
        p.add("latency (ms)", -1f); p.add("latency (ms)", Float.NaN)
        assertNull(p.stats("latency (ms)"))
    }

    @Test fun keepsOnlyTheNewestSamples() {
        val p = PerfLog(maxSamples = 3)
        for (v in listOf(100f, 1f, 2f, 3f)) p.add("x", v)
        assertEquals(3f, p.stats("x")!!.max)
    }

    @Test fun batteryDrainOnlyWhenMeaningful() {
        val p = PerfLog()
        p.tick(0, 80, false)
        p.tick(300_000, 78, false)
        assertNull(p.batteryPerHour()) // 5 minutes: too short
        p.tick(1_800_000, 70, false)
        assertEquals(20f, p.batteryPerHour()!!, 0.01f)
        p.tick(1_900_000, 70, true)
        assertNull(p.batteryPerHour())
    }

    @Test fun reportListsEveryMetric() {
        val p = PerfLog()
        p.tick(0, -1, false)
        p.add("frame rate (fps)", 59f); p.add("camera picture age (ms)", 48f)
        p.tick(2000, -1, false)
        val r = p.report("DeskVR session")
        assertTrue(r.contains("frame rate (fps): median 59.0"))
        assertTrue(r.contains("camera picture age (ms): median 48.0"))
        assertTrue(r.contains("Session length: 2 s"))
    }
}
