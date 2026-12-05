package com.deskvr.core.config

/**
 * Every tunable gesture threshold lives here (one place, as requested).
 * Values are starting points; tune them in the Settings screen.
 */
data class GestureConfig(
    // Pinch: thumb-tip(4) to index-tip(8) distance divided by palm width.
    val pinchCloseRatio: Float = 0.25f,
    val pinchOpenRatio: Float = 0.40f,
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

    // Drag gain when pushing/pulling a screen by moving the hand toward/away.
    val depthDragGain: Float = 3.0f,
)
