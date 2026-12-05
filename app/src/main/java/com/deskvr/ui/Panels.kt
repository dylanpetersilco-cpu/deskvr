package com.deskvr.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.deskvr.core.input.KeyType
import com.deskvr.core.input.KeyboardLayout
import com.deskvr.core.input.KeyboardState
import com.deskvr.core.screens.SnapLayout

/** Floating world-locked toolbar below the screens. */
class Toolbar : Panel(widthM = 0.62f, heightM = 0.075f) {
    var passthroughOn = true
        set(v) { field = v; invalidate() }
    var keyboardOn = false
        set(v) { field = v; invalidate() }
    var listening = false
        set(v) { field = v; invalidate() }

    init {
        buttons = row(listOf(
            "recenter" to "Recenter", "passthrough" to "Passthrough", "add" to "Add Screen", "layouts" to "Layouts",
            "keyboard" to "Keyboard", "dictation" to "Dictate", "sliders" to "Adjust", "exit" to "Exit",
        ))
        visible = true
    }

    override fun paint(c: Canvas, w: Int, h: Int) {
        UiPaint.panelBackground(c, w, h)
        for (b in buttons) {
            val active = (b.id == "passthrough" && passthroughOn) || (b.id == "keyboard" && keyboardOn) || (b.id == "dictation" && listening)
            UiPaint.button(c, w, h, b, b.id == hovered, active)
        }
    }
}

/** Snap layouts, gather, test pattern. */
class LayoutsPanel : Panel(widthM = 0.42f, heightM = 0.16f) {
    init {
        val top = row(listOf(
            SnapLayout.ROW_OF_3.name to SnapLayout.ROW_OF_3.label,
            SnapLayout.GRID_2X2.name to SnapLayout.GRID_2X2.label,
            SnapLayout.CENTER_PLUS_SIDES.name to "Centre + sides",
        ), v0 = 0.08f, v1 = 0.46f)
        val bottom = row(listOf("gather" to "Gather in front", "test" to "Test pattern", "close" to "Close"), v0 = 0.54f, v1 = 0.92f)
        buttons = top + bottom
    }
}

/** In-VR pinch-draggable sliders for IPD, k1/k2 and passthrough opacity. */
class SlidersPanel : Panel(widthM = 0.46f, heightM = 0.30f) {
    val values = HashMap<String, Float>()

    init {
        val ids = listOf(
            Triple("ipd", "IPD (mm)", Triple(55f, 75f, "%.1f")),
            Triple("k1", "Distortion k1", Triple(-0.2f, 1.2f, "%.3f")),
            Triple("k2", "Distortion k2", Triple(-0.2f, 1.2f, "%.3f")),
            Triple("opacity", "Passthrough opacity", Triple(0f, 1f, "%.2f")),
        )
        val rowH = 0.8f / ids.size
        sliders = ids.mapIndexed { i, (id, label, r) ->
            PanelSlider(id, label, 0.06f, 0.04f + i * rowH, 0.94f, 0.04f + (i + 1) * rowH - 0.02f, r.first, r.second, r.third)
        }
        buttons = listOf(PanelButton("close", "Done", 0.35f, 0.86f, 0.65f, 0.97f))
    }

    fun set(id: String, v: Float) { values[id] = v; invalidate() }

    override fun paint(c: Canvas, w: Int, h: Int) {
        UiPaint.panelBackground(c, w, h)
        for (s in sliders) UiPaint.slider(c, w, h, s, values[s.id] ?: s.min, s.id == hovered)
        for (b in buttons) UiPaint.button(c, w, h, b, b.id == hovered)
    }
}

/** Large-key QWERTY keyboard. */
class KeyboardPanel : Panel(widthM = 0.60f, heightM = 0.26f) {
    val state = KeyboardState()
    var pressedLabel: String? = null

    override fun paint(c: Canvas, w: Int, h: Int) {
        UiPaint.panelBackground(c, w, h)
        val kw = w / KeyboardLayout.COLUMNS
        val kh = h / KeyboardLayout.ROWS.toFloat()
        val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(52, 60, 72) }
        val mod = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(36, 44, 56) }
        val hi = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = UiPaint.ACCENT }
        for (k in KeyboardLayout.keys) {
            val r = RectF(k.x * kw + 4, k.row * kh + 4, (k.x + k.width) * kw - 4, (k.row + 1) * kh - 4)
            val id = keyId(k.row, k.x)
            val active = (k.type == KeyType.SHIFT && state.shift) || (k.type == KeyType.CAPS && state.caps)
            val p = when {
                id == hovered || active -> hi
                k.type == KeyType.CHAR -> base
                else -> mod
            }
            c.drawRoundRect(r, kh * 0.15f, kh * 0.15f, p)
            UiPaint.fitText(c, state.label(k), r, UiPaint.text, 0.5f)
        }
    }

    companion object { fun keyId(row: Int, x: Float) = "k$row:$x" }
}

/** Transient message, optionally with one action button. */
class MessagePanel : Panel(widthM = 0.5f, heightM = 0.12f) {
    var message = ""
    var actionLabel: String? = null
    var action: (() -> Unit)? = null
    var hideAtMs = 0L

    fun show(text: String, nowMs: Long, actionLabel: String? = null, action: (() -> Unit)? = null) {
        message = text; this.actionLabel = actionLabel; this.action = action
        buttons = if (actionLabel != null) listOf(
            PanelButton("action", actionLabel, 0.08f, 0.56f, 0.48f, 0.92f),
            PanelButton("dismiss", "Dismiss", 0.52f, 0.56f, 0.92f, 0.92f),
        ) else emptyList()
        hideAtMs = nowMs + if (actionLabel != null) 15000 else 4000
        visible = true
        invalidate()
    }

    fun tick(nowMs: Long) { if (visible && nowMs > hideAtMs) visible = false }

    override fun paint(c: Canvas, w: Int, h: Int) {
        UiPaint.panelBackground(c, w, h)
        val textArea = if (buttons.isEmpty()) RectF(0f, 0f, w.toFloat(), h.toFloat()) else RectF(0f, 0f, w.toFloat(), h * 0.52f)
        UiPaint.fitText(c, message, textArea, UiPaint.text, if (buttons.isEmpty()) 0.32f else 0.5f)
        for (b in buttons) UiPaint.button(c, w, h, b, b.id == hovered)
    }
}

/** Tiny head-locked performance HUD (the only head-locked UI). */
class HudPanel : Panel(widthM = 0.16f, heightM = 0.06f, pxPerMeter = 3200f) {
    var lines: List<String> = emptyList()
        set(v) { if (v != field) { field = v; invalidate() } }
    var warning = false

    override fun paint(c: Canvas, w: Int, h: Int) {
        val bg = Paint().apply { color = if (warning) Color.argb(200, 120, 30, 20) else Color.argb(170, 0, 0, 0) }
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), 12f, 12f, bg)
        val p = UiPaint.textLeft
        p.textSize = h / (lines.size.coerceAtLeast(1) + 0.6f) * 0.8f
        lines.forEachIndexed { i, s -> c.drawText(s, 10f, (i + 1) * p.textSize * 1.15f, p) }
    }
}
