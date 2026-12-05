package com.deskvr.screens

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.deskvr.content.ScreenContent
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.RectHit
import com.deskvr.core.screens.ScreenState
import com.deskvr.core.screens.WorldRect
import com.deskvr.gl.CanvasTexture
import com.deskvr.ui.UiPaint

/** Which part of a screen's chrome a ray hits. */
sealed class ChromeHit {
    data class Content(val hit: RectHit) : ChromeHit()
    data class Handle(val hit: RectHit) : ChromeHit()
    data class Corner(val index: Int, val hit: RectHit) : ChromeHit()
    data class TopButton(val id: String, val hit: RectHit) : ChromeHit()
}

/** A live screen: pure state + content + its chrome textures and animation. */
class ScreenEntity(var state: ScreenState, val content: ScreenContent, val createdMs: Long) {
    var lastHoverMs = 0L
    var addressEditing = false
    var addressBuffer = ""
    private var lastUrlShown = ""
    private var lastStatus: String? = null

    val id get() = state.id
    val rect: WorldRect get() = state.rect

    /** Spawn animation 0..1. */
    fun spawnProgress(nowMs: Long) = ((nowMs - createdMs) / 300f).coerceIn(0f, 1f)

    // ---------------- chrome geometry ----------------
    private val barH = 0.045f
    private val gap = 0.03f

    fun topBarRect(): WorldRect {
        val r = rect
        val w = maxOf(r.halfWidth * 2f, 0.42f)
        val c = r.pointAt(0f, r.halfHeight + gap + barH / 2f)
        return WorldRect(c, r.right, r.up, w / 2f, barH / 2f)
    }

    fun handleRect(): WorldRect {
        val r = rect
        val w = (r.halfWidth * 0.8f).coerceIn(0.12f, 0.35f)
        val c = r.pointAt(0f, -r.halfHeight - gap - 0.0125f)
        return WorldRect(c, r.right, r.up, w / 2f, 0.0125f)
    }

    fun cornerRect(i: Int): WorldRect {
        val r = rect
        val sx = if (i == 0 || i == 3) -1f else 1f
        val sy = if (i < 2) 1f else -1f
        val c = r.pointAt(sx * (r.halfWidth + 0.012f), sy * (r.halfHeight + 0.012f))
        return WorldRect(c, r.right, r.up, 0.022f, 0.022f)
    }

    /** Buttons of the top bar, in its uv space. */
    fun topButtons(): List<Pair<String, ClosedFloatingPointRange<Float>>> {
        val ids = if (state.isWeb) listOf("back", "reload", "address", "rotate", "size", "curve", "close")
        else listOf("title", "rotate", "size", "curve", "close")
        val widths = ids.map { if (it == "address" || it == "title") 0f else 0.09f }
        val fixed = widths.sum()
        val flex = (1f - fixed).coerceAtLeast(0.2f)
        var u = 0f
        return ids.mapIndexed { i, id ->
            val w = if (widths[i] == 0f) flex else widths[i]
            val range = u..(u + w)
            u += w
            id to range
        }
    }

    fun chromeVisible(nowMs: Long, focused: Boolean) = focused || nowMs - lastHoverMs < 2500

    fun hitTest(ray: Ray, nowMs: Long, focused: Boolean): Pair<ChromeHit, Float>? {
        var best: Pair<ChromeHit, Float>? = null
        fun consider(h: ChromeHit, t: Float) { if (best == null || t < best!!.second) best = h to t }
        rect.intersect(ray)?.let { consider(ChromeHit.Content(it), it.t) }
        if (chromeVisible(nowMs, focused)) {
            handleRect().intersect(ray, margin = 0.01f)?.let { consider(ChromeHit.Handle(it), it.t - 0.001f) }
            topBarRect().intersect(ray)?.let { h ->
                val id = topButtons().firstOrNull { h.u in it.second }?.first
                if (id != null && id != "title") consider(ChromeHit.TopButton(id, h), h.t - 0.001f)
            }
            for (i in 0 until 4) cornerRect(i).intersect(ray, margin = 0.008f)?.let { consider(ChromeHit.Corner(i, it), it.t - 0.002f) }
        }
        return best
    }

    // ---------------- chrome textures ----------------
    var hoveredButton: String? = null
        set(v) { if (v != field) { field = v; topBar.invalidate() } }

    val topBar = CanvasTexture(1600, 112) { c, w, h -> paintTopBar(c, w, h) }
    val statusTex = CanvasTexture(1024, 96) { c, w, h -> paintStatus(c, w, h) }

    /** Refreshes text that comes from the content (URL, status). */
    fun refreshChrome() {
        val url = if (addressEditing) addressBuffer + "▏" else content.currentUrl
        if (url != lastUrlShown) { lastUrlShown = url; topBar.invalidate() }
        val st = content.status()
        if (st != lastStatus) { lastStatus = st; statusTex.invalidate() }
    }

    val status: String? get() = lastStatus

    private fun paintTopBar(c: Canvas, w: Int, h: Int) {
        UiPaint.panelBackground(c, w, h)
        for ((id, range) in topButtons()) {
            val r = RectF(range.start * w + 4, 6f, range.endInclusive * w - 4, h - 6f)
            when (id) {
                "address", "title" -> {
                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = if (addressEditing) Color.WHITE else if (hoveredButton == id) Color.rgb(70, 80, 95) else Color.rgb(36, 42, 52)
                    }
                    c.drawRoundRect(r, 16f, 16f, p)
                    val tp = Paint(UiPaint.textLeft).apply { textSize = h * 0.42f; color = if (addressEditing) Color.BLACK else Color.WHITE }
                    val text = if (id == "title") content.title else (if (addressEditing) addressBuffer + "|" else content.currentUrl)
                    c.save(); c.clipRect(r)
                    val tw = tp.measureText(text)
                    val x = if (tw > r.width() - 24f && addressEditing) r.right - 12f - tw else r.left + 12f
                    c.drawText(text, x, r.centerY() - (tp.descent() + tp.ascent()) / 2f, tp)
                    c.restore()
                }
                else -> {
                    val label = when (id) {
                        "back" -> "Back"; "reload" -> "Reload"; "rotate" -> "Rotate"; "size" -> "Size"
                        "curve" -> if (state.curved) "Flat" else "Curve"; "close" -> "Close"; else -> id
                    }
                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = when {
                            hoveredButton == id && id == "close" -> Color.rgb(210, 60, 60)
                            hoveredButton == id -> UiPaint.ACCENT
                            else -> Color.rgb(48, 56, 68)
                        }
                    }
                    c.drawRoundRect(r, 16f, 16f, p)
                    UiPaint.fitText(c, label, r, UiPaint.text, 0.42f)
                }
            }
        }
    }

    private fun paintStatus(c: Canvas, w: Int, h: Int) {
        val s = lastStatus ?: return
        UiPaint.panelBackground(c, w, h)
        UiPaint.fitText(c, s, RectF(0f, 0f, w.toFloat(), h.toFloat()), UiPaint.text, 0.4f)
    }

    fun releaseChrome() { topBar.release(); statusTex.release() }

    /** Direction from head to the screen centre. */
    val direction: Vec3 get() = state.pose.direction
}
