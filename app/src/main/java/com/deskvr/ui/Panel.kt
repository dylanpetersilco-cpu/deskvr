package com.deskvr.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.RectHit
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.WorldRect
import com.deskvr.gl.CanvasTexture
import com.deskvr.gl.Draw

/** Clickable region of a panel in normalised coordinates (u right, v down). */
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

/**
 * A world-locked flat UI panel drawn with Canvas into a mipmapped texture.
 * Subclasses (or the painter lambda) draw content; buttons/sliders are hit-tested in uv space.
 */
open class Panel(
    val widthM: Float,
    val heightM: Float,
    pxPerMeter: Float = 2200f,
) {
    var pose = ScreenPose(0f, -0.5f, 0.8f)
    var visible = false
    var buttons: List<PanelButton> = emptyList()
    var sliders: List<PanelSlider> = emptyList()
    var hovered: String? = null
        private set
    val pxW = (widthM * pxPerMeter).toInt().coerceIn(64, 2048)
    val pxH = (heightM * pxPerMeter).toInt().coerceIn(32, 2048)
    protected val texture = CanvasTexture(pxW, pxH) { c, w, h -> paint(c, w, h) }

    val rect: WorldRect get() = WorldRect(pose.center, pose.right, pose.up, widthM / 2f, heightM / 2f)

    open fun paint(c: Canvas, w: Int, h: Int) {
        UiPaint.panelBackground(c, w, h)
        for (b in buttons) UiPaint.button(c, w, h, b, b.id == hovered)
    }

    fun invalidate() = texture.invalidate()

    /** Uploads if needed and returns the GL texture (GL thread). */
    fun textureId(): Int = texture.update()

    fun setHovered(id: String?) { if (id != hovered) { hovered = id; texture.invalidate() } }

    fun hit(ray: Ray): RectHit? = if (!visible) null else rect.intersect(ray)

    fun buttonAt(u: Float, v: Float): PanelButton? = buttons.firstOrNull { it.contains(u, v) }
    fun sliderAt(u: Float, v: Float): PanelSlider? = sliders.firstOrNull { it.contains(u, v) }

    fun draw(d: Draw, alpha: Float = 1f) {
        if (!visible) return
        d.texturedRect(rect, texture.update(), alpha = alpha, cornerRadius = 0.08f)
    }

    /** Places the panel in front of [yaw] at [pitch]/[distance], facing the head. */
    fun placeAt(yaw: Float, pitch: Float, distance: Float) { pose = ScreenPose(yaw, pitch, distance) }

    fun release() = texture.release()

    companion object {
        /** Lays out [labels] as equal buttons in one row with padding. */
        fun row(ids: List<Pair<String, String>>, v0: Float = 0.12f, v1: Float = 0.88f, pad: Float = 0.012f): List<PanelButton> {
            val n = ids.size
            val w = (1f - pad * (n + 1)) / n
            return ids.mapIndexed { i, (id, label) ->
                val u0 = pad + i * (w + pad)
                PanelButton(id, label, u0, v0, u0 + w, v1)
            }
        }
    }
}

/** Shared Canvas drawing helpers for a consistent, high-contrast look. */
object UiPaint {
    val ACCENT = Color.rgb(64, 156, 255)
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 22, 26, 32) }
    private val btn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(255, 48, 56, 68) }
    private val btnHover = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ACCENT }
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); textAlign = Paint.Align.CENTER
    }
    val textLeft = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.DEFAULT; textAlign = Paint.Align.LEFT }

    fun panelBackground(c: Canvas, w: Int, h: Int) {
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), h * 0.12f, h * 0.12f, bg)
    }

    fun button(c: Canvas, w: Int, h: Int, b: PanelButton, hovered: Boolean, active: Boolean = false) {
        val r = RectF(b.u0 * w, b.v0 * h, b.u1 * w, b.v1 * h)
        val radius = minOf(r.width(), r.height()) * 0.25f
        c.drawRoundRect(r, radius, radius, if (hovered || active) btnHover else btn)
        fitText(c, b.label, r, text)
    }

    /** Centred text shrunk to fit the rectangle. */
    fun fitText(c: Canvas, s: String, r: RectF, p: Paint, maxSizeFrac: Float = 0.42f) {
        var size = r.height() * maxSizeFrac
        p.textSize = size
        while (p.measureText(s) > r.width() * 0.9f && size > 8f) { size *= 0.9f; p.textSize = size }
        val y = r.centerY() - (p.descent() + p.ascent()) / 2f
        c.drawText(s, r.centerX(), y, p)
    }

    fun slider(c: Canvas, w: Int, h: Int, s: PanelSlider, value: Float, hovered: Boolean) {
        val top = s.v0 * h; val bottom = s.v1 * h
        val labelH = (bottom - top) * 0.45f
        textLeft.textSize = labelH * 0.75f
        c.drawText("${s.label}: ${String.format(java.util.Locale.US, s.format, value)}", s.u0 * w, top + labelH * 0.8f, textLeft)
        val trackY = top + labelH + (bottom - top - labelH) / 2f
        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(80, 90, 105); strokeWidth = h * 0.02f; strokeCap = Paint.Cap.ROUND }
        c.drawLine(s.u0 * w, trackY, s.u1 * w, trackY, track)
        val fx = (s.u0 + (s.u1 - s.u0) * s.fraction(value)) * w
        track.color = ACCENT
        c.drawLine(s.u0 * w, trackY, fx, trackY, track)
        val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (hovered) Color.WHITE else Color.rgb(220, 230, 240) }
        c.drawCircle(fx, trackY, (bottom - top - labelH) * 0.38f, knob)
    }
}

/** Head distance of a point (used for depth push/pull). */
fun Vec3.headDistance() = length()
