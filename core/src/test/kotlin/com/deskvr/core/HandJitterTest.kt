package com.deskvr.core

import com.deskvr.core.filter.HandSmoother
import com.deskvr.core.filter.LandmarkFilter
import com.deskvr.core.hand.LM
import com.deskvr.core.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The drawn hand, 18 Dec afternoon (DECISIONS 136). Dylan, in the goggles: "the hands are starting to look kind
 * of crazy, moving and really looking weird". Cause: the morning's snappier smoothing (DECISIONS 129) let more
 * wobble through, and the predictor then pushed every landmark along its own last-two-results velocity, up to
 * ~1.8x, so the fingers shook and stretched. This replays a simulated hand with the phone model's real-size
 * wobble (fingertips ~3 px, rest ~1.8 px, whole hand ~1.2 px), predicted 50 ms ahead as the headset does, and
 * measures what you SEE: frame-to-frame shake of the drawn landmarks, finger-shape wobble, overshoot when a
 * moving hand stops, and how far a hand moving at 300 px/s (a head turn) trails.
 */
class HandJitterTest {
    interface P { fun push(p: Array<Vec3>, t: Long); fun at(t: Long): Array<Vec3> }
    class OldPred : P {
        var prev: Array<Vec3>? = null; var cur: Array<Vec3>? = null; var pm = 0L; var cm = 0L
        override fun push(p: Array<Vec3>, t: Long) { prev = cur; pm = cm; cur = p; cm = t }
        override fun at(t: Long): Array<Vec3> { val c = cur!!; val p = prev ?: return c; val span = (cm - pm).coerceAtLeast(1)
            val k = (t - cm).coerceIn(0, 60).toFloat() / span; return Array(c.size) { c[it] + (c[it] - p[it]) * k } }
    }
    class NewPred : P {
        val p = com.deskvr.core.hand.LandmarkPredictor(60)
        override fun push(p: Array<Vec3>, t: Long) = this.p.push(p, t)
        override fun at(t: Long) = p.at(t)!!
    }
    class None : P { var c: Array<Vec3>? = null; override fun push(p: Array<Vec3>, t: Long) { c = p }; override fun at(t: Long) = c!! }

    fun noisy(xyz: FloatArray, r: Random, tip: Float, other: Float, common: Float): FloatArray {
        val o = xyz.copyOf(); val cx = g(r) * common; val cy = g(r) * common
        val tips = setOf(LM.THUMB_TIP, LM.INDEX_TIP, LM.MIDDLE_TIP, LM.RING_TIP, LM.PINKY_TIP, 3, 7, 11, 15, 19)
        for (i in 0 until LM.COUNT) { val s = if (i in tips) tip else other
            o[i*3] += (cx + g(r)*s)/HandFixtures.W; o[i*3+1] += (cy + g(r)*s)/HandFixtures.H; o[i*3+2] += g(r)*0.004f }
        return o
    }
    fun g(r: Random): Float { val u = r.nextDouble(1e-9, 1.0); val v = r.nextDouble(); return (sqrt(-2*kotlin.math.ln(u))*kotlin.math.cos(2*Math.PI*v)).toFloat() }

    data class R(val stillJit: Float, val moveJit: Float, val shapeWobble: Float, val overshoot: Float, val lag: Float)

    /** Shown hand (predicted ahead 50 ms) frame-to-frame jitter vs truth's own motion, px. */
    fun run(sm: () -> HandTrackingBenchmark.Smoother, pr: () -> P, noiseScale: Float = 1f): R {
        val rnd = Random(7)
        fun scenario(speedPx: Float, stopAt: Int): FloatArray {
            val s = sm(); val p = pr()
            var jit = 0.0; var shape = 0.0; var n = 0; var over = 0f; var lag = 0.0; var nl = 0
            var prevShown: FloatArray? = null; var prevTruth: FloatArray? = null
            for (k in 0 until 150) {
                val tMs = k * 33L
                val x = if (k < stopAt) speedPx * tMs / 1000f else speedPx * stopAt * 33 / 1000f
                val truth = HandTrackingBenchmark.pose(0f, x - if (speedPx > 0) 150f else 0f)
                val xyz = noisy(truth, rnd, 3f * noiseScale, 1.8f * noiseScale, 1.2f * noiseScale)
                s.filter(xyz, tMs / 1000.0)
                p.push(Array(LM.COUNT) { Vec3(xyz[it*3], xyz[it*3+1], xyz[it*3+2]) }, tMs)
                val a = p.at(tMs + 50)
                val shown = FloatArray(LM.COUNT*3).also { for (i in 0 until LM.COUNT) { it[i*3] = a[i].x * HandFixtures.W; it[i*3+1] = a[i].y * HandFixtures.H } }
                val xa = if (k + 1.5 < stopAt) speedPx * (tMs + 50) / 1000f else speedPx * stopAt * 33 / 1000f
                val t2 = HandTrackingBenchmark.pose(0f, xa - if (speedPx > 0) 150f else 0f)
                val tr = FloatArray(LM.COUNT*3).also { for (i in 0 until LM.COUNT) { it[i*3] = t2[i*3] * HandFixtures.W; it[i*3+1] = t2[i*3+1] * HandFixtures.H } }
                if (k > 20 && prevShown != null) {
                    // jitter: change of (shown - truth) between frames, all landmarks
                    var e = 0.0; var sh = 0.0
                    val cS = centre(shown); val cT = centre(tr)
                    for (i in 0 until LM.COUNT) {
                        val ex = (shown[i*3] - tr[i*3]) - (prevShown[i*3] - prevTruth!![i*3]); val ey = (shown[i*3+1] - tr[i*3+1]) - (prevShown[i*3+1] - prevTruth[i*3+1])
                        e += ex*ex + ey*ey
                        val dx = (shown[i*3] - cS.first) - (tr[i*3] - cT.first); val dy = (shown[i*3+1] - cS.second) - (tr[i*3+1] - cT.second)
                        sh += dx*dx + dy*dy
                    }
                    jit += sqrt(e / LM.COUNT); shape += sqrt(sh / LM.COUNT); n++
                    if (k >= stopAt) over = maxOf(over, cS.first - cT.first)
                    if (k < stopAt - 2) { lag += kotlin.math.abs(cS.first - cT.first); nl++ }
                }
                prevShown = shown; prevTruth = tr
            }
            return floatArrayOf((jit/n).toFloat(), (shape/n).toFloat(), over, if (nl > 0) (lag/nl).toFloat() else 0f)
        }
        val still = scenario(0f, 0)
        val move = scenario(300f, 100)
        return R(still[0], move[0], move[1], move[2], move[3])
    }

