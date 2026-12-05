package com.deskvr.vr

import com.deskvr.content.PointerAction
import com.deskvr.core.config.GestureConfig
import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandLandmarks
import com.deskvr.core.hand.HoldTimer
import com.deskvr.core.hand.LM
import com.deskvr.core.hand.PinchDetector
import com.deskvr.core.hand.WebPoseTracker
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.screens.ScreenEntity
import com.deskvr.ui.glass.GlassPanel as Panel
import com.deskvr.ui.glass.PanelSlider

/** Something a hand ray can point at. */
sealed class Target {
    data class MenuButton(val index: Int) : Target()
    data class PanelButtonT(val panel: Panel, val id: String) : Target()
    data class PanelSliderT(val panel: Panel, val slider: PanelSlider) : Target()
    data class KeyT(val key: com.deskvr.core.input.Key) : Target()
    data class ScreenPart(val entity: ScreenEntity, val part: com.deskvr.screens.ChromeHit) : Target()
    /** Background of a panel: absorbs the ray but does nothing. */
    data class PanelBackground(val panel: Panel) : Target()
}

data class Hit(val target: Target, val t: Float, val point: Vec3)

/** What a pinching hand is currently doing. */
sealed class Grab {
    data class Content(val entity: ScreenEntity, var u: Float, var v: Float) : Grab()
    data class Move(val entity: ScreenEntity, val startPose: ScreenPose, val startDir: Vec3, val startHandDist: Float) : Grab()
    data class Resize(val entity: ScreenEntity, val startSize: ScreenSize) : Grab()
    data class Scale(val entity: ScreenEntity, val startSize: ScreenSize, val startHandsDist: Float, val leader: Boolean) : Grab()
    data class Slider(val panel: Panel, val slider: PanelSlider) : Grab()
    object Press : Grab()
}

/** Per-hand tracking + interaction state, owned by the GL thread. */
class HandRuntime(val hand: Hand, cfg: GestureConfig) {
    val pinch = PinchDetector(cfg)
    val web = WebPoseTracker(cfg)
    val palmHold = HoldTimer(cfg.recenterHoldMs)

    var present = false
    var lastSeenMs = 0L
    var landmarks: HandLandmarks? = null
    var pinchRatio = 1f

    private var prevWorld: Array<Vec3>? = null
    private var curWorld: Array<Vec3>? = null
    private var prevArriveMs = 0L
    private var curArriveMs = 0L
    /** Interpolated world landmarks for the current render frame. */
    var world: Array<Vec3>? = null
        private set

    var isWebPose = false
    var palmProgress = 0f

    var ray: Ray? = null
    var hit: Hit? = null
    var grab: Grab? = null

    // Ray stabilisation around pinch transitions.
    private val dirHistory = ArrayDeque<Pair<Long, Vec3>>()
    private var frozenDir: Vec3? = null
    private var freezeUntilMs = 0L

    fun configure(cfg: GestureConfig) {
        pinch.config = cfg; web.config = cfg; palmHold.holdMs = cfg.recenterHoldMs
    }

    fun pushWorld(points: Array<Vec3>, nowMs: Long) {
        prevWorld = curWorld ?: points
        curWorld = points
        prevArriveMs = if (curArriveMs == 0L) nowMs - 33 else curArriveMs
        curArriveMs = nowMs
    }

    /** Interpolates between the last two hand results (one result interval of delay, smooth at 120 Hz). */
    fun interpolate(nowMs: Long) {
        val a = prevWorld; val b = curWorld
        if (a == null || b == null || !present) { world = null; return }
        val span = (curArriveMs - prevArriveMs).coerceIn(10L, 200L)
        val t = ((nowMs - curArriveMs).toFloat() / span).coerceIn(0f, 1f)
        world = Array(LM.COUNT) { a[it].lerp(b[it], t) }
    }

    fun clearTracking() {
        prevWorld = null; curWorld = null; world = null; landmarks = null; ray = null; hit = null
        curArriveMs = 0L
    }

    fun palmCenter(): Vec3? = world?.let { w ->
        (w[LM.WRIST] + w[LM.INDEX_MCP] + w[LM.MIDDLE_MCP] + w[LM.RING_MCP] + w[LM.PINKY_MCP]) / 5f
    }

    /** Builds the pointer ray from [shoulder] through the index fingertip, stabilised around pinches. */
    fun updateRay(shoulder: Vec3, nowMs: Long) {
        val w = world ?: run { ray = null; return }
        val tip = w[LM.INDEX_TIP]
        val d = tip - shoulder
        if (d.length() < 0.05f) { ray = null; return }
        val dir = d.normalized()
        dirHistory.addLast(nowMs to dir)
        while (dirHistory.size > 24 || (dirHistory.isNotEmpty() && nowMs - dirHistory.first().first > 300)) dirHistory.removeFirst()
        val useDir = if (nowMs < freezeUntilMs) frozenDir ?: dir else dir
        ray = Ray(tip, useDir)
    }

    /** Pinch closing pulls the fingertip; use the direction from ~[lookbackMs] earlier for a moment. */
    fun freezeRay(nowMs: Long, lookbackMs: Long = 100, holdMs: Long = 150) {
        frozenDir = dirHistory.lastOrNull { nowMs - it.first >= lookbackMs }?.second ?: dirHistory.firstOrNull()?.second
        freezeUntilMs = nowMs + holdMs
    }

    /** Distance of the palm from the head (for push/pull). */
    fun handDistance(): Float = palmCenter()?.length() ?: 0.4f

    fun pointerActionFor(pressed: Boolean) = if (pressed) PointerAction.DOWN else PointerAction.UP
}
