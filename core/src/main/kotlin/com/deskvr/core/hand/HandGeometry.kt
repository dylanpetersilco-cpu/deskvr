package com.deskvr.core.hand

import com.deskvr.core.config.GestureConfig

enum class Finger(val mcp: Int, val pip: Int, val tip: Int) {
    INDEX(LM.INDEX_MCP, LM.INDEX_PIP, LM.INDEX_TIP),
    MIDDLE(LM.MIDDLE_MCP, LM.MIDDLE_PIP, LM.MIDDLE_TIP),
    RING(LM.RING_MCP, LM.RING_PIP, LM.RING_TIP),
    PINKY(LM.PINKY_MCP, LM.PINKY_PIP, LM.PINKY_TIP),
}

/** Snapshot of which fingers are extended. */
data class FingerState(
    val thumb: Boolean,
    val index: Boolean,
    val middle: Boolean,
    val ring: Boolean,
    val pinky: Boolean,
)

object HandGeometry {

    fun fingerExtended(h: HandLandmarks, f: Finger, cfg: GestureConfig): Boolean =
        h.dist(f.tip, LM.WRIST) > h.dist(f.pip, LM.WRIST) * cfg.fingerExtendRatio

    fun thumbExtended(h: HandLandmarks, cfg: GestureConfig): Boolean {
        val palm = h.palmWidthPx()
        if (palm < 1e-3f) return false
        return h.dist(LM.THUMB_TIP, LM.INDEX_MCP) > cfg.thumbExtendPalmRatio * palm
    }

    fun fingers(h: HandLandmarks, cfg: GestureConfig) = FingerState(
        thumb = thumbExtended(h, cfg),
        index = fingerExtended(h, Finger.INDEX, cfg),
        middle = fingerExtended(h, Finger.MIDDLE, cfg),
        ring = fingerExtended(h, Finger.RING, cfg),
        pinky = fingerExtended(h, Finger.PINKY, cfg),
    )

    /** Pinch ratio: thumb tip to index tip distance divided by palm width. */
    fun pinchRatio(h: HandLandmarks): Float {
        val palm = h.palmScalePx()
        if (palm < 1e-3f) return Float.MAX_VALUE
        return h.dist(LM.THUMB_TIP, LM.INDEX_TIP) / palm
    }

    /** Thumb tip to middle fingertip over palm width: the right-click pinch. */
    fun middlePinchRatio(h: HandLandmarks): Float {
        val palm = h.palmScalePx()
        if (palm < 1e-3f) return Float.MAX_VALUE
        return h.dist(LM.THUMB_TIP, LM.MIDDLE_TIP) / palm
    }

    /** Spider-Man web pose: index + pinky + thumb extended, middle + ring curled. Palm orientation ignored. */
    fun isWebPose(s: FingerState) = s.index && s.pinky && s.thumb && !s.middle && !s.ring

    /** "Rock on": like the web pose but thumb tucked. */
    fun isRockOn(s: FingerState) = s.index && s.pinky && !s.thumb && !s.middle && !s.ring

    fun isOpenPalm(s: FingerState) = s.thumb && s.index && s.middle && s.ring && s.pinky

    fun isFist(s: FingerState) = !s.index && !s.middle && !s.ring && !s.pinky

    /**
     * True if the palm (not the back of the hand) faces the camera.
     * Uses the 2D winding of wrist -> index MCP -> pinky MCP in the upright, unmirrored image (y down).
     * For a RIGHT hand with its palm toward the viewer, the index MCP is right of the pinky MCP,
     * which gives a negative cross product; LEFT hand is the mirror image.
     */
    fun palmFacesCamera(h: HandLandmarks): Boolean {
        val ax = h.px(LM.INDEX_MCP) - h.px(LM.WRIST); val ay = h.py(LM.INDEX_MCP) - h.py(LM.WRIST)
        val bx = h.px(LM.PINKY_MCP) - h.px(LM.WRIST); val by = h.py(LM.PINKY_MCP) - h.py(LM.WRIST)
        val cross = ax * by - ay * bx
        return if (h.hand == Hand.RIGHT) cross < 0f else cross > 0f
    }
}
