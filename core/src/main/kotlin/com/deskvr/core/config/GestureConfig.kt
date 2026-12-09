package com.deskvr.core.config

/**
 * Every tunable gesture threshold lives here (one place, as requested).
 * Values are starting points; tune them in the Settings screen.
 */
data class GestureConfig(
    // Pinch: thumb-tip(4) to index-tip(8) distance divided by palm width, in the 2D image.
    // CardboardXR's pinch study (same measure, MediaPipe hand model) read about 0.23 while pinched
    // and 1.8-2.1 open, and settled on 0.4 / 0.8. The old 0.25 / 0.40 sat right on the pinched
    // value (missed pinches) and let a drag drop on a slight opening. See DECISIONS.md D-B3.
    val pinchCloseRatio: Float = 0.40f,
    val pinchOpenRatio: Float = 0.80f,
    val pinchCloseDebounceMs: Long = 35,
    val pinchOpenDebounceMs: Long = 60,

    // Finger extension: tip-to-wrist > PIP-to-wrist * fingerExtendRatio.
    val fingerExtendRatio: Float = 1.10f,
    // Thumb extended: thumb tip farther than thumbExtendPalmRatio * palm width from index MCP (5).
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
)
