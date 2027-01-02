package com.deskvr.vr

import com.deskvr.core.config.GestureConfig
import com.deskvr.core.hand.DepthEstimator
import com.deskvr.core.hand.GestureClassifier
import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandGate
import com.deskvr.core.hand.HandGesture
import com.deskvr.core.hand.HandLandmarks
import com.deskvr.core.hand.HandMaskShape
import com.deskvr.core.hand.HandShape
import com.deskvr.core.hand.HoldTimer
import com.deskvr.core.hand.LM
import com.deskvr.core.hand.LandmarkPredictor
import com.deskvr.core.hand.WebPoseTracker
import com.deskvr.core.interact.GrabTarget
import com.deskvr.core.interact.HoverResolver
import com.deskvr.core.interact.PinchTouch
import com.deskvr.core.interact.PrePinchAim
import com.deskvr.core.interact.TwoFingerScroll
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.screens.ChromeHit
import com.deskvr.screens.ScreenEntity
import com.deskvr.ui.glass.GlassPanel as Panel
import com.deskvr.ui.glass.PanelSlider

/** Something a fingertip can touch. */
sealed class Target {
    /** A floating tile of Home's wall; [close] = the X on an open screen's card. */
    data class HomeTile(val index: Int, val close: Boolean = false) : Target()
    /** Home's wall between the tiles: a pinch there flicks it along. */
    object HomeWall : Target()
    data class PanelButtonT(val panel: Panel, val id: String) : Target()
    data class PanelSliderT(val panel: Panel, val slider: PanelSlider) : Target()
    data class KeyT(val key: com.deskvr.core.input.Key) : Target()

    /**
     * Part of a floating screen. Equality ignores the exact hit point, so hover snapping and
     * hysteresis see "the same target" while the fingertip moves across it.
     */
    class ScreenPart(val entity: ScreenEntity, val part: ChromeHit) : Target() {
        private val key: String get() = when (part) {
            is ChromeHit.Content -> "content"
            is ChromeHit.Handle -> "handle"
            is ChromeHit.Corner -> "corner${part.index}"
            is ChromeHit.TopButton -> "btn.${part.id}"
        }
        override fun equals(other: Any?) = other is ScreenPart && other.entity === entity && other.key == key
        override fun hashCode() = entity.id * 31 + key.hashCode()
        override fun toString() = "ScreenPart(${entity.id}, $key)"
    }

    /** Background of a panel: absorbs the touch but does nothing. */
    data class PanelBackground(val panel: Panel) : Target()

    /** A little screen on the tabletop model (pinch and drag it to move the real screen). */
    data class Miniature(val id: Int) : Target()

    /** The floating third-person camera (pinch and drag it to move it). */
    object CameraBody : Target()
}

data class Hit(val target: Target, val t: Float, val point: Vec3)

/** A pinch in progress: the target is locked when the pinch closes. [u],[v] are 0..1 on the target. */
class Touching(val target: Target, var u: Float, var v: Float, var point: Vec3)

/**
 * Per-hand tracking + interaction state, owned by the GL thread.
 * Landmarks are kept in image space and predicted to the camera frame being shown, so what you
 * touch is exactly where your hand appears in the passthrough.
 */
class HandRuntime(val hand: Hand, cfg: GestureConfig) {
    val classifier = GestureClassifier(cfg)
    val depth = DepthEstimator(cfg)
    val predictor = LandmarkPredictor(maxAheadMs = 60)
    val touch = PinchTouch(cfg)
    /** Ignores stray far-away "hands" and one-result flickers (from CardboardXR's study, DECISIONS D-B3). */
    val gate = HandGate(cfg.steadyResults, cfg.maxNewHandDistanceM)
    val hover = HoverResolver<Target>(cfg.hoverSnapDeg, cfg.hoverEnlargeDeg, cfg.hoverSwitchMs)
    val grabHover = HoverResolver<GrabTarget>(cfg.hoverSnapDeg, cfg.hoverEnlargeDeg, cfg.hoverSwitchMs)
    val web = WebPoseTracker(cfg)
    val palmHold = HoldTimer(cfg.recenterHoldMs)
    /** Open palm turned up (the tabletop gesture), held: see core.screens.PalmUp. */
    val palmUpHold = HoldTimer(com.deskvr.core.screens.PalmUp.HOLD_MS, graceMs = 150L)
    var palmUp = false
    /** Open palm toward you swiped sideways: next / previous scene (core PalmSwipe). */
    val palmSwipe = com.deskvr.core.hand.PalmSwipe()

    var present = false
    var lastSeenMs = 0L
    /** Newest landmarks from the tracker (image space). */
    var landmarks: HandLandmarks? = null
    var lastCaptureMs = 0L
    var shape: HandShape? = null
    var gesture = HandGesture.NONE
    var wasPinching = false
    /** When the current pinch began (render clock, ms). */
    var pinchStartMs = 0L
    /** Pinch start/end rules (fist forming, curl-no-grab); see [com.deskvr.core.interact.PinchLifecycle]. */
    val pinchLife = com.deskvr.core.interact.PinchLifecycle()

