package com.deskvr.core.interact

/**
 * Drives the ~15 second reach calibration:
 *  1. Touch five dots (pinch on each) -> touch offset/scale.
 *  2. Hold your hand close to your chest for 3 s -> "near" palm distance.
 *  3. Stretch your arm toward the screens for 3 s -> "far" palm distance.
 * Pure logic: the renderer draws [currentDot] and [instruction] and feeds pinches and depth.
 */
class CalibrationController(
    private val dots: List<Pair<Float, Float>> = ReachCalibration.DOTS,
    private val holdMs: Long = 3000,
    private val settleMs: Long = 600,
) {
    enum class Step { IDLE, TOUCH, NEAR, FAR, DONE }

    var step = Step.IDLE
        private set
    var dotIndex = 0
        private set
    private val samples = ArrayList<ReachCalibration.Sample>()
    private val near = ArrayList<Float>()
    private val far = ArrayList<Float>()
    private var stepStartMs = 0L

    val active get() = step == Step.TOUCH || step == Step.NEAR || step == Step.FAR
    val currentDot: Pair<Float, Float>? get() = if (step == Step.TOUCH) dots.getOrNull(dotIndex) else null

    val instruction: String get() = when (step) {
        Step.IDLE -> ""
        Step.TOUCH -> "Pinch on the dot (${dotIndex + 1} of ${dots.size})"
        Step.NEAR -> "Hold your open hand close to your chest"
        Step.FAR -> "Now stretch your arm out toward the screens"
        Step.DONE -> "Calibration saved"
    }

    /** 0..1 over the whole calibration. */
    fun progress(nowMs: Long): Float = when (step) {
        Step.IDLE -> 0f
        Step.TOUCH -> dotIndex.toFloat() / dots.size * 0.5f
        Step.NEAR -> 0.5f + 0.25f * ((nowMs - stepStartMs).toFloat() / holdMs).coerceIn(0f, 1f)
        Step.FAR -> 0.75f + 0.25f * ((nowMs - stepStartMs).toFloat() / holdMs).coerceIn(0f, 1f)
        Step.DONE -> 1f
    }

    fun start(nowMs: Long) {
        samples.clear(); near.clear(); far.clear()
        dotIndex = 0; step = Step.TOUCH; stepStartMs = nowMs
    }

    fun cancel() { step = Step.IDLE }

    /** A pinch closed with the (uncalibrated) pinch point at image ([x], [y]). Returns true if used. */
    fun onPinch(x: Float, y: Float, nowMs: Long): Boolean {
        val dot = currentDot ?: return false
        samples += ReachCalibration.Sample(x, y, dot.first, dot.second)
        dotIndex++
        if (dotIndex >= dots.size) { step = Step.NEAR; stepStartMs = nowMs }
        return true
    }

    /** Every tracked frame: smoothed palm distance in metres (NaN if no hand). */
    fun onFrame(depthM: Float, nowMs: Long) {
        val t = nowMs - stepStartMs
        when (step) {
            Step.NEAR -> {
                if (t >= settleMs && depthM.isFinite()) near += depthM
                if (t >= holdMs) { step = Step.FAR; stepStartMs = nowMs }
            }
            Step.FAR -> {
                if (t >= settleMs && depthM.isFinite()) far += depthM
                if (t >= holdMs) step = Step.DONE
            }
            else -> Unit
        }
    }

    fun result(defaultNear: Float, defaultFar: Float): ReachCalibration.Result {
        val touch = ReachCalibration.fitTouch(samples)
        val (n, f) = ReachCalibration.fitReach(near, far, defaultNear, defaultFar)
        return ReachCalibration.Result(touch, n, f, ReachCalibration.rmsError(touch, samples))
    }
}
