package com.deskvr.ui.glass

import com.deskvr.core.hand.LM
import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import com.deskvr.core.menu.Glyph
import com.deskvr.core.menu.WebMenuController
import com.deskvr.core.ui.GlassTokens
import com.deskvr.core.ui.Rect2
import com.deskvr.core.ui.UiMetrics
import com.deskvr.screens.ScreenEntity

private val TC = GlassTokens.Color

/** Window chrome of a virtual screen in the DeskVR Glass style. */
object WindowChrome {
    private fun b0(ctx: UiCtx) = ctx.batch

    /** A frame for one chrome element so it sits on the (possibly curved) screen surface. */
    private fun frameFor(e: ScreenEntity, r2: Rect2, m: Float, alpha: Float): Frame {
        val wr = e.worldRectOf(r2)
        return Frame(wr.center, wr.right, wr.up, r2.w / m, r2.h / m, m, 1f, alpha)
    }

    fun compose(ctx: UiCtx, e: ScreenEntity, nowMs: Long, focused: Boolean, moving: Boolean, resizing: Boolean, glow: Boolean = true) {
        e.uiScale = ctx.uiScale
        // Hand hover / grab glow: a soft halo around the whole screen.
        val gl = e.glowAnim.value
        if (glow && gl > 0.01f) {
            val r = e.rect
            val mm = UiMetrics.metersPerDp(e.chromeDistance, 1f)
            val w = r.halfWidth * 2f / mm; val h = r.halfHeight * 2f / mm
            val f = Frame(r.center, r.right, r.up, w, h, mm)
            b0(ctx).glow(f, 0f, 0f, w, h, GlassTokens.Radius.panel * 0.6f, 26f, TC.grabGlow, gl, z = -1f)
        }
        e.chromeAnim.set(if (e.chromeVisible(nowMs, focused) || moving || resizing) 1f else 0f)
        e.chromeAnim.step(ctx.dtMs, ctx.reduceMotion)
        // Screens fading out for cinema mode take their buttons with them.
        val a = e.chromeAnim.value * e.spawnProgress(nowMs) * e.alpha
        val g = e.chrome()
        val m = g.metersPerDp
        val b = ctx.batch
        val key = "scr${e.id}."

        // Status pill (loading / errors) in the middle of the screen.
        e.status?.let { st ->
            val w = b.measure(st, TextStyle.LABEL) + 48f
            val wr = e.rect
            val f = Frame(wr.center + wr.normal * 0.004f, wr.right, wr.up, w, 48f, m)
            b.roundRect(f, 0f, 0f, w, 48f, 24f, ctx.panelTint, ctx.panelStroke, 1f, glass = true)
            b.text(f, st, w / 2f, 24f, TextStyle.LABEL, TC.textPrimary, Align.CENTER)
        }
        if (a <= 0.01f) { ctx.anim.hover(key + "grab", false, nowMs); return }

        // Grab bar: slim pill; brighter on hover / while moving.
        val hh = ctx.anim.hover(key + "grab", e.hoveredButton == "#grab" || moving, nowMs)
        val gb = g.grabBar
        val bar = frameFor(e, gb, m, a)
        val bw = gb.w / m; val bh = gb.h / m
        val grow = 1f + 0.1f * hh
        b.roundRect(bar, 0f, 0f, bw, bh, bh / 2f, Controls.lerpColor(0xB3FFFFFFL, 0xFFFFFFFFL, hh), scale = grow)

        // Close: round glass button beside the bar.
        val hc = ctx.anim.hover(key + "close", e.hoveredButton == "close", nowMs)
        val cf = frameFor(e, g.close, m, a)
        val cs = g.close.w / m
        val cv = com.deskvr.core.ui.ControlVisual.of(hc, 0f, ctx.reduceMotion)
        b.circle(cf, cs / 2f, cs / 2f, cs / 2f, Controls.lerpColor(ctx.panelTint, TC.dangerFill, hc), ctx.panelStroke, 1f, glass = hc < 0.5f, z = cv.liftMm)
        b.icon(cf, "close", cs / 2f, cs / 2f, GlassTokens.Size.iconMd, TC.textPrimary, z = cv.liftMm + 0.3f)

        // Hover-only: corner handles and the top pill.
        val hov = if (e.hoverChrome(nowMs) || resizing) a else 0f
        if (hov > 0.01f) {
            for ((i, c) in g.corners.withIndex()) {
                val cf2 = frameFor(e, c, m, hov)
                val s = c.w / m
                val hk = ctx.anim.hover(key + "c$i", e.hoveredButton == "#corner$i" || resizing, nowMs)
                val col = Controls.lerpColor(0xCCFFFFFFL, 0xFFFFFFFFL, hk)
                val arm = GlassTokens.Size.cornerArc * (1f + 0.15f * hk); val th = 5f
                // An "L" of two rounded strokes hugging the corner (outside the content).
                val sx = if (i == 0 || i == 3) 1f else -1f   // arms point inward along x
                val sy = if (i < 2) 1f else -1f              // and along y (dp y-down)
                val cx = s / 2f; val cy = s / 2f
                b.roundRect(cf2, if (sx > 0) cx - th / 2f else cx - arm + th / 2f, cy - th / 2f, arm, th, th / 2f, col, z = 0.5f)
                b.roundRect(cf2, cx - th / 2f, if (sy > 0) cy - th / 2f else cy - arm + th / 2f, th, arm, th / 2f, col, z = 0.5f)
            }
            val tp = g.topPill
            val pf = frameFor(e, tp, m, hov)
            val pw = tp.w / m; val ph = tp.h / m
            b.shadow(pf, 0f, 0f, pw, ph, ph / 2f, 10f, 4f, 0.35f)
            b.roundRect(pf, 0f, 0f, pw, ph, ph / 2f, ctx.panelTint, ctx.panelStroke, ctx.panelStrokeW, glass = true)
            for ((id, r2) in g.topButtons) {
                // Positions relative to the pill frame (dp, y-down).
                val x = (r2.x - tp.x) / m; val y = (tp.y + tp.h - (r2.y + r2.h)) / m
                val rr = Rect2(x, y, r2.w / m, r2.h / m)
                if (id == "address" || id == "title") {
                    val editing = e.addressEditing
                    val hs = ctx.anim.hover(key + id, e.hoveredButton == id, nowMs)
                    val fill = if (editing) TC.selectedFill else Controls.lerpColor(ctx.raised, TC.surfaceHover, hs)
                    b.roundRect(pf, rr.x, rr.y, rr.w, rr.h, rr.h / 2f, fill, z = 0.2f)
                    val fg = if (editing) TC.onSelected else TC.textPrimary
                    var tx = rr.x + 16f
                    if (id == "address") { b.icon(pf, if (editing) "search" else "link", tx + 9f, rr.cy, 18f, if (editing) fg else ctx.textSecondary, z = 0.4f); tx += 28f }
                    b.text(pf, e.addressText(), tx, rr.cy, TextStyle.BODY, fg, maxW = rr.right - tx - 12f, z = 0.4f)
                    continue
                }
                val icon = when (id) {
                    "back" -> "back"; "reload" -> "reload"; "rotate" -> "rotate"; "size" -> "size"; "curve" -> "curve"
                    "lock" -> if (e.state.aspectLocked) "lock" else "unlock"
                    "orient" -> "orient"; "min" -> "minimize"; "max" -> "maximize"; "res" -> "pc"; "pin" -> "pin"; "cinema" -> "film"
                    "home" -> "home"; "apps" -> "grid2x2"
                    else -> "more"
                }
                val st = Controls.State(ctx.anim.hover(key + id, e.hoveredButton == id, nowMs), 0f, false, false)
                val selected = (id == "cinema" && e.inCinema) || (id == "curve" && e.state.curved) || (id == "pin" && e.state.pinned) || (id == "orient" && (e.state.tilt != 0f || e.state.turn != 0f))
                val style = if (selected) ControlStyle.SELECTED else ControlStyle.GHOST
                Controls.button(ctx, pf, rr, st, style, icon = icon)
            }
        }
    }
}

