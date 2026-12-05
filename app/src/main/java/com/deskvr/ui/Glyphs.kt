package com.deskvr.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import com.deskvr.core.menu.Glyph

/** Simple original icons drawn with paths (easy to swap; no trademarked logos). */
object Glyphs {
    fun draw(c: Canvas, g: Glyph, cx: Float, cy: Float, r: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = r * 0.12f; strokeCap = Paint.Cap.ROUND }
        when (g) {
            Glyph.GLOBE -> {
                c.drawCircle(cx, cy, r, p)
                c.drawOval(cx - r * 0.45f, cy - r, cx + r * 0.45f, cy + r, p)
                c.drawLine(cx - r, cy, cx + r, cy, p)
            }
            Glyph.SPARK -> {
                val path = Path()
                for (i in 0 until 8) {
                    val a = Math.PI * i / 4
                    val rr = if (i % 2 == 0) r else r * 0.35f
                    val x = cx + (Math.sin(a) * rr).toFloat(); val y = cy - (Math.cos(a) * rr).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                p.style = Paint.Style.FILL
                c.drawPath(path, p)
            }
            Glyph.PLAY -> {
                c.drawRoundRect(cx - r, cy - r * 0.7f, cx + r, cy + r * 0.7f, r * 0.3f, r * 0.3f, p)
                val path = Path().apply { moveTo(cx - r * 0.3f, cy - r * 0.35f); lineTo(cx + r * 0.4f, cy); lineTo(cx - r * 0.3f, cy + r * 0.35f); close() }
                p.style = Paint.Style.FILL
                c.drawPath(path, p)
            }
            Glyph.MONITOR -> {
                c.drawRoundRect(cx - r, cy - r * 0.75f, cx + r, cy + r * 0.45f, r * 0.12f, r * 0.12f, p)
                c.drawLine(cx, cy + r * 0.45f, cx, cy + r * 0.8f, p)
                c.drawLine(cx - r * 0.45f, cy + r * 0.85f, cx + r * 0.45f, cy + r * 0.85f, p)
            }
        }
    }
}
