package com.deskvr.core.stream

import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What the phone knows about one PC screen this frame. */
data class StreamDemand(
    val id: Int,
    /** True if any part of the screen is inside the field of view. */
    val inView: Boolean,
    /** Height of the screen on the eye buffer, in pixels (apparent size). */
    val apparentHeightPx: Float,
    /** Source aspect ratio (width / height). */
    val aspect: Float,
    /** The screen being touched/grabbed/focused gets priority. */
    val focused: Boolean = false,
    /** Seconds since the screen left the view (0 while in view). */
    val outOfViewSec: Float = 0f,
)

enum class StreamState { ACTIVE, SLOW, PAUSED }

/** Instruction for one stream. Width/height are what to request from the PC. */
data class StreamPlan(val id: Int, val state: StreamState, val width: Int, val height: Int, val fps: Int) {
    val pixelsPerSecond: Long get() = if (state == StreamState.PAUSED) 0 else width.toLong() * height * fps
}

/**
 * Automatic performance management for many PC screens:
 *  - screens in view stream at full rate; out of view they drop to [slowFps], then pause after [pauseAfterSec];
 *  - resolution follows apparent size (no point decoding 1440p for a screen 300 px tall), snapped to
 *    steps so it doesn't reconnect constantly;
 *  - the total decode load (pixels per second) is capped at [budgetPixelsPerSec]; over budget, the
 *    least important streams are scaled down first, never the focused one below [minHeight].
 */