    /** Landmarks predicted to the passthrough frame on screen (drives the hand mask). */
    var shown: HandLandmarks? = null
    /** World landmarks matching [shown] (virtual hands, menu follow, recenter ring). */
    var world: Array<Vec3>? = null
    /** Touch ray through the pinch point (between index tip and thumb tip). */
    var touchRay: Ray? = null
    /** Recent hover aims, so a pinch clicks where you pointed just before the fingers closed. */
    val aim = PrePinchAim<Target>()
    /** Touch ray through the palm centre (window grabbing). */
    var palmRay: Ray? = null
    /** Ray through the palm from the un-predicted landmarks: closing the fingers barely moves it, so pinch drags are measured on it. */
    var steadyRay: Ray? = null
    /** 0 = hand near the body, 1 = arm stretched. */
    var reach = 0f
    /** Uncalibrated pinch point in the image (for the reach calibration). */
    var rawPinch: Pair<Float, Float>? = null
    var mask: HandMaskShape? = null
    /** Roomier shape that carries the camera picture of the hand over the screens. */
    var frontMask: HandMaskShape? = null

    var hoverTarget: Target? = null
    var touching: Touching? = null
    /** Two-finger scroll (index + middle together, DECISIONS 129) and the screen it is scrolling. */
    val twoFinger = TwoFingerScroll(cfg.twoFingerSlop)
    var scrolling: Touching? = null
    /** Ray through the point between the index and middle fingertips (two-finger scroll aim). */
    var scrollRay: Ray? = null
    var palmProgress = 0f
    /** This hand reads as an open palm toward you, free (not pinching or holding): one half of the two-palm recenter. */
    var palmOpen = false

    fun configure(cfg: GestureConfig) {
        classifier.config = cfg; depth.config = cfg; touch.config = cfg; web.config = cfg
        twoFinger.slop = cfg.twoFingerSlop
        palmHold.holdMs = cfg.recenterHoldMs
        gate.steadyResults = cfg.steadyResults; gate.maxNewDistanceM = cfg.maxNewHandDistanceM
        for (r in listOf(hover, grabHover)) { r.snapDeg = cfg.hoverSnapDeg; r.enlargeDeg = cfg.hoverEnlargeDeg; r.switchMs = cfg.hoverSwitchMs }
    }

    fun pushLandmarks(lm: HandLandmarks, captureMs: Long) {
        landmarks = lm
        lastCaptureMs = captureMs
        predictor.push(Array(LM.COUNT) { Vec3(lm.xyz[it * 3], lm.xyz[it * 3 + 1], lm.xyz[it * 3 + 2]) }, captureMs)
    }

    /** Landmarks extrapolated to camera time [timeMs] (capped, see [LandmarkPredictor]). */
    fun predictedAt(timeMs: Long): HandLandmarks? {
        val src = landmarks ?: return null
        val p = predictor.at(timeMs) ?: return src
        val xyz = FloatArray(LM.COUNT * 3)
        for (i in 0 until LM.COUNT) { xyz[i * 3] = p[i].x; xyz[i * 3 + 1] = p[i].y; xyz[i * 3 + 2] = p[i].z }
        return HandLandmarks(xyz, hand, src.imageWidth, src.imageHeight, src.score)
    }

    fun clearTracking() {
        landmarks = null; shown = null; world = null; touchRay = null; scrollRay = null; palmRay = null; steadyRay = null; mask = null; frontMask = null
        hoverTarget = null; shape = null; aim.clear()
        predictor.reset(); depth.reset(); classifier.reset(); hover.reset(); grabHover.reset()
        gesture = HandGesture.NONE; wasPinching = false; pinchLife.reset(); reach = 0f; palmOpen = false; palmUp = false
        palmSwipe.reset()
    }

    private fun palmOf(w: Array<Vec3>): Vec3 =
        (w[LM.WRIST] + w[LM.INDEX_MCP] + w[LM.MIDDLE_MCP] + w[LM.RING_MCP] + w[LM.PINKY_MCP]) / 5f

    fun palmCenter(): Vec3? = world?.let { w ->
        (w[LM.WRIST] + w[LM.INDEX_MCP] + w[LM.MIDDLE_MCP] + w[LM.RING_MCP] + w[LM.PINKY_MCP]) / 5f
    }

    companion object {
        /** Weight of the index tip in the pinch point (the rest is the thumb tip). */
        const val PINCH_INDEX_WEIGHT = 0.65f

        /** Image point used for touching: mostly the index tip, pulled toward the thumb. It barely moves as a pinch closes. */
        fun pinchPoint(lm: HandLandmarks): Pair<Float, Float> {
            val w = PINCH_INDEX_WEIGHT
            return (lm.nx(LM.INDEX_TIP) * w + lm.nx(LM.THUMB_TIP) * (1f - w)) to
                (lm.ny(LM.INDEX_TIP) * w + lm.ny(LM.THUMB_TIP) * (1f - w))
        }

        /** Image point used for two-finger scrolling: halfway between the index and middle fingertips. */
        fun twoFingerPoint(lm: HandLandmarks): Pair<Float, Float> =
            (lm.nx(LM.INDEX_TIP) + lm.nx(LM.MIDDLE_TIP)) / 2f to (lm.ny(LM.INDEX_TIP) + lm.ny(LM.MIDDLE_TIP)) / 2f

        /** Image point used for grabbing: the palm centre (stable while the hand closes into a fist). */
        fun palmPoint(lm: HandLandmarks): Pair<Float, Float> {
            val ids = intArrayOf(LM.WRIST, LM.INDEX_MCP, LM.MIDDLE_MCP, LM.RING_MCP, LM.PINKY_MCP)
            var x = 0f; var y = 0f
            for (i in ids) { x += lm.nx(i); y += lm.ny(i) }
            return x / ids.size to y / ids.size
        }
    }
}
