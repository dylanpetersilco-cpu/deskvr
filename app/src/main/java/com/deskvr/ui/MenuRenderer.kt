package com.deskvr.ui

import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import com.deskvr.core.menu.WebMenuController
import com.deskvr.core.screens.WorldRect
import com.deskvr.gl.CanvasTexture
import com.deskvr.gl.Draw

/** Draws the web-pose menu: four big round buttons with glyphs and large labels. */
class MenuRenderer(private val menu: WebMenuController) {
    private val normal = menu.items.map { item -> tex(item.label, item.glyph, false) }
    private val hover = menu.items.map { item -> tex(item.label, item.glyph, true) }

    private fun tex(label: String, glyph: com.deskvr.core.menu.Glyph, hovered: Boolean) = CanvasTexture(256, 352) { c, w, _ ->
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (hovered) UiPaint.ACCENT else Color.argb(235, 40, 48, 60) }
        val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 6f }
        val r = w / 2f - 8f
        c.drawCircle(w / 2f, w / 2f, r, fill)
        c.drawCircle(w / 2f, w / 2f, r, ring)
        Glyphs.draw(c, glyph, w / 2f, w / 2f, r * 0.5f, Color.WHITE)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 0, 0, 0) }
        c.drawRoundRect(RectF(8f, w + 8f, w - 8f, 344f), 20f, 20f, bg)
        UiPaint.fitText(c, label, RectF(8f, w + 8f, w - 8f, 344f), UiPaint.text, 0.7f)
    }

    fun draw(d: Draw) {
        if (!menu.isOpen) return
        val q = Quat.fromYaw(menu.yaw)
        val right = q.rotate(Vec3.RIGHT)
        val grow = 0.6f + 0.4f * easeOut(menu.openAnim)
        for (i in menu.items.indices.take(4)) {
            val c = menu.buttonCenter(i)
            val r = WebMenuController.BUTTON_RADIUS * menu.scales[i] * grow
            val h = r * 2f * 352f / 256f
            // Texture top is the circle; shift the quad down so the circle centre sits on the button centre.
            val center = c + Vec3.UP * (r - h / 2f)
            val rect = WorldRect(center, right, Vec3.UP, r, h / 2f)
            val t = (if (i == menu.hovered) hover[i] else normal[i]).update()
            d.texturedRect(rect, t, alpha = menu.openAnim.coerceIn(0f, 1f))
        }
    }

    fun release() { normal.forEach { it.release() }; hover.forEach { it.release() } }

    private fun easeOut(t: Float) = 1f - (1f - t) * (1f - t)
}