/** The web-pose menu as glass discs on an arc, with a springy pop-in. */
object MenuGlass {
    private fun iconFor(g: Glyph) = when (g) { Glyph.GLOBE -> "browser"; Glyph.SPARK -> "assistant"; Glyph.PLAY -> "video"; Glyph.MONITOR -> "pc"; Glyph.RECENTER -> "recenter"; Glyph.APPS -> "grid2x2"; Glyph.TV -> "tv"; Glyph.CAMERA -> "camera"; Glyph.VOICE -> "mic"; Glyph.PHONE -> "phone" }

    /** Ease-out with a little overshoot (a spring feel without per-button state). */
    private fun pop(t: Float, reduce: Boolean): Float {
        if (reduce) return 1f
        val c1 = 1.70158f; val c3 = c1 + 1f; val x = t.coerceIn(0f, 1f) - 1f
        return 1f + c3 * x * x * x + c1 * x * x
    }

    fun compose(ctx: UiCtx, menu: WebMenuController) {
        if (!menu.isOpen) return
        val q = Quat.fromYaw(menu.yaw)
        val right = q.rotate(Vec3.RIGHT)
        val open = menu.openAnim.coerceIn(0f, 1f)
        val b = ctx.batch
        for (i in menu.items.indices.take(com.deskvr.core.menu.MenuConfig.MAX_SLOTS)) {
            val c = menu.buttonCenter(i)
            val dist = c.length().coerceAtLeast(0.2f)
            val m = UiMetrics.metersPerDp(dist, 1f)
            // Staggered pop so the arc unfolds from the centre out.
            val stagger = (open * 1.3f - kotlin.math.abs(i % 5 - 1.5f) * 0.1f).coerceIn(0f, 1f)
            val grow = pop(stagger, ctx.reduceMotion)
            val hovered = i == menu.hovered
            val h = ctx.anim.hover("menu$i", hovered, ctx.nowMs)
            val rDp = WebMenuController.BUTTON_RADIUS * menu.scales[i] / m
            val size = rDp * 2f + 80f
            val f = Frame(c, right, Vec3.UP, size, size, m, if (ctx.reduceMotion) 1f else grow, if (ctx.reduceMotion) open else stagger)
            val cx = size / 2f; val cy = size / 2f
            b.shadow(f, cx - rDp, cy - rDp, 2 * rDp, 2 * rDp, rDp, 14f, 6f, 0.45f)
            if (h > 0.01f) b.circle(f, cx, cy, rDp + 8f, TC.hoverGlow, alpha = h, z = -0.1f)
            b.circle(f, cx, cy, rDp, if (hovered) TC.selectedFill else ctx.panelTint, ctx.panelStroke, ctx.panelStrokeW, glass = !hovered)
            val fg = if (hovered) TC.onSelected else TC.textPrimary
            b.icon(f, iconFor(menu.items[i].glyph), cx, cy, rDp * 0.85f, fg, z = 0.4f)
            val label = menu.items[i].label
            val lw = b.measure(label, TextStyle.LABEL) + 28f
            val ly = cy + rDp + 14f
            b.roundRect(f, cx - lw / 2f, ly, lw, 36f, 18f, TC.toastBackdrop, z = 0.2f)
            b.text(f, label, cx, ly + 18f, TextStyle.LABEL, TC.textPrimary, Align.CENTER, z = 0.4f)
        }
    }
}