class StreamPlanner(
    var budgetPixelsPerSec: Long = DEFAULT_BUDGET,
    var activeFps: Int = 30,
    var slowFps: Int = 5,
    // 30 s, not 8: a hand-held phone glances away often, and every resume reopened the stream (a blink).
    var pauseAfterSec: Float = 30f,
    // 2160 = 4K. Only asked for when a screen is big enough in view to show it (and only delivered when
    // the Windows display itself is that large: the PC never upscales).
    var maxHeight: Int = 2160,
    var minHeight: Int = 360,
    /**
     * Screens that are streaming ask for at least this height (a 1920 x 1080 virtual monitor is then sent
     * at its full size). Following the apparent size alone sent small-looking screens at 540-720 px, which
     * looked soft (Dylan, 10 Dec: "make the quality better"), and every size step reopened the stream.
     * The decode budget below still shrinks streams when there are too many.
     */
    var activeMinHeight: Int = 1080,
) {
    fun plan(demands: List<StreamDemand>): List<StreamPlan> {
        val plans = demands.map { d ->
            val state = when {
                d.inView || d.focused -> StreamState.ACTIVE
                d.outOfViewSec < pauseAfterSec -> StreamState.SLOW
                else -> StreamState.PAUSED
            }
            // A screen that just left the view keeps its resolution (only its frame rate drops): dropping
            // to the minimum and back made every glance away reopen the stream, which flashed black on
            // Dylan's S23. Paused streams send nothing, so their size doesn't matter.
            val h = if (state == StreamState.PAUSED) minHeight
                else maxOf(snapHeight(d.apparentHeightPx * OVERSAMPLE), snapHeight(activeMinHeight.toFloat()))
            val fps = if (state == StreamState.ACTIVE) activeFps else slowFps
            StreamPlan(d.id, state, widthFor(h, d.aspect), h, fps)
        }.toMutableList()
        // Fit the budget: repeatedly shrink the largest non-focused active stream one step.
        val focused = demands.filter { it.focused }.map { it.id }.toSet()
        var guard = 0
        while (plans.sumOf { it.pixelsPerSecond } > budgetPixelsPerSec && guard++ < 200) {
            val idx = plans.indices
                .filter { plans[it].state != StreamState.PAUSED && plans[it].height > minHeight }
                .maxByOrNull { (if (plans[it].id in focused) 0 else 1_000_000_000L) + plans[it].pixelsPerSecond }
            if (idx == null) {
                // Everything is already at the minimum size: lower frame rate of non-focused streams.
                val j = plans.indices.firstOrNull { plans[it].id !in focused && plans[it].fps > slowFps && plans[it].state == StreamState.ACTIVE }
                    ?: break
                plans[j] = plans[j].copy(fps = (plans[j].fps / 2).coerceAtLeast(slowFps))
                continue
            }
            val p = plans[idx]
            val nh = stepDown(p.height)
            plans[idx] = p.copy(height = nh, width = widthFor(nh, demands.first { it.id == p.id }.aspect))
        }
        return plans
    }

    /** Height steps a stream may use. Snapping avoids reconnecting for every small head movement. */
    fun snapHeight(px: Float): Int {
        val target = px.coerceIn(minHeight.toFloat(), maxHeight.toFloat())
        return STEPS.filter { it in minHeight..maxHeight }.firstOrNull { it >= target } ?: maxHeight
    }

    private fun stepDown(h: Int): Int = STEPS.filter { it in minHeight until h }.maxOrNull() ?: minHeight

    private fun widthFor(h: Int, aspect: Float): Int {
        val w = (h * aspect.coerceIn(0.3f, 4f)).roundToInt()
        return w - (w % 2)
    }

    companion object {
        val STEPS = listOf(360, 480, 540, 720, 900, 1080, 1440, 2160)
        /** A little extra resolution so text stays crisp after lens distortion and mip filtering. */
        const val OVERSAMPLE = 1.25f
        /** ~4 x 1080p30 decoded per second: within what Exynos/Snapdragon S21-S23 decoders sustain. */
        const val DEFAULT_BUDGET = 4L * 1920 * 1080 * 30
        const val LOW_POWER_BUDGET = 2L * 1280 * 720 * 30

        /**
         * Decode budget from what the phone's hardware H.264 decoder reports it sustains ([measuredPixelsPerSec],
         * from MediaCodec's maker-measured achievable frame rates or performance points). Three quarters of
         * it, because several streams decoding at once are less efficient than one, and the camera and
         * GPU share the same memory bus. Falls back to [DEFAULT_BUDGET] when nothing was reported.
         */
        fun budgetFromDecoder(measuredPixelsPerSec: Long): Long =
            if (measuredPixelsPerSec <= 0) DEFAULT_BUDGET
            else (measuredPixelsPerSec * 3 / 4).coerceIn(LOW_POWER_BUDGET, MAX_BUDGET)

        /** Upper bound whatever a decoder claims: 3 x 4K30 + headroom. */
        const val MAX_BUDGET = 1_000_000_000L

        /** Apparent height in eye pixels of a screen [heightM] tall at [distanceM], for an eye [fovYRad] high. */
        fun apparentHeightPx(heightM: Float, distanceM: Float, eyeHeightPx: Int, fovYRad: Float): Float {
            val ang = 2f * kotlin.math.atan(heightM / (2f * distanceM.coerceAtLeast(0.1f)))
            return eyeHeightPx * ang / fovYRad
        }

        /** Equal-share helper for diagnostics: the 16:9 height each of [n] streams could have within budget. */
        fun fairHeight(budget: Long, n: Int, fps: Int): Int =
            if (n <= 0) 0 else sqrt(budget.toDouble() / n / fps * 9.0 / 16.0).toInt()
    }
}

/**
 * Suggests low-power mode when frames are consistently slow: average frame time over the last
 * [windowSec] is above the target by [slackPct] percent. Suggests at most once per [cooldownSec].
 */
class LowPowerAdvisor(
    private val windowSec: Float = 10f,
    private val slackPct: Float = 25f,
    private val cooldownSec: Float = 300f,
) {
    private var sumMs = 0.0
    private var count = 0
    private var windowStartMs = -1L
    private var lastSuggestMs = Long.MIN_VALUE / 2

    /** Feed one frame. Returns true when it is time to suggest low-power mode. */
    fun onFrame(nowMs: Long, frameMs: Float, targetHz: Int, lowPowerOn: Boolean): Boolean {
        if (lowPowerOn) { reset(nowMs); return false }
        if (windowStartMs < 0) windowStartMs = nowMs
        sumMs += frameMs; count++
        if (nowMs - windowStartMs < windowSec * 1000) return false
        val avg = sumMs / count
        val target = 1000.0 / targetHz
        reset(nowMs)
        if (avg > target * (1 + slackPct / 100f) && nowMs - lastSuggestMs > cooldownSec * 1000) {
            lastSuggestMs = nowMs
            return true
        }
        return false
    }

    private fun reset(nowMs: Long) { sumMs = 0.0; count = 0; windowStartMs = nowMs }
}
