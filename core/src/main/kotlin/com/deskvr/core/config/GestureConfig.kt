package com.deskvr.core.config

/**
 * Every tunable gesture threshold lives here. Values are starting points for a Galaxy S21-S23 rear
 * camera; tune them in Settings > Hands. Distances marked "palm widths" are divided by the hand's
 * apparent palm size, so they work at any distance from the camera.
 */
data class GestureConfig(
    // Pinch (click/scroll content): thumb tip to index tip, in palm widths (2D image).
    // CardboardXR's pinch study (same measure, MediaPipe hand model) read about 0.23 while pinched
    // and 1.8-2.1 open, and settled on 0.4 / 0.8 (adopted from the Windows-first branch, DECISIONS D-B3).
    val pinchCloseRatio: Float = 0.40f,
    val pinchOpenRatio: Float = 0.80f,
    val pinchCloseDebounceMs: Long = 35,
    val pinchOpenDebounceMs: Long = 60,
    /** A pinch only counts while the index fingertip is at least this far from the palm (so a fist is never a pinch). */
    val pinchIndexMinReach: Float = 1.05f,

    // Fist (grab windows): fingertip-to-palm-centre distance, in palm widths.
    val fistCurlBelow: Float = 1.00f,
    val fistReleaseAbove: Float = 1.30f,
    val fistDebounceMs: Long = 70,
    val fistReleaseDebounceMs: Long = 90,
    /** A finger counts as "out" (open hand, web pose) above this reach. */
    val fingerOutReach: Float = 1.35f,

    // Legacy 2D finger tests (debug view only).
    val fingerExtendRatio: Float = 1.10f,
    /** Thumb out: thumb tip farther than this many palm widths from the index knuckle. */
    val thumbExtendPalmRatio: Float = 0.60f,

    // Web-pose ("Spider-Man") timing.
    val webPoseHoldMs: Long = 250,
    val webPoseDropMs: Long = 150,
    val webPoseRearmMs: Long = 400,

    // Web menu.
    val menuIdleTimeoutMs: Long = 8000,
    val menuMidlineOffsetMeters: Float = 0.12f,

    // Open-palm recenter.
    val recenterHoldMs: Long = 1500,

    // One Euro filter on landmarks.
    val oneEuroMinCutoff: Float = 1.5f,
    val oneEuroBeta: Float = 0.02f,
    val oneEuroDCutoff: Float = 1.0f,

    // Hand geometry.
    val palmWidthMeters: Float = 0.085f,

    // Direct touch.
    /** Quick pinch-and-release shorter than this is a click. */
    val clickMaxMs: Long = 300,
    /** Pinch held still at least this long is a long press. */
    val longPressMs: Long = 550,
    /** Fingertip must move more than this (degrees of view) before a pinch becomes a drag/scroll. */
    val dragSlopDeg: Float = 1.2f,
    /** Magnetic snap: a target this close (degrees) to the fingertip still counts as touched. */
    val hoverSnapDeg: Float = 1.5f,
    /** The hovered target grows by this much (degrees) so hover doesn't flicker at its edge. */
    val hoverEnlargeDeg: Float = 2.5f,
    /** A different target must win for this long before hover switches to it. */
    val hoverSwitchMs: Long = 80,
    /** How far forward (0 = hand at your chest, 1 = arm stretched) a hand must be to hover. */
    val hoverMinReach: Float = 0.15f,
    /** Fingertip prediction ahead of the newest camera frame, to hide tracking latency. */
    val predictionMs: Long = 20,

    // Grab (move windows).
    /** Held window stays put this long after the hand disappears, then lets go gently. */
    val grabLossHoldMs: Long = 300,
    /** Hand motion smaller than this (degrees) is ignored while holding a window. */
    val grabDeadZoneDeg: Float = 0.25f,
    /** 0 = raw, 1 = very smooth (more lag). Low-pass on held-window motion. */
    val grabSmoothing: Float = 0.55f,

    // Depth (single camera: palm size vs. camera intrinsics, heavily smoothed).
    /** Palm-to-camera distance treated as "hand at your chest" (reach 0). */
    val reachNearM: Float = 0.22f,
    /** Palm-to-camera distance treated as "arm stretched out" (reach 1). */
    val reachFarM: Float = 0.58f,
    /** Window distance range covered by a full arm sweep while grabbing. */
    val windowNearM: Float = 0.5f,
    val windowFarM: Float = 4.0f,
    /** One Euro min cutoff for the depth estimate (lower = smoother). */
    val depthMinCutoff: Float = 0.6f,

    // Thumb-to-middle-finger pinch (a right-click on PC screens). Same measure and thresholds idea.
    val middlePinchCloseRatio: Float = 0.40f,
    val middlePinchOpenRatio: Float = 0.80f,

    // A hand must appear in this many hand-tracking results in a row before its pinches count,
    // so a hand sweeping through view doesn't click (CardboardXR k_SteadyResults).
    val steadyResults: Int = 2,
    // A hand FIRST seen farther than this from the camera (metres) is ignored: the palm detector
    // finds stray "hands" 0.9-1.7 m away. A hand already followed may go farther (CardboardXR k_MaxReach).
    val maxNewHandDistanceM: Float = 0.8f,

    // Latency hiding: landmarks are moved on by the palm's speed times the time since the result
    // arrived, times this gain, for at most predictionMaxMs (CardboardXR: 0.8, 150 ms). 0 turns it off.
    val predictionGain: Float = 0.8f,
    val predictionMaxMs: Long = 150,

    // The pointer ray aims through the index knuckle (steady while pinching) instead of the
    // fingertip, which jumps as the fingertips hide each other in a pinch.
    val rayThroughKnuckle: Boolean = true,

    // Drag gain when pushing/pulling a screen by moving the hand toward/away.
    val depthDragGain: Float = 3.0f,
) {
    /** Keeps every value in a range where the gesture logic still behaves. */
    fun clamped(): GestureConfig = copy(
        pinchCloseRatio = pinchCloseRatio.coerceIn(0.1f, 0.7f),
        pinchOpenRatio = pinchOpenRatio.coerceIn(pinchCloseRatio.coerceIn(0.1f, 0.7f) + 0.05f, 1.4f),
        fistCurlBelow = fistCurlBelow.coerceIn(0.7f, 1.3f),
        fistReleaseAbove = fistReleaseAbove.coerceIn(fistCurlBelow.coerceIn(0.7f, 1.3f) + 0.1f, 1.8f),
        clickMaxMs = clickMaxMs.coerceIn(150L, 800L),
        longPressMs = longPressMs.coerceIn(clickMaxMs.coerceIn(150L, 800L) + 150L, 2000L),
        reachNearM = reachNearM.coerceIn(0.12f, 0.6f),
        reachFarM = reachFarM.coerceIn(reachNearM.coerceIn(0.12f, 0.6f) + 0.12f, 0.9f),
        windowNearM = windowNearM.coerceIn(0.5f, 1.0f),
        windowFarM = windowFarM.coerceIn(2.0f, 4.0f),
        grabSmoothing = grabSmoothing.coerceIn(0f, 1f),
        depthMinCutoff = depthMinCutoff.coerceIn(0.1f, 3f),
        palmWidthMeters = palmWidthMeters.coerceIn(0.06f, 0.11f),
    )
}
