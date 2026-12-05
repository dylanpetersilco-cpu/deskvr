package com.deskvr.ui.glass

import com.deskvr.core.config.HandStyle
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
    /** A frame for one chrome element so it sits on the (possibly curved) screen surface. */
    private fun frameFor(e: ScreenEntity, r2: Rect2, m: Float, alpha: Float): Frame {
        val wr = e.worldRectOf(r2)
        return Frame(wr.center, wr.right, wr.up, r2.w / m, r2.h / m, m, 1f, alpha)
    }

    fun compose(ctx: UiCtx, e: ScreenEntity, nowMs: Long, focused: Boolean, moving: Boolean, resizing: Boolean) {
        e.uiScale = ctx.uiScale
        e.chromeAnim.set(if (e.chromeVisible(nowMs, focused) || moving || resizing) 1f else 0f)
        e.chromeAnim.step(ctx.dtMs, ctx.reduceMotion)
        val a = e.chromeAnim.value * e.spawnProgress(nowMs)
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
                val icon = when (id) { "back" -> "back"; "reload" -> "reload"; "rotate" -> "rotate"; "size" -> "size"; "curve" -> "curve"; else -> "more" }
                val st = Controls.State(ctx.anim.hover(key + id, e.hoveredButton == id, nowMs), 0f, false, false)
                val style = if (id == "curve" && e.state.curved) ControlStyle.SELECTED else ControlStyle.GHOST
                Controls.button(ctx, pf, rr, st, style, icon = icon)
            }
        }
    }
}

/** The web-pose menu as glass discs on an arc, with a springy pop-in. */
object MenuGlass {
    private fun iconFor(g: Glyph) = when (g) { Glyph.GLOBE -> "browser"; Glyph.SPARK -> "assistant"; Glyph.PLAY -> "video"; Glyph.MONITOR -> "pc" }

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
        for (i in menu.items.indices.take(4)) {
            val c = menu.buttonCenter(i)
            val dist = c.length().coerceAtLeast(0.2f)
            val m = UiMetrics.metersPerDp(dist, 1f)
            // Staggered pop so the arc unfolds from the centre out.
            val stagger = (open * 1.3f - kotlin.math.abs(i - 1.5f) * 0.1f).coerceIn(0f, 1f)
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

/** Pointer (ray + ring cursor) and hand rendering. Cursor keeps a constant angular size. */
object PointerGlass {
    class HandView(
        val world: Array<Vec3>?, val rayOrigin: Vec3?, val rayEnd: Vec3?, val hasHit: Boolean,
        val pinched: Boolean, val pinchRatio: Float, val showRay: Boolean,
    )

    /** Hands go in the world layer (depth-tested). */
    fun composeHands(ctx: UiCtx, hands: List<HandView>, style: HandStyle) {
        if (style == HandStyle.OFF) return
        val b = ctx.batch
        for (h in hands) {
            val w = h.world ?: continue
            val tipColor = if (h.pinched) TC.handPinch else TC.handTip
            if (style == HandStyle.SKELETON) {
                var i = 0
                while (i + 1 < LM.BONES.size) {
                    val a = w[LM.BONES[i]]; val c = w[LM.BONES[i + 1]]
                    b.beam(a, c, GlassTokens.Size.bone / 1000f, TC.handBone, TC.handBone, (-a).normalized())
                    i += 2
                }
            }
            for (t in intArrayOf(LM.THUMB_TIP, LM.INDEX_TIP, LM.MIDDLE_TIP, LM.RING_TIP, LM.PINKY_TIP)) {
                val p = w[t]
                val d = p.length().coerceAtLeast(0.1f)
                val rM = GlassTokens.Size.fingertip / 2000f
                val f = billboard(p, 40f, 40f, rM / 20f)
                b.circle(f, 20f, 20f, 20f, tipColor)
            }
            // Pinch-distance hint: a thin line between thumb and index that brightens as they close.
            val near = (1f - ((h.pinchRatio - 0.15f) / 0.6f).coerceIn(0f, 1f))
            if (near > 0.2f && !h.pinched) {
                val a = w[LM.THUMB_TIP]; val c = w[LM.INDEX_TIP]
                b.beam(a, c, 0.0015f, Controls.withAlpha(TC.handPinch, near), Controls.withAlpha(TC.handPinch, near), (-a).normalized())
            }
        }
    }

    /** Rays and cursors go in the overlay layer (drawn last, always on top). */
    fun composePointers(ctx: UiCtx, hands: List<HandView>) {
        val b = ctx.batch
        for (h in hands) {
            if (!h.showRay) continue
            val o = h.rayOrigin ?: continue
            val e = h.rayEnd ?: continue
            val toViewer = (-(o + e) * 0.5f).normalized()
            val endCol = if (h.hasHit) TC.rayEnd else 0x00FFFFFFL
            b.beam(o, e, GlassTokens.Size.rayWidth / 1000f, TC.rayStart, endCol, toViewer)
            if (!h.hasHit) continue
            val d = e.length().coerceAtLeast(0.1f)
            val m = UiMetrics.metersPerDp(d, ctx.uiScale)
            val ring = GlassTokens.Size.cursorRing
            val f = billboard(e + toViewer * 0.002f, ring * 3f, ring * 3f, m)
            val c = ring * 1.5f
            b.circle(f, c, c, ring * 1.1f, TC.hoverGlow, z = 0f)
            if (h.pinched) {
                b.circle(f, c, c, ring / 2f, TC.cursorPressed, 0x66000000L, 1.5f, z = 0.2f)
            } else {
                b.circle(f, c, c, ring / 2f, 0x00FFFFFFL, TC.cursor, 3f, z = 0.2f)
                b.circle(f, c, c, GlassTokens.Size.cursorDot / 2f, TC.cursor, z = 0.3f)
            }
        }
    }
}