/** One hand as the virtual-hands layer sees it. */
class HandVisual(
    val world: Array<Vec3>?,
    /** 0 open .. 1 pinched (fingertips brighten as they close). */
    val pinchCloseness: Float,
    val pinched: Boolean,
    val fist: Boolean,
)

/** A pinch landed here: an expanding ring that fades (touch feedback, not a pointer). */
class Ripple(val point: Vec3, val normal: Vec3, val startMs: Long, val strong: Boolean)

/**
 * Hands and touch feedback. There is no ray and no cursor: you touch things where your hand
 * appears. The optional debug aim dot only exists when "Advanced: show pointer" is turned on.
 */
object HandsGlass {
    const val RIPPLE_MS = 420f

    /** Soft glow hands (the "Virtual hands" look, or the fallback when the camera image is off). World layer. */
    fun composeVirtualHands(ctx: UiCtx, hands: List<HandVisual>) {
        val b = ctx.batch
        for (h in hands) {
            val w = h.world ?: continue
            val boneCol = if (h.fist) TC.grabGlow else TC.handBone
            var i = 0
            while (i + 1 < LM.BONES.size) {
                val a = w[LM.BONES[i]]; val c = w[LM.BONES[i + 1]]
                b.beam(a, c, GlassTokens.Size.bone / 1000f * 2.2f, boneCol, boneCol, (-a).normalized())
                i += 2
            }
            val tipColor = if (h.pinched) TC.handPinch else TC.handTip
            for (t in intArrayOf(LM.THUMB_TIP, LM.INDEX_TIP, LM.MIDDLE_TIP, LM.RING_TIP, LM.PINKY_TIP)) {
                val p = w[t]
                val big = t == LM.THUMB_TIP || t == LM.INDEX_TIP
                val rM = GlassTokens.Size.fingertip / 2000f * (if (big) 1f + 0.4f * h.pinchCloseness else 0.8f)
                val f = billboard(p, 40f, 40f, rM / 20f)
                b.circle(f, 20f, 20f, 20f, tipColor, alpha = if (big) 0.6f + 0.4f * h.pinchCloseness else 0.6f)
            }
        }
    }

