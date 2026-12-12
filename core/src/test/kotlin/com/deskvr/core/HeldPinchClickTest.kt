package com.deskvr.core

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.interact.PinchTouch
import com.deskvr.core.interact.TouchEvent
import com.deskvr.core.interact.TouchPoint
import com.deskvr.core.math.Vec3
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Dylan's goggles test, 12 Dec: every pinch on a screen was held 1-8 s (0.95, 1.2, 1.7, 3.1, 3.3, 4.7, 5.1,
 * 6.3 and 8.4 s), so with a 0.9 s long press and a 4 degree slop none was ever a left click.
 */
class HeldPinchClickTest {
    private fun dir(yawDeg: Float): Vec3 {
        val r = Math.toRadians(yawDeg.toDouble())
        return Vec3(-sin(r).toFloat(), 0f, -cos(r).toFloat())
    }

    private fun hold(ms: Long, driftDeg: Float, jitterDeg: Float = 0f): List<TouchEvent> {
        val t = PinchTouch(GestureConfig())
        val out = ArrayList<TouchEvent>()
        val p = TouchPoint(0.4f, 0.6f)
        out += t.press(p, dir(0f), 0)
        var now = 0L
        var i = 0
        while (now < ms) {
            now += 33; i++
            val yaw = driftDeg * now / ms + (if (i % 2 == 0) jitterDeg else -jitterDeg)
            t.move(p, dir(yaw), now)?.let { out += it }
        }
        out += t.release(p, now + 33)
        return out
    }

    @Test fun everyHoldTimeFromHisLogIsALeftClick() {
        for (ms in listOf(300L, 950L, 1200L, 1700L, 3100L, 4700L, 8400L)) {
            val ev = hold(ms, driftDeg = 0f, jitterDeg = 1.5f)
            assertTrue("held $ms ms: $ev", ev.last() is TouchEvent.Click)
            assertTrue("no drag for $ms ms", ev.none { it is TouchEvent.DragStart })
        }
    }

    @Test fun aSlowDriftDuringALongHoldIsStillAClick() {
        // 10 degrees of slow drift over 5 s (the hand sinking a little while held).
        val ev = hold(5000, driftDeg = 10f, jitterDeg = 1f)
        assertTrue("$ev", ev.last() is TouchEvent.Click)
    }

    @Test fun aQuickSwipeIsStillAScroll() {
        // 15 degrees in 400 ms.
        val ev = hold(400, driftDeg = 15f)
        assertTrue("$ev", ev.any { it is TouchEvent.DragStart } && ev.last() is TouchEvent.DragEnd)
    }
}
