package com.deskvr.screens

import com.deskvr.content.ScreenContent
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.RectHit
import com.deskvr.core.screens.ScreenState
import com.deskvr.core.screens.WorldRect
import com.deskvr.core.ui.AnimValue
import com.deskvr.core.ui.ChromeGeometry
import com.deskvr.core.ui.GlassTokens
import com.deskvr.core.ui.Rect2
import com.deskvr.core.ui.WindowChromeLayout

/** Which part of a screen's chrome a ray hits. */
sealed class ChromeHit {
    data class Content(val hit: RectHit) : ChromeHit()
    data class Handle(val hit: RectHit) : ChromeHit()
    data class Corner(val index: Int, val hit: RectHit) : ChromeHit()
    data class TopButton(val id: String, val hit: RectHit) : ChromeHit()
}

/**
 * A live screen: pure state + content + window-chrome state (DeskVR Glass).
 * Chrome: a slim grab-bar pill under the centre with a round close button beside it, corner handles
 * and a top pill (back/reload/address or title, size, curve, pin to the room) that appear on hover.
 */
class ScreenEntity(var state: ScreenState, val content: ScreenContent, val createdMs: Long) {
    var lastHoverMs = 0L
    var addressEditing = false
    var addressBuffer = ""
    var hoveredButton: String? = null
    /** Inside the field of view this frame (drives the stream performance manager). */
    var inView = true
    var uiScale = 1f
    /** 0..1 focus emphasis (animated by the scene). */
    val focusAnim = AnimValue(1f, GlassTokens.Motion.baseMs)
    /** 0..1 chrome visibility (animated). */
    val chromeAnim = AnimValue(0f, GlassTokens.Motion.baseMs)
    /** 0..1 hand-hover glow: ~0.6 while an open hand hovers, 1 while held (animated by the scene). */
    val glowAnim = AnimValue(0f, GlassTokens.Motion.fastMs)
    private var lastStatus: String? = null

    val id get() = state.id
    /** Metres the screen is lifted toward the viewer while hovered/held (visual only). */
    val liftM: Float get() = LIFT_M * glowAnim.value
    /** Cinema mode: where this screen is drawn instead of its own place (sweeping, or the big screen). */
    var cinemaRect: WorldRect? = null
    /** Cinema mode: distance used to size this screen's buttons, so they look the same size on the big screen. */
    var cinemaChromeDistance: Float? = null
    /** Cinema mode: 0..1, how visible this screen is (the others fade out). */
    var alpha = 1f
    /** This screen is the big cinema screen. */
    var inCinema = false
    /** Step-through: where this screen is drawn while it grows into (or shrinks back from) a doorway. */
    var stepRect: WorldRect? = null
    /** Giant mode: the whole layout drawn bigger or smaller (a view, the saved state never changes). */
    var giant: com.deskvr.core.screens.GiantMode? = null
    /** Where the screen is drawn, before any doorway: cinema, else its own place (grown or shrunk by giant mode). */
    val baseRect: WorldRect get() = cinemaRect ?: (giant?.scaled(state.rect) ?: state.rect).let { r -> if (liftM <= 0f) r else r.copy(center = r.center + r.normal * liftM) }
    val rect: WorldRect get() = stepRect ?: baseRect
    /** Distance the chrome is sized for (giant mode: as far as the screen is drawn, so buttons keep their look). */
    val chromeDistance: Float get() = cinemaChromeDistance
        ?: giant?.takeIf { it.scale != 1f }?.scaled(state.rect)?.center?.length()?.coerceAtLeast(0.2f)
        ?: state.pose.distance

    /** Spawn animation 0..1 (eased by the renderer). */
    fun spawnProgress(nowMs: Long) = if (createdMs == 0L) 1f else ((nowMs - createdMs) / GlassTokens.Motion.slowMs).coerceIn(0f, 1f)