    /** Touch ripples, drawn just in front of the touched surface. World layer. */
    fun composeRipples(ctx: UiCtx, ripples: List<Ripple>) {
        val b = ctx.batch
        for (r in ripples) {
            val t = ((ctx.nowMs - r.startMs) / RIPPLE_MS).coerceIn(0f, 1f)
            if (t >= 1f) continue
            val ease = 1f - (1f - t) * (1f - t)
            val dist = r.point.length().coerceAtLeast(0.2f)
            val m = UiMetrics.metersPerDp(dist, 1f)
            val right = Vec3.UP.cross(r.normal).let { if (it.length() < 1e-4f) Vec3.RIGHT else it.normalized() }
            val up = r.normal.cross(right)
            val size = 120f
            val f = Frame(r.point + r.normal * 0.003f, right, up, size, size, m)
            val rad = 10f + 40f * ease
            val a = (1f - t) * (if (r.strong) 1f else 0.7f)
            b.circle(f, size / 2f, size / 2f, rad, 0x00FFFFFFL, TC.touchRipple, 3f, alpha = a, z = 0.2f)
            if (t < 0.35f) b.circle(f, size / 2f, size / 2f, 8f, TC.touchRipple, alpha = (1f - t / 0.35f) * 0.8f, z = 0.3f)
        }
    }

    /** Advanced debug only: a small dot where the touch ray lands. Overlay layer. */
    /**
     * Where each hand will click, like a headset's hand cursor: a ring on the surface under the pinch point
     * that shrinks into a solid dot as the thumb and finger close ([closeness] 0 open .. 1 pinched).
     */
    fun composeCursors(ctx: UiCtx, cursors: List<Pair<Vec3, Float>>) {
        val b = ctx.batch
        for ((p, closeness) in cursors) {
            val m = UiMetrics.metersPerDp(p.length().coerceAtLeast(0.2f), 1f)
            val c = closeness.coerceIn(0f, 1f)
            // Big and high-contrast enough to find at a glance on any picture: a white ring with a dark edge
            // that closes into a solid dot as you pinch.
            val r = 16f - 7f * c
            val f = billboard(p, 44f, 44f, m)
            val fill = if (c > 0.95f) 0xFFFFFFFFL else 0x8CFFFFFFL
            b.circle(f, 22f, 22f, r + 2f, 0x00000000L, 0xCC000000L, 2f)
            b.circle(f, 22f, 22f, r, fill, 0xFFFFFFFFL, 2.5f)
        }
    }

    fun composeDebugAim(ctx: UiCtx, points: List<Vec3>) {
        val b = ctx.batch
        for (p in points) {
            val m = UiMetrics.metersPerDp(p.length().coerceAtLeast(0.2f), 1f)
            val f = billboard(p, 24f, 24f, m)
            b.circle(f, 12f, 12f, 5f, 0xFFFF5CA8L, 0xFF000000L, 1.5f)
        }
    }
}

/** The reach-calibration overlay: one glass dot to pinch, and a short instruction card. */
object CalibrationGlass {
    fun compose(ctx: UiCtx, dot: Vec3?, text: String, progress: Float, head: Quat) {
        val b = ctx.batch
        if (dot != null) {
            val m = UiMetrics.metersPerDp(dot.length().coerceAtLeast(0.2f), 1f)
            val pulse = 1f + 0.08f * kotlin.math.sin(ctx.nowMs / 180f)
            val f = billboard(dot, 80f, 80f, m, pulse)
            b.circle(f, 40f, 40f, 26f, TC.hoverGlow, z = -0.1f)
            b.circle(f, 40f, 40f, 14f, TC.selectedFill, 0xFFFFFFFFL, 2f, z = 0.2f)
        }
        val center = head.rotate(Vec3(0f, 0.16f, -0.9f))
        val m = UiMetrics.metersPerDp(0.9f, ctx.uiScale)
        val w = b.measure(text, TextStyle.LABEL) + 64f
        val f = billboard(center, w, 72f, m)
        b.roundRect(f, 0f, 0f, w, 72f, 24f, ctx.panelTint, ctx.panelStroke, 1f, glass = true)
        b.text(f, text, w / 2f, 30f, TextStyle.LABEL, TC.textPrimary, Align.CENTER, z = 0.3f)
        b.roundRect(f, 24f, 54f, (w - 48f), 6f, 3f, 0x33FFFFFFL, z = 0.2f)
        b.roundRect(f, 24f, 54f, (w - 48f) * progress.coerceIn(0f, 1f), 6f, 3f, TC.selectedFill, z = 0.3f)
    }
}
