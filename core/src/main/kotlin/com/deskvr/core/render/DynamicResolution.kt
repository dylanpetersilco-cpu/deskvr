package com.deskvr.core.render

/**
 * Dynamic eye-buffer resolution, the way standalone headsets do it: render each eye above the
 * panel's resolution (supersampling) while the phone keeps its frame rate, and step down when it
 * can't or when it heats up. Fed one sample a second with measured numbers only.
 *
 *  - Slow for 2 samples in a row (frame rate under 90 % of the target, or GPU busier than 90 %
 *    where the phone lets us read it): one step down, never below [minScale].
 *  - Thermal status MODERATE (2) caps the scale one step under [maxScale]; SEVERE (3) or worse caps it
 *    at [minScale].
 *  - Fast for 10 samples in a row (at least 97 % of the target, GPU under 75 % or unreadable): one step
 *    up, but not back to a level that was too slow during the last [retrySec] seconds, so it doesn't
 *    flip between two sizes (each change re-creates the eye buffers, a one-frame hitch).
 */
class DynamicResolution(
    maxScale: Float,
    minScale: Float = 1.0f,
    val step: Float = 0.1f,
    val retrySec: Float = 60f,
) {
    var maxScale: Float = maxScale
        private set
    var minScale: Float = minOf(minScale, maxScale)
        private set

    /** The scale to render at now. */
    var scale: Float = maxScale
        private set

    private var slowRun = 0
    private var fastRun = 0
    private var failedScale = Float.MAX_VALUE
    private var failedAtMs = Long.MIN_VALUE / 2

    /** Sets the user's chosen scale (the ceiling). Starts at it again. */
    fun setRange(maxScale: Float, minScale: Float = 1.0f) {
        if (maxScale == this.maxScale && minOf(minScale, maxScale) == this.minScale) return
        this.maxScale = maxScale
        this.minScale = minOf(minScale, maxScale)
        scale = maxScale
        slowRun = 0; fastRun = 0; failedScale = Float.MAX_VALUE
    }

    /**
     * One sample. [gpuBusyPct] NaN when the phone hides it; [thermalStatus] is PowerManager's
     * THERMAL_STATUS_* (0 none .. 6 shutdown). Returns true when [scale] changed.
     */
    fun onSample(nowMs: Long, fps: Float, targetHz: Int, gpuBusyPct: Float, thermalStatus: Int): Boolean {
        val before = scale
        val cap = when {
            thermalStatus >= 3 -> minScale
            thermalStatus == 2 -> maxOf(minScale, maxScale - step)
            else -> maxScale
        }
        val gpuKnown = !gpuBusyPct.isNaN() && gpuBusyPct >= 0f
        val slow = fps > 0f && (fps < targetHz * 0.90f || (gpuKnown && gpuBusyPct > 90f))
        val fast = fps >= targetHz * 0.97f && (!gpuKnown || gpuBusyPct < 75f)
        if (slow) { slowRun++; fastRun = 0 } else if (fast) { fastRun++; slowRun = 0 } else { slowRun = 0; fastRun = 0 }

        if (scale > cap + 1e-4f) {
            scale = cap
        } else if (slowRun >= 2 && scale > minScale + 1e-4f) {
            failedScale = scale; failedAtMs = nowMs
            scale = snap(maxOf(minScale, scale - step))
            slowRun = 0
        } else if (fastRun >= 10 && scale < cap - 1e-4f) {
            val next = snap(minOf(cap, scale + step))
            val blocked = next >= failedScale - 1e-4f && nowMs - failedAtMs < retrySec * 1000
            if (!blocked) scale = next
            fastRun = 0
        }
        return scale != before
    }

    private fun snap(v: Float): Float = Math.round(v * 100f) / 100f
}