    fun topIds(): List<String> = if (inCinema) {
        // On the big cinema screen only what makes sense there: the title (pinch it to leave) and Leave.
        if (state.isWeb) listOf("back", "reload", "address", "cinema")
        else if (state.kind == com.deskvr.core.screens.ScreenKind.PHONE) listOf("back", "home", "title", "cinema")
        else if (state.isDex) listOf("back", "title", "cinema") else listOf("title", "cinema")
    } else if (state.isWeb) listOf("back", "reload", "address", "cinema", "size", "lock", "pin", "min", "max")
    else if (state.kind == com.deskvr.core.screens.ScreenKind.PC_MONITOR && state.source.removePrefix("monitor:").all { it.isDigit() })
        listOf("title", "cinema", "size", "lock", "res", "pin", "min", "max")
    // The phone screen: the three buttons a phone has (Back, Home, apps), then the usual window controls.
    else if (state.kind == com.deskvr.core.screens.ScreenKind.PHONE) listOf("back", "home", "apps", "title", "size", "pin", "min", "max")
    // A photo or video: its name, and nothing it can't do.
    else if (state.kind == com.deskvr.core.screens.ScreenKind.MEDIA) listOf("title", "cinema", "size", "pin", "min", "max")
    // Phone app screens: Android's Back first, like a phone's back button. The picture has a fixed shape.
    else if (state.isDex) listOf("back", "title", "cinema", "size", "lock", "pin", "min", "max")
    else listOf("title", "cinema", "size", "lock", "pin", "min", "max")

    fun chrome(): ChromeGeometry {
        val r = rect
        return WindowChromeLayout.layout(r.halfWidth, r.halfHeight, chromeDistance, uiScale, topIds())
    }

    /** World rect for a chrome [Rect2] (metres, y-up, y = bottom edge) on the screen's tangent plane. */
    fun worldRectOf(r2: Rect2): WorldRect {
        val r = rect
        val c = r.pointAt(r2.x + r2.w / 2f, r2.y + r2.h / 2f) + r.normal * 0.002f
        return WorldRect(c, r.right, r.up, r2.w / 2f, r2.h / 2f)
    }

    fun chromeVisible(nowMs: Long, focused: Boolean) = focused || nowMs - lastHoverMs < 2500
    /** Hover-only extras (corner handles, top pill) need a recent hover, not just focus. */
    fun hoverChrome(nowMs: Long) = nowMs - lastHoverMs < 2500

    fun hitTest(ray: Ray, nowMs: Long, focused: Boolean): Pair<ChromeHit, Float>? {
        var best: Pair<ChromeHit, Float>? = null
        fun consider(h: ChromeHit, t: Float) { if (best == null || t < best!!.second) best = h to t }
        rect.intersect(ray)?.let { consider(ChromeHit.Content(it), it.t) }
        if (chromeVisible(nowMs, focused)) {
            val g = chrome()
            worldRectOf(g.grabHit).intersect(ray, margin = 0.004f)?.let { consider(ChromeHit.Handle(it), it.t - 0.001f) }
            worldRectOf(g.close).intersect(ray, margin = 0.002f)?.let { consider(ChromeHit.TopButton("close", it), it.t - 0.001f) }
            if (hoverChrome(nowMs)) {
                // The title is the screen's title bar: pinching it starts (or leaves) cinema mode.
                for ((id, r2) in g.topButtons) {
                    worldRectOf(r2).intersect(ray, margin = 0.002f)?.let { consider(ChromeHit.TopButton(id, it), it.t - 0.0015f) }
                }
                for ((i, c) in g.corners.withIndex()) worldRectOf(c).intersect(ray, margin = 0.004f)?.let { consider(ChromeHit.Corner(i, it), it.t - 0.002f) }
            }
        }
        return best
    }

    /** Text from the content (status line); cheap, called each frame. */
    fun refreshChrome() { lastStatus = content.status() }

    val status: String? get() = lastStatus

    /** What the address/title field shows. */
    fun addressText(): String = when {
        addressEditing -> addressBuffer + "▏"
        state.isWeb -> content.currentUrl
        else -> content.title
    }

    fun releaseChrome() = Unit

    /** Direction from head to the screen centre. */
    val direction: Vec3 get() = state.pose.direction

    companion object {
        /** Lift at full glow: a small, felt "pick up". */
        const val LIFT_M = 0.02f
    }
}
