package com.deskvr.ui.glass

import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.RectHit
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.WorldRect
import com.deskvr.core.ui.AnimValue
import com.deskvr.core.ui.ControlVisual
import com.deskvr.core.ui.GlassTokens
import com.deskvr.core.ui.Rect2
import com.deskvr.core.ui.UiMetrics
import kotlin.math.cos
import kotlin.math.sin

/** Per-frame UI inputs shared by all components. */
class UiCtx(val batch: GlassBatch) {
    var nowMs = 0L
    var dtMs = 16f
    var uiScale = 1f
    var reduceMotion = false
    var highContrast = false
    var blur = true
    val anim = AnimRegistry()

    private val C = GlassTokens.Color
    /** Glass tint for panels: high-contrast is nearly opaque; without blur it's a flat translucent fill. */
    val panelTint: Long get() = when { highContrast -> C.glassTintHighContrast; !blur -> C.glassFlat; else -> C.glassTint }
    val panelStroke: Long get() = if (highContrast) 0x99FFFFFFL else C.glassStroke
    val panelStrokeW: Float get() = if (highContrast) 2f else 1f
    val textSecondary: Long get() = if (highContrast) C.textPrimary else C.textSecondary
    val raised: Long get() = if (highContrast) 0x33FFFFFFL else C.surfaceRaised
}

/** Hover/press animation per element id, stepped once per frame. */
class AnimRegistry {
    private class El { val hover = AnimValue(0f, GlassTokens.Motion.baseMs); val press = AnimValue(0f, GlassTokens.Motion.fastMs); var hoverSinceMs = 0L; var seenMs = 0L }
    private val els = HashMap<String, El>()

    fun hover(id: String, hovered: Boolean, nowMs: Long): Float {
        val e = els.getOrPut(id) { El() }
        e.seenMs = nowMs
        if (hovered && e.hover.target == 0f) e.hoverSinceMs = nowMs
        e.hover.set(if (hovered) 1f else 0f)
        return e.hover.value
    }

    fun press(id: String, pressed: Boolean): Float {
        val e = els.getOrPut(id) { El() }
        e.press.set(if (pressed) 1f else 0f)
        return e.press.value
    }

    /** How long [id] has been hovered (for tooltips), or 0. */
    fun hoveredFor(id: String, nowMs: Long): Long = els[id]?.let { if (it.hover.target > 0f) nowMs - it.hoverSinceMs else 0L } ?: 0L

    fun step(dtMs: Float, reduceMotion: Boolean, nowMs: Long) {
        val it = els.entries.iterator()
        while (it.hasNext()) {
            val (_, e) = it.next()
            e.hover.step(dtMs, reduceMotion); e.press.step(dtMs, reduceMotion)
            if (nowMs - e.seenMs > 5000) it.remove()
        }
    }
}

/** Clickable region (normalised panel uv, v down). */
data class PanelButton(val id: String, val label: String, val u0: Float, val v0: Float, val u1: Float, val v1: Float) {
    fun contains(u: Float, v: Float) = u in u0..u1 && v in v0..v1
}

/** Horizontal slider region with a value range. */
data class PanelSlider(
    val id: String, val label: String, val u0: Float, val v0: Float, val u1: Float, val v1: Float,
    val min: Float, val max: Float, val format: String,
) {
    fun contains(u: Float, v: Float) = u in (u0 - 0.02f)..(u1 + 0.02f) && v in v0..v1
    fun valueAt(u: Float) = min + ((u - u0) / (u1 - u0)).coerceIn(0f, 1f) * (max - min)
    fun fraction(value: Float) = ((value - min) / (max - min)).coerceIn(0f, 1f)
}

/** Placement of a panel: yaw/pitch/distance from [origin] (where the head was, or the world's start), tilted [tiltRad] toward the viewer. */
data class PanelPlacement(val yaw: Float, val pitch: Float, val distance: Float, val tiltRad: Float = 0f, val origin: Vec3 = Vec3.ZERO) {
    val pose get() = ScreenPose(yaw, pitch, distance)
    val center: Vec3 get() = origin + pose.center
    val right: Vec3 get() = pose.right
    val normal: Vec3 get() { val n0 = pose.normal; return n0 * cos(tiltRad) + Vec3.UP * sin(tiltRad) }
    val up: Vec3 get() = normal.cross(right)
}

/**
 * Base for every DeskVR Glass panel. Content is laid out in dp each frame (immediate mode): the same
 * pass registers hit regions and emits geometry. Panels open with a short scale-from-0.92 + fade.
 */
