package com.deskvr.core

import com.deskvr.core.hand.GestureClassifier
import com.deskvr.core.hand.HandGesture
import com.deskvr.core.hand.HandShape
import com.deskvr.core.hand.Yuv
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * On 10 Dec 2026 (position tracking on) Dylan's fists came through as FIST, OPEN, FIST ... and several
 * fists were never shown (raw=FIST shown=NONE), so no grab ever started. These guard the fist vote.
 */
class FlickeringFistTest {
    private fun shape(i: Float, m: Float, r: Float, p: Float, pinch: Float, thumbOut: Boolean = false) =
        HandShape(floatArrayOf(i, m, r, p), pinch, thumbOut, false)

    private val open = shape(1.28f, 1.35f, 1.23f, 1.10f, 1.07f, thumbOut = true)
    private val fist = shape(0.48f, 0.15f, 0.15f, 0.44f, 0.41f)
    private val frameMs = 100L // a slow, overloaded phone: about 10 hand results a second

    @Test fun aFlickeringFistStillStarts() {
        val c = GestureClassifier()
        var t = 0L
        c.update(open, t); t += frameMs
        c.update(fist, t); t += frameMs
        c.update(open, t); t += frameMs
        assertEquals(HandGesture.FIST, c.update(fist, t))
    }

    @Test fun aHeldFistSurvivesLoneOpenResults() {
        val c = GestureClassifier()
        var t = 0L
        repeat(3) { c.update(fist, t); t += frameMs }
        assertEquals(HandGesture.FIST, c.current)
        repeat(10) {
            assertEquals(HandGesture.FIST, c.update(open, t)); t += frameMs
            assertEquals(HandGesture.FIST, c.update(fist, t)); t += frameMs
        }
    }

    @Test fun openingTheHandStillEndsTheFist() {
        val c = GestureClassifier()
        var t = 0L
        repeat(3) { c.update(fist, t); t += frameMs }
        repeat(4) { c.update(open, t); t += frameMs }
        assertEquals(HandGesture.OPEN, c.current)
    }

    @Test fun yuvSubsamplingHalvesEachSide() {
        val w = 4; val h = 2
        val y = ByteArray(8) { if (it % 2 == 0) 235.toByte() else 16 } // white, black, white, black ...
        val uv = ByteArray(4) { 128.toByte() }
        val out = Yuv.toArgb(y, uv, uv, w, h, w, 2, 1, step = 2)
        assertEquals(2, out.size)
        // Kept the even (white) pixels, not the black ones.
        for (px in out) assertEquals(true, (px shr 16 and 0xff) > 240)
    }

    @Test fun aKnownHandIsNotRefusedAfterOneMissedResult() {
        val g = com.deskvr.core.hand.HandGate()
        g.onResult(0.4f); assertEquals(true, g.onResult(0.4f))
        g.onLost()
        // A fist reads "far" (narrower palm). As a new hand it would be refused; as the same hand it is not.
        assertEquals(false, com.deskvr.core.hand.HandGate().onResult(1.2f))
        assertEquals(true, g.onResult(1.2f, known = true))
    }
}
