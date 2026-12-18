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
    // Dylan's S23 + PC MediaPipe (10 Dec 2026): pinched 0.14-0.35, open 0.54-1.3.
    val pinchCloseRatio: Float = 0.37f, // 17 Dec: was 0.40 (false clicks); 0.37 is the tightest that still catches every recorded real pinch
    val pinchOpenRatio: Float = 0.65f,
    /**
     * When the index finger is half curled (reach between [pinchIndexMinReach] and [pinchIndexOpenReach]) a
     * pinch must close tighter than this: fists read 0.2-0.75 with the thumb over the fingers, and a
     * pinch with the other fingers curled (the usual way to pinch) reads 0.19-0.26.
     */
    val pinchCloseCurledRatio: Float = 0.30f,
    val pinchIndexOpenReach: Float = 0.75f,
    val pinchCloseDebounceMs: Long = 70, // 17 Dec: was 35; a pinch must read closed for ~2 hand results
    val pinchOpenDebounceMs: Long = 60,
    /** A pinch only counts while the index fingertip is at least this far from the palm (so a fist is never a pinch). */
    val pinchIndexMinReach: Float = 0.45f,

    // Fist (grab windows): fingertip-to-palm-centre distance, in palm widths.
    // Measured on Dylan's Galaxy S23 with the PC's MediaPipe (10 Dec 2026): a real fist reads 0.13-0.56
    // on index/middle/ring, a stretched hand 0.95-1.35 (fingers pointing away from the camera are
    // foreshortened, so "straight" is far below the 1.7 the first, untested values assumed). The old
    // 1.00 / 1.35 called almost every hand a fist and made the web pose impossible.
    // Second round of logs: fists read middle/ring 0.13-0.48, index 0.32-0.62; pinches look like fists
    // except for the thumb, so a closed pinch is checked first (see GestureClassifier).
    /** Middle and ring must both be below this for a fist. */
    val fistCurlBelow: Float = 0.55f,
    /** ...and the index below this, and the pinky below [fistPinkyBelow]. */
    val fistIndexBelow: Float = 0.70f,
    val fistPinkyBelow: Float = 0.80f,
    /** A held fist ends when middle and ring average above this (fingers clearly opening), or index > 0.95. */
    val fistReleaseAbove: Float = 0.80f,
    val fistDebounceMs: Long = 70,
    /** Held fists flickered to NONE for single frames and dropped the grab: ignore openings shorter than this. */
    val fistReleaseDebounceMs: Long = 200,
    /** A finger counts as "out" (open hand, web pose) above this reach; the short pinky gets 0.08 less. */
    val fingerOutReach: Float = 0.80f,
    /** Web pose: middle and ring count as curled below this reach. */
    val webCurlBelow: Float = 0.65f,

    // Two-finger scroll (DECISIONS 129): index and middle out and held together, ring and pinky curled.
    /** Index tip to middle tip, in palm widths, below which the two fingers count as "together" (side by side ~0.2-0.3; a V sign ~0.6+). */
    val twoFingerGapMax: Float = 0.40f,
    /** Once scrolling, the fingers may part up to this far before it ends (hysteresis, so a wobble doesn't drop the scroll). */
    val twoFingerGapRelease: Float = 0.55f,
    /** Ring and pinky count as curled below this reach. */
    val twoFingerCurlBelow: Float = 0.70f,
    /** The pose must hold this long before scrolling starts (stops passing hand shapes from scrolling). */
    val twoFingerDebounceMs: Long = 100,
    /** How far (fraction of the screen) the fingers move before the page starts to move, so a held hand's jitter doesn't scroll. */
    val twoFingerSlop: Float = 0.012f,

    // Legacy 2D finger tests (debug view only).
    val fingerExtendRatio: Float = 1.10f,
    /** Thumb out: thumb tip farther than this many palm widths from the index knuckle. */
    val thumbExtendPalmRatio: Float = 0.60f,

    // Web-pose timing (thumb, index and little finger out).
    val webPoseHoldMs: Long = 250,
    val webPoseDropMs: Long = 150,
    val webPoseRearmMs: Long = 400,

    // Web menu.
    val menuIdleTimeoutMs: Long = 8000,
    val menuMidlineOffsetMeters: Float = 0.12f,

    // Open-palm recenter.
    val recenterHoldMs: Long = 1500,

    // Hand smoothing (core.filter.HandSmoother, 18 Dec, DECISIONS 129): Hz while still, extra Hz per palm width a
    // second of movement, Hz of the speed estimate. Was a per-number One Euro at 1.5 / 0.02 / 1.0 in image units,
    // which trailed a moving hand by ~100 ms (HandTrackingBenchmarkTest).
    // 18 Dec afternoon (DECISIONS 136): beta 4.0 -> 2.5 for the hand's position (the fingers keep their own, HandSmoother).
    val oneEuroMinCutoff: Float = 0.8f,
    val oneEuroBeta: Float = 2.5f,
    val oneEuroDCutoff: Float = 2.0f,

    // Hand geometry.
    val palmWidthMeters: Float = 0.085f,

    // Direct touch.
    /**
     * Quick pinch-and-release shorter than this is a click. 450 ms, not 300: with the camera at
     * 30 fps plus the pinch debounce, an ordinary pinch on real hardware often lasted 300-450 ms and
     * was thrown away as "hesitant" (Dylan, 2026-12-10: "clicking works but it doesn't see my pinch").
     */
    val clickMaxMs: Long = 450,
    /** Pinch held still at least this long is a long press (right click on a PC screen). */
    val longPressMs: Long = 900,
    /**
     * Fingertip must move more than this (degrees of view) before a pinch becomes a drag/scroll.
     * 2.5, not 1.2: closing and opening the fingers, tracking jitter and a hand-held phone moved the
     * point more than 1.2 degrees, so many clicks turned into tiny scrolls instead.
     */
    val dragSlopDeg: Float = 6f,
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
    val grabLossHoldMs: Long = 1500,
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

    // A hand must appear in this many hand-tracking results in a row before its pinches count,
    // so a hand sweeping through view doesn't click (CardboardXR k_SteadyResults).
    val steadyResults: Int = 2,
    // A hand FIRST seen farther than this from the camera (metres) is ignored: the palm detector
    // finds stray "hands" 0.9-1.7 m away. A hand already followed may go farther (CardboardXR k_MaxReach).
    val maxNewHandDistanceM: Float = 0.8f,
) {
    /** Keeps every value in a range where the gesture logic still behaves. */
    fun clamped(): GestureConfig = copy(
        pinchCloseRatio = pinchCloseRatio.coerceIn(0.1f, 0.7f),
        pinchOpenRatio = pinchOpenRatio.coerceIn(pinchCloseRatio.coerceIn(0.1f, 0.7f) + 0.05f, 1.4f),
        pinchCloseCurledRatio = pinchCloseCurledRatio.coerceIn(0.1f, pinchCloseRatio.coerceIn(0.1f, 0.7f)),
        fistCurlBelow = fistCurlBelow.coerceIn(0.45f, 0.9f),
        fistReleaseAbove = fistReleaseAbove.coerceIn(fistCurlBelow.coerceIn(0.45f, 0.9f) + 0.1f, 1.2f),
        clickMaxMs = clickMaxMs.coerceIn(150L, 800L),
        longPressMs = longPressMs.coerceIn(clickMaxMs.coerceIn(150L, 800L) + 150L, 2000L),
        reachNearM = reachNearM.coerceIn(0.12f, 0.6f),
        reachFarM = reachFarM.coerceIn(reachNearM.coerceIn(0.12f, 0.6f) + 0.12f, 0.9f),
        windowNearM = windowNearM.coerceIn(0.5f, 1.0f),
        windowFarM = windowFarM.coerceIn(2.0f, 4.0f),
        grabSmoothing = grabSmoothing.coerceIn(0f, 1f),
        depthMinCutoff = depthMinCutoff.coerceIn(0.1f, 3f),
        palmWidthMeters = palmWidthMeters.coerceIn(0.06f, 0.11f),
        oneEuroMinCutoff = oneEuroMinCutoff.coerceIn(0.2f, 3f),
        oneEuroBeta = oneEuroBeta.coerceIn(0f, 10f),
        oneEuroDCutoff = oneEuroDCutoff.coerceIn(0.5f, 5f),
    )
}