abstract class GlassPanel(var widthDp: Float, var heightDp: Float) {
    var placement = PanelPlacement(0f, -0.5f, 0.95f)
    var visible = false
        set(v) { field = v; open.set(if (v) 1f else 0f) }
    var hovered: String? = null
        private set
    /** Element currently held down by a pinch. */
    var pressed: String? = null
    var buttons: List<PanelButton> = emptyList(); protected set
    var sliders: List<PanelSlider> = emptyList(); protected set
    var uiScale = 1f
    /** Panels as wide as the view stop growing here, or their ends would leave it. */
    protected open val maxUiScale = 10f
    val open = AnimValue(0f, GlassTokens.Motion.slowMs)

    private val pendingButtons = ArrayList<PanelButton>()
    private val pendingSliders = ArrayList<PanelSlider>()

    val m: Float get() = UiMetrics.metersPerDp(placement.distance, uiScale)
    val widthM get() = widthDp * m
    val heightM get() = heightDp * m
    val rect: WorldRect get() = WorldRect(placement.center, placement.right, placement.up, widthM / 2f, heightM / 2f)

    /** Kept for the old API: [pose] places the panel facing the head without tilt. */
    var pose: ScreenPose
        get() = placement.pose
        set(p) { placement = PanelPlacement(p.yaw, p.pitch, p.distance, placement.tiltRad) }

    fun placeAt(yaw: Float, pitch: Float, distance: Float, tiltRad: Float = 0f) { placement = PanelPlacement(yaw, pitch, UiMetrics.clampDistance(distance), tiltRad) }

    fun setHovered(id: String?) { hovered = id }

    fun hit(ray: Ray): RectHit? = if (!visible) null else rect.intersect(ray)
    fun buttonAt(u: Float, v: Float): PanelButton? = buttons.firstOrNull { it.contains(u, v) }
    fun sliderAt(u: Float, v: Float): PanelSlider? = sliders.firstOrNull { it.contains(u, v) }

    /** dp point for a hit's uv. */
    fun dpAt(u: Float, v: Float) = u * widthDp to v * heightDp

    // --- registration helpers used by subclasses while composing ---
    protected fun button(id: String, r: Rect2, label: String = id) {
        pendingButtons += PanelButton(id, label, r.x / widthDp, r.y / heightDp, r.right / widthDp, r.bottom / heightDp)
    }
    protected fun sliderRegion(id: String, label: String, track: Rect2, hitH: Float, min: Float, max: Float, fmt: String) {
        pendingSliders += PanelSlider(id, label, track.x / widthDp, (track.cy - hitH / 2f) / heightDp, track.right / widthDp,
            (track.cy + hitH / 2f) / heightDp, min, max, fmt)
    }

    /** Builds this panel's geometry into the batch. */
    fun compose(ctx: UiCtx) {
        uiScale = minOf(ctx.uiScale, maxUiScale)
        open.step(ctx.dtMs, ctx.reduceMotion)
        val o = open.value
        if (o <= 0.01f) { if (!visible) { buttons = emptyList(); sliders = emptyList() }; return }
        pendingButtons.clear(); pendingSliders.clear()
        val scale = if (ctx.reduceMotion) 1f else GlassTokens.Motion.panelOpenFromScale + (1f - GlassTokens.Motion.panelOpenFromScale) * o
        val f = Frame(placement.center, placement.right, placement.up, widthDp, heightDp, m, scale, o)
        content(ctx, f)
        buttons = ArrayList(pendingButtons); sliders = ArrayList(pendingSliders)
    }

    protected abstract fun content(ctx: UiCtx, f: Frame)

    /** Glass card with soft shadow filling the panel (or [r]). */
    protected fun glassBackground(ctx: UiCtx, f: Frame, r: Rect2 = Rect2(0f, 0f, widthDp, heightDp), radius: Float = GlassTokens.Radius.panel) {
        val e = GlassTokens.Elevation.Panel
        ctx.batch.shadow(f, r.x, r.y, r.w, r.h, radius, e.blur / 2f, e.offsetY, e.alpha)
        ctx.batch.roundRect(f, r.x, r.y, r.w, r.h, radius, ctx.panelTint, ctx.panelStroke, ctx.panelStrokeW, glass = true)
    }
}

/** Visual styles for controls. */
enum class ControlStyle { DEFAULT, SELECTED, PRIMARY, DANGER, DANGER_TEXT, GHOST }

/** Shared drawing for buttons, tiles, sliders and segmented controls with all interaction states. */
object Controls {
    private val C = GlassTokens.Color

    data class State(val hover: Float, val press: Float, val disabled: Boolean, val focused: Boolean)

