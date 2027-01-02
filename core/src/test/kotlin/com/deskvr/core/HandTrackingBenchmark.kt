package com.deskvr.core

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.filter.HandSmoother
import com.deskvr.core.filter.LandmarkFilter
import com.deskvr.core.hand.GestureClassifier
import com.deskvr.core.hand.HandGesture
import com.deskvr.core.hand.HandLandmarks
import com.deskvr.core.hand.HandShapes
import com.deskvr.core.hand.LM
import com.deskvr.core.hand.LandmarkPredictor
import com.deskvr.core.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * A simulated hand-tracking stream (30 results a second, MediaPipe-sized jitter) run through the phone's
 * hand pipeline: smoothing -> gesture classifier -> pinch, plus the landmark predictor. Used to measure the
 * 18 Dec smoothing change before and after (HandTrackingBenchmarkTest). The hand is the HandFixtures hand at
 * 0.7 scale (palm ~52 px across a 640 px picture, about an arm's length away).
 *
 * Jitter: each landmark +-1.2 px (1 sigma) on its own plus +-0.8 px for the whole hand, a typical still-hand
 * wobble for MediaPipe's hand model at this size. 1 px is about 0.1 degree of view on the S23 camera.
 */
object HandTrackingBenchmark {
    const val DT_MS = 33L
    const val DEG_PER_PX = 66f / 640f

    /** Anything that smooths a stream of landmarks the way HandTracker does. */
    interface Smoother {
        fun filter(xyz: FloatArray, tSec: Double)
        fun missing(tSec: Double)
    }

    /** Before 18 Dec: one One Euro filter per number, reset whenever the hand is missing from a result. */
    class Old : Smoother {
        private val f = LandmarkFilter(1.5, 0.02, 1.0)
        override fun filter(xyz: FloatArray, tSec: Double) = f.filter(xyz, tSec)
        override fun missing(tSec: Double) = f.reset()
    }

    class New(minCutoff: Double = HandSmoother.DEFAULT_MIN_CUTOFF, beta: Double = HandSmoother.DEFAULT_BETA, deadband: Double = HandSmoother.DEFAULT_DEADBAND,
              dCutoff: Double = HandSmoother.DEFAULT_D_CUTOFF, shapeDeadband: Double = HandSmoother.DEFAULT_SHAPE_DEADBAND,
              shapeBeta: Double = HandSmoother.DEFAULT_SHAPE_BETA) : Smoother {
        private val f = HandSmoother(minCutoff, beta, dCutoff, deadband, shapeDeadband = shapeDeadband, shapeBeta = shapeBeta)
        override fun filter(xyz: FloatArray, tSec: Double) = f.filter(xyz, tSec, HandFixtures.W, HandFixtures.H)
        override fun missing(tSec: Double) = f.missing(tSec)
    }

    private val open = HandFixtures.openPalm().xyz
    private val pinched = HandFixtures.pinch().xyz

    /** Hand pose at pinch amount [p] (0 open, 1 pinched), centred at offset ([dx],[dy]) px. */
    fun pose(p: Float, dx: Float = 0f, dy: Float = 0f): FloatArray {
        val out = FloatArray(LM.COUNT * 3)
        for (i in 0 until LM.COUNT) {
            val x = open[i * 3] + (pinched[i * 3] - open[i * 3]) * p
            val y = open[i * 3 + 1] + (pinched[i * 3 + 1] - open[i * 3 + 1]) * p
            // Scale 0.7 around the wrist (320, 400 px).
            out[i * 3] = ((x * HandFixtures.W - 320f) * 0.7f + 320f + dx) / HandFixtures.W
            out[i * 3 + 1] = ((y * HandFixtures.H - 400f) * 0.7f + 400f + dy) / HandFixtures.H
        }
        return out
    }

    fun noisy(xyz: FloatArray, rnd: Random, sigmaPx: Float = 1.2f, commonPx: Float = 0.8f): FloatArray {
        val o = xyz.copyOf()
        val cx = gauss(rnd) * commonPx; val cy = gauss(rnd) * commonPx
        for (i in 0 until LM.COUNT) {
            o[i * 3] += (cx + gauss(rnd) * sigmaPx) / HandFixtures.W
            o[i * 3 + 1] += (cy + gauss(rnd) * sigmaPx) / HandFixtures.H
            o[i * 3 + 2] += gauss(rnd) * 0.002f
        }
        return o
    }

    private fun gauss(r: Random): Float {
        val u = r.nextDouble(1e-9, 1.0); val v = r.nextDouble()
        return (sqrt(-2 * kotlin.math.ln(u)) * cos(2 * PI * v)).toFloat()
    }

    /** Pinch point (as HandRuntime.pinchPoint) in pixels. */
    fun pinchPx(xyz: FloatArray): Pair<Float, Float> {
        val w = 0.65f
        return (xyz[LM.INDEX_TIP * 3] * w + xyz[LM.THUMB_TIP * 3] * (1 - w)) * HandFixtures.W to
            (xyz[LM.INDEX_TIP * 3 + 1] * w + xyz[LM.THUMB_TIP * 3 + 1] * (1 - w)) * HandFixtures.H
    }

    /** Minimum-jerk 0..1 easing (how a hand moves between two points). */
    fun minJerk(s: Double): Double { val t = s.coerceIn(0.0, 1.0); return t * t * t * (10 - 15 * t + 6 * t * t) }

    data class Stats(val stillJitterDeg: Float, val moveLagDeg: Float, val predictedErrDeg: Float,
                     val pinchDelayMs: Float, val falsePinches: Int, val missedPinches: Int, val aimSlipDeg: Float,
                     val recognisedAfterCloseStartMs: Float, val missedLightQuickPinches: Int, val slowPinchDelayMs: Float)

    /** Still hand, 10 s: RMS wobble of the pinch point. */
    fun stillJitter(s: Smoother, seed: Int = 1): Float {
        val rnd = Random(seed); val truth = pose(0f); val (tx, ty) = pinchPx(truth)
        var sum = 0.0; var n = 0
        for (k in 0 until 300) {
            val xyz = noisy(truth, rnd); s.filter(xyz, k * DT_MS / 1000.0)
            if (k < 30) continue
            val (x, y) = pinchPx(xyz); sum += ((x - tx) * (x - tx) + (y - ty) * (y - ty)).toDouble(); n++
        }
        return (sqrt(sum / n) * DEG_PER_PX).toFloat()
    }

    /**
     * Hand sweeps 200 px (~20 degrees) in 0.5 s and back, 6 times. Returns (mean error of the smoothed point
     * during the moves, mean error of the point predicted 40 ms ahead, as the headset does, vs. where the hand
     * really is 40 ms later), in degrees.
     */
    fun moveLag(s: Smoother, seed: Int = 2): Pair<Float, Float> {
        val rnd = Random(seed); val pred = LandmarkPredictor(maxAheadMs = 60)
        var lag = 0.0; var predErr = 0.0; var n = 0
        val cycleMs = 1000.0
        fun offset(tMs: Double): Float {
            val c = tMs % cycleMs
            return (200 * if (c < 500) minJerk(c / 500) else 1 - minJerk((c - 500) / 500)).toFloat()
        }
        for (k in 0 until 180) {
            val tMs = k * DT_MS.toDouble()
            val truth = pose(0f, offset(tMs))
            val xyz = noisy(truth, rnd); s.filter(xyz, tMs / 1000.0)
            pred.push(Array(LM.COUNT) { Vec3(xyz[it * 3], xyz[it * 3 + 1], xyz[it * 3 + 2]) }, tMs.toLong())
            if (k < 30) continue
            val moving = (tMs % 500) in 60.0..440.0
            if (!moving) continue
            val (x, y) = pinchPx(xyz); val (tx, ty) = pinchPx(truth)
            lag += hypot(x - tx, y - ty)
            val p = pred.at(tMs.toLong() + 40)!!
            val px = FloatArray(LM.COUNT * 3).also { for (i in 0 until LM.COUNT) { it[i * 3] = p[i].x; it[i * 3 + 1] = p[i].y } }
            val (ppx, ppy) = pinchPx(px); val (fx, fy) = pinchPx(pose(0f, offset(tMs + 40)))
            predErr += hypot(ppx - fx, ppy - fy)
            n++
        }
        return (lag / n * DEG_PER_PX).toFloat() to (predErr / n * DEG_PER_PX).toFloat()
    }

    /**
     * 40 pinches: open hand, fingers close over [closeMs], held 400 ms, open. Returns (mean ms from the moment the
     * true finger gap passes the close threshold to the classifier reporting PINCH, pinches never seen,
     * mean degrees the pinch point slid from where it was before the fingers started closing to where it is
     * when the pinch is recognised).
     */
    var lastSinceCloseStartMs = 0f
    /** Rewind (ms) used for [lastRewoundSlipDeg], like PrePinchAim.rewindMs. */
    var rewindMs = 120L
    /** Mean degrees between the pre-pinch point and the aim PrePinchAim would pick, after the last [pinchDelay]. */
    var lastRewoundSlipDeg = 0f

    fun pinchDelay(s: () -> Smoother, closeMs: Double = 150.0, seed: Int = 3, depth: Float = 1f, holdMs: Double = 400.0): Triple<Float, Int, Float> {
        val cfg = GestureConfig(); val rnd = Random(seed)
        var delay = 0.0; var seen = 0; var missed = 0; var slip = 0.0; var since = 0.0; var rewound = 0.0
        repeat(40) {
            val sm = s(); val cls = GestureClassifier(cfg)
            var crossMs = -1.0; var gotMs = -1.0
            val startMs = 300.0
            val (ax, ay) = pinchPx(pose(0f))
            val aim = com.deskvr.core.interact.PrePinchAim<Int>(rewindMs = rewindMs)
            for (k in 0 until 40) {
                val tMs = k * DT_MS.toDouble() + rnd.nextDouble(0.0, 33.0) * (if (k == 0) 1 else 0)
                val p = when {
                    tMs < startMs -> 0f
                    tMs < startMs + closeMs -> depth * minJerk((tMs - startMs) / closeMs).toFloat()
                    tMs < startMs + closeMs + holdMs -> depth
                    else -> 0f
                }
                val truth = pose(p)
                val trueRatio = HandShapes.measure(HandLandmarks(truth, com.deskvr.core.hand.Hand.RIGHT, HandFixtures.W, HandFixtures.H), cfg).pinchRatio
                if (crossMs < 0 && trueRatio < cfg.pinchCloseRatio) crossMs = tMs
                val xyz = noisy(truth, rnd); sm.filter(xyz, tMs / 1000.0)
                val g = cls.update(HandShapes.measure(HandLandmarks(xyz, com.deskvr.core.hand.Hand.RIGHT, HandFixtures.W, HandFixtures.H), cfg), tMs.toLong())
                val (x, y) = pinchPx(xyz)
                if (g == HandGesture.PINCH && gotMs < 0) {
                    gotMs = tMs
                    slip += hypot(x - ax, y - ay)
                    val picked = aim.pick(tMs.toLong())
                    val (rx, ry) = picked?.let { it.ray.origin.x to it.ray.origin.y } ?: (x to y)
                    rewound += hypot(rx - ax, ry - ay)
                }
                // Aim is recorded every frame the hand hovers (not while pinched); the ray origin carries the point.
                if (g != HandGesture.PINCH) aim.record(tMs.toLong(), 0, com.deskvr.core.math.Ray(Vec3(x, y, 0f), Vec3.FORWARD))
            }
            if (gotMs < 0 || crossMs < 0) missed++ else { delay += gotMs - crossMs; since += gotMs - startMs; seen++ }
        }
        lastSinceCloseStartMs = (since / seen.coerceAtLeast(1)).toFloat()
        lastRewoundSlipDeg = (rewound / seen.coerceAtLeast(1) * DEG_PER_PX).toFloat()
        return Triple((delay / seen.coerceAtLeast(1)).toFloat(), missed, (slip / seen.coerceAtLeast(1) * DEG_PER_PX).toFloat())
    }

    /**
     * False pinches: 60 s of a hand hovering with the fingers loosely near each other (finger gap 0.45-0.55
     * palm widths, just outside the 0.37 pinch), drifting and sweeping across the view, with one dropped
     * result in 15. Returns the number of PINCH starts.
     */
    fun falsePinches(s: Smoother, seed: Int = 4): Int {
        val cfg = GestureConfig(); val rnd = Random(seed); val cls = GestureClassifier(cfg)
        // Find the pinch amount whose finger gap is ~0.50 palm widths.
        val pNear = (0..100).map { it / 100f }.minBy {
            kotlin.math.abs(HandShapes.measure(HandLandmarks(pose(it), com.deskvr.core.hand.Hand.RIGHT, HandFixtures.W, HandFixtures.H), cfg).pinchRatio - 0.50f)
        }
        var starts = 0; var was = false
        for (k in 0 until 1800) {
            val tMs = k * DT_MS.toDouble()
            if (rnd.nextInt(15) == 0) { s.missing(tMs / 1000.0); continue }
            val wobble = (0.06 * kotlin.math.sin(tMs / 700.0) + 0.04 * kotlin.math.sin(tMs / 230.0)).toFloat()
            val sweep = (150 * kotlin.math.sin(tMs / 900.0)).toFloat()
            val xyz = noisy(pose(pNear + wobble, sweep, (40 * kotlin.math.sin(tMs / 1300.0)).toFloat()), rnd, 1.6f, 1.0f)
            s.filter(xyz, tMs / 1000.0)
            val g = cls.update(HandShapes.measure(HandLandmarks(xyz, com.deskvr.core.hand.Hand.RIGHT, HandFixtures.W, HandFixtures.H), cfg), tMs.toLong())
            val now = g == HandGesture.PINCH
            if (now && !was) starts++
            was = now
        }
        return starts
    }

    fun run(make: () -> Smoother): Stats {
        val (lag, pred) = moveLag(make())
        val (delay, missed, slip) = pinchDelay(make)
        val since = lastSinceCloseStartMs
        // A light, quick tap: fingers only just close (gap ~0.30 palm widths) for 120 ms.
        val light = lightDepth()
        val (_, missedLight, _) = pinchDelay(make, closeMs = 120.0, seed = 9, depth = light, holdMs = 120.0)
        val (slowDelay, _, _) = pinchDelay(make, closeMs = 350.0, seed = 10)
        return Stats(stillJitter(make()), lag, pred, delay, (4..8).sumOf { falsePinches(make(), it) }, missed, slip, since, missedLight, slowDelay)
    }

    /** Pinch amount at which the true finger gap is 0.30 palm widths. */
    fun lightDepth(): Float {
        val cfg = GestureConfig()
        return (0..100).map { it / 100f }.first {
            HandShapes.measure(HandLandmarks(pose(it), com.deskvr.core.hand.Hand.RIGHT, HandFixtures.W, HandFixtures.H), cfg).pinchRatio < 0.30f
        }
    }
}