    class Old : HandTrackingBenchmark.Smoother { val f = LandmarkFilter(1.5, 0.02, 1.0)
        override fun filter(xyz: FloatArray, tSec: Double) = f.filter(xyz, tSec); override fun missing(tSec: Double) = f.reset() }

    /** The morning build test-0cf74b8 (DECISIONS 129) as installed when Dylan saw the shaking. */
    private fun morning() = HandTrackingBenchmark.New(0.8, 4.0, 2.5, 2.0, 2.5, 4.0)

    @Test fun drawnHandIsSteadyAgain() {
        for (ns in listOf(1f, 1.5f)) {
            val before = run({ Old() }, { OldPred() }, ns)
            val morning = run({ morning() }, { OldPred() }, ns)
            val now = run({ HandTrackingBenchmark.New() }, { NewPred() }, ns)
            println("JITTER noise x$ns before 18 Dec: $before")
            println("JITTER noise x$ns morning 18 Dec: $morning")
            println("JITTER noise x$ns now:            $now")
            assertTrue("still hand steadier than the morning build: $morning -> $now", now.stillJit < morning.stillJit * 0.4f)
            assertTrue("moving hand shakes less than the morning build: $morning -> $now", now.moveJit < morning.moveJit * 0.6f)
            assertTrue("fingers keep their shape: $morning -> $now", now.shapeWobble < morning.shapeWobble * 0.6f)
            assertTrue("no swing past a hand that stops: $now", now.overshoot < 1f)
            assertTrue("still steadier than before 18 Dec: $before -> $now", now.stillJit < before.stillJit && now.moveJit < before.moveJit)
            assertTrue("trails a head turn less than before 18 Dec: $before -> $now", now.lag < before.lag * 0.6f)
        }
    }

    @Test fun clicksAreNotSlowerThanTheMorningBuild() {
        val morning = HandTrackingBenchmark.run { morning() }
        val now = HandTrackingBenchmark.run { HandTrackingBenchmark.New() }
        println("JITTER clicks morning=$morning")
        println("JITTER clicks now=$now")
        assertTrue(now.pinchDelayMs <= morning.pinchDelayMs + 5f)
        assertTrue(now.slowPinchDelayMs <= morning.slowPinchDelayMs + 5f)
        assertTrue(now.missedLightQuickPinches <= morning.missedLightQuickPinches)
        assertTrue(now.falsePinches <= morning.falsePinches)
        assertEquals(0, now.missedPinches)
    }

    @Test fun aStillHandIsNotPredicted() {
        val p = com.deskvr.core.hand.LandmarkPredictor(60)
        val a = HandTrackingBenchmark.pose(0f)
        val pts = { dx: Float -> Array(LM.COUNT) { Vec3(a[it * 3] + dx, a[it * 3 + 1], a[it * 3 + 2]) } }
        p.push(pts(0f), 0); p.push(pts(0.001f), 33)   // ~0.6 px: wobble
        assertEquals(0.001f + a[0], p.at(80)!![0].x, 1e-6f)
        val q = com.deskvr.core.hand.LandmarkPredictor(60)
        for (k in 0..5) q.push(pts(k * 0.02f), k * 33L)  // a fast move: ~13 px a result
        val ahead = q.at(5 * 33L + 33)!![0].x - (a[0] + 0.1f)
        assertTrue("moving hand is predicted ahead: $ahead", ahead > 0.015f && ahead < 0.025f)
    }

    companion object {
        fun centre(a: FloatArray): Pair<Float, Float> { val ids = intArrayOf(0, 5, 9, 13, 17); var x = 0f; var y = 0f
            for (i in ids) { x += a[i*3]; y += a[i*3+1] }; return x/5 to y/5 }
    }
}