    fun state(ctx: UiCtx, panel: GlassPanel?, id: String, hovered: Boolean = panel?.hovered == id, pressed: Boolean = panel?.pressed == id,
              disabled: Boolean = false, focused: Boolean = false): State {
        val h = ctx.anim.hover(id, hovered && !disabled, ctx.nowMs)
        val p = ctx.anim.press(id, pressed && !disabled)
        return State(h, p, disabled, focused)
    }

    private fun fillFor(ctx: UiCtx, style: ControlStyle, s: State): Pair<Long, Long> {
        if (s.disabled) return C.surfaceDisabled to C.textDisabled
        return when (style) {
            ControlStyle.SELECTED -> C.selectedFill to C.onSelected
            ControlStyle.PRIMARY -> (if (s.press > 0.5f) C.accentStrongPressed else if (s.hover > 0.5f) C.accentStrongHover else C.accentStrong) to C.onAccent
            ControlStyle.DANGER -> C.dangerFill to 0xFFFFFFFFL
            ControlStyle.DANGER_TEXT -> lerpColor(ctx.raised, C.surfaceHover, s.hover) to C.danger
            ControlStyle.GHOST -> lerpColor(0x00FFFFFFL, C.surfaceHover, s.hover) to C.textPrimary
            ControlStyle.DEFAULT -> lerpColor(lerpColor(ctx.raised, C.surfaceHover, s.hover), C.surfacePressed, s.press) to C.textPrimary
        }
    }

    /**
     * Pill or round button with optional icon and label. Hover lifts, grows and brightens; press
     * pushes in and dims; focus draws an accent ring; selected is a white pill with dark content.
     */
    fun button(
        ctx: UiCtx, f: Frame, r: Rect2, s: State, style: ControlStyle = ControlStyle.DEFAULT,
        icon: String? = null, label: String? = null, textStyle: TextStyle = TextStyle.LABEL, radius: Float = GlassTokens.Radius.pill,
        iconSize: Float = GlassTokens.Size.iconMd,
    ) {
        val v = ControlVisual.of(s.hover, s.press, ctx.reduceMotion)
        val (fill, fg0) = fillFor(ctx, style, s)
        val fg = if (v.brightness < 1f) dim(fg0, v.brightness) else fg0
        val z = v.liftMm / 1f // 1 mm ≈ 1 dp at 1 m; good enough for a lift cue
        if (s.hover > 0.01f && !s.disabled) ctx.batch.roundRect(f, r.x - 6f, r.y - 6f, r.w + 12f, r.h + 12f, minOf(radius, r.h / 2f + 6f), C.hoverGlow, z = z - 0.2f, scale = v.scale, alpha = s.hover)
        ctx.batch.roundRect(f, r.x, r.y, r.w, r.h, minOf(radius, r.h / 2f, r.w / 2f), fill,
            stroke = if (s.focused) C.focusRing else 0L, strokeW = if (s.focused) 3f else 0f, z = z, scale = v.scale)
        val contentW = (icon?.let { iconSize } ?: 0f) + (label?.let { ctx.batch.measure(it, textStyle) } ?: 0f) + if (icon != null && label != null) 8f else 0f
        var x = r.cx - contentW / 2f * v.scale
        if (icon != null) {
            ctx.batch.icon(f, icon, x + iconSize / 2f * v.scale, r.cy, iconSize * v.scale, fg, z = z + 0.3f)
            x += (iconSize + 8f) * v.scale
        }
        if (label != null) ctx.batch.text(f, label, x, r.cy, textStyle, fg, Align.LEFT, z = z + 0.3f, sizeMul = v.scale, maxW = r.w - 16f)
    }

    /** Quick-settings tile: icon, title and status; selected = white. */
    fun tile(ctx: UiCtx, f: Frame, r: Rect2, s: State, on: Boolean, icon: String, title: String, status: String, statusColor: Long? = null) {
        val v = ControlVisual.of(s.hover, s.press, ctx.reduceMotion)
        val fill = when { s.disabled -> C.surfaceDisabled; on -> C.selectedFill; else -> lerpColor(ctx.raised, C.surfaceHover, s.hover) }
        val fg = when { s.disabled -> C.textDisabled; on -> C.onSelected; else -> C.textPrimary }
        val sub = when { on -> 0xB3111317L; statusColor != null -> statusColor; else -> ctx.textSecondary }
        if (s.hover > 0.01f) ctx.batch.roundRect(f, r.x - 5f, r.y - 5f, r.w + 10f, r.h + 10f, GlassTokens.Radius.card + 5f, C.hoverGlow, z = v.liftMm - 0.2f, scale = v.scale, alpha = s.hover)
        ctx.batch.roundRect(f, r.x, r.y, r.w, r.h, GlassTokens.Radius.card, fill, z = v.liftMm, scale = v.scale,
            stroke = if (s.focused) C.focusRing else 0L, strokeW = if (s.focused) 3f else 0f)
        ctx.batch.icon(f, icon, r.x + 16f + 12f, r.cy, GlassTokens.Size.iconMd, fg, z = v.liftMm + 0.3f)
        ctx.batch.text(f, title, r.x + 52f, r.cy - 10f, TextStyle.LABEL, fg, maxW = r.w - 60f, z = v.liftMm + 0.3f)
        ctx.batch.text(f, status, r.x + 52f, r.cy + 13f, TextStyle.CAPTION, sub, maxW = r.w - 60f, z = v.liftMm + 0.3f)
    }

    /** Slider row: label left, track, value right. Returns the track rect for hit registration. */
    fun slider(ctx: UiCtx, f: Frame, r: Rect2, s: State, label: String, valueText: String, fraction: Float, labelW: Float = 150f, valueW: Float = 84f): Rect2 {
        val b = ctx.batch
        b.text(f, label, r.x, r.cy, TextStyle.BODY, C.textPrimary, maxW = labelW - 8f)
        b.text(f, valueText, r.right, r.cy, TextStyle.LABEL, C.textPrimary, Align.RIGHT)
        val track = Rect2(r.x + labelW, r.cy - GlassTokens.Size.sliderTrack / 2f, r.w - labelW - valueW, GlassTokens.Size.sliderTrack)
        b.roundRect(f, track.x, track.y, track.w, track.h, 99f, 0x29FFFFFFL)
        val fx = track.x + track.w * fraction.coerceIn(0f, 1f)
        b.roundRect(f, track.x, track.y, fx - track.x, track.h, 99f, if (s.disabled) C.textDisabled else C.textPrimary)
        val v = ControlVisual.of(s.hover, s.press, ctx.reduceMotion)
        val knob = GlassTokens.Size.sliderKnob / 2f * (1f + 0.15f * s.hover - 0.1f * s.press)
        if (s.hover > 0.01f) b.circle(f, fx, track.cy, knob + 8f, C.hoverGlow, alpha = s.hover, z = v.liftMm)
        b.shadow(f, fx - knob, track.cy - knob, 2 * knob, 2 * knob, knob, 6f, 2f, 0.35f, z = v.liftMm)
        b.circle(f, fx, track.cy, knob, 0xFFFFFFFFL, z = v.liftMm + 0.1f)
        return track
    }

    /** Segmented control; returns the rect of each option. */
    fun segmented(ctx: UiCtx, f: Frame, r: Rect2, options: List<String>, selected: Int, states: List<State>): List<Rect2> {
        val b = ctx.batch
        b.roundRect(f, r.x, r.y, r.w, r.h, 99f, ctx.raised)
        val w = (r.w - 8f) / options.size
        return options.mapIndexed { i, o ->
            val rr = Rect2(r.x + 4f + i * w, r.y + 4f, w, r.h - 8f)
            val sel = i == selected
            val s = states[i]
            if (sel) b.roundRect(f, rr.x, rr.y, rr.w, rr.h, 99f, C.selectedFill)
            else if (s.hover > 0.01f) b.roundRect(f, rr.x, rr.y, rr.w, rr.h, 99f, C.surfaceHover, alpha = s.hover)
            b.text(f, o, rr.cx, rr.cy, TextStyle.LABEL, if (sel) C.onSelected else C.textPrimary, Align.CENTER)
            rr
        }
    }

    fun lerpColor(a: Long, b: Long, t: Float): Long {
        val k = t.coerceIn(0f, 1f)
        fun c(x: Long, s: Int) = ((x shr s) and 0xFF).toFloat()
        fun mix(s: Int) = (c(a, s) + (c(b, s) - c(a, s)) * k).toLong().coerceIn(0, 255) shl s
        return mix(24) or mix(16) or mix(8) or mix(0)
    }

    fun dim(c: Long, k: Float): Long {
        fun ch(s: Int) = ((((c shr s) and 0xFF) * k).toLong().coerceIn(0, 255)) shl s
        return (c and 0xFF000000L) or ch(16) or ch(8) or ch(0)
    }

    fun withAlpha(c: Long, a: Float): Long = ((((c shr 24) and 0xFF) * a).toLong().coerceIn(0, 255) shl 24) or (c and 0xFFFFFFL)
}
