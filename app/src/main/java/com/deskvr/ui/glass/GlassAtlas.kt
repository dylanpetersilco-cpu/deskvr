package com.deskvr.ui.glass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import android.opengl.GLES30
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.PathParser
import com.deskvr.R
import com.deskvr.core.ui.GlassIconData
import com.deskvr.core.ui.SdfGenerator
import com.deskvr.gl.GlUtil
import java.nio.ByteBuffer

/**
 * One single-channel signed-distance-field atlas holding Inter Regular, Inter SemiBold and every icon.
 * Text and icons are drawn from it by the glass shader, so they stay crisp at any size or distance
 * and the whole UI batches into a couple of draw calls.
 */
class GlassAtlas private constructor(
    val texture: Int,
    private val glyphs: Array<HashMap<Char, Glyph>>,
    private val icons: Map<String, Cell>,
) {
    /** Atlas cell in texture coordinates. */
    data class Cell(val u0: Float, val v0: Float, val u1: Float, val v1: Float)

    /**
     * A glyph: [advance] in em; the cell quad spans [left]..[right] horizontally and [top] (above
     * baseline, positive) .. [bottom] (below, negative) in em.
     */
    data class Glyph(val cell: Cell, val advance: Float, val left: Float, val right: Float, val top: Float, val bottom: Float)

    fun glyph(strong: Boolean, c: Char): Glyph? = glyphs[if (strong) 1 else 0][c] ?: glyphs[if (strong) 1 else 0]['?']

    fun icon(name: String): Cell? = icons[name]

    /** Width of [s] in dp at [sizeDp]. */
    fun measure(s: String, sizeDp: Float, strong: Boolean): Float {
        var w = 0f
        for (c in s) w += (glyph(strong, c)?.advance ?: 0.5f) * sizeDp
        return w
    }

    /** Longest prefix of [s] that fits [maxDp], with an ellipsis if cut. */
    fun ellipsize(s: String, sizeDp: Float, strong: Boolean, maxDp: Float): String {
        if (measure(s, sizeDp, strong) <= maxDp) return s
        val ell = "…"
        var w = measure(ell, sizeDp, strong)
        val sb = StringBuilder()
        for (c in s) {
            val a = (glyph(strong, c)?.advance ?: 0.5f) * sizeDp
            if (w + a > maxDp) break
            sb.append(c); w += a
        }
        return sb.toString().trimEnd() + ell
    }

    fun release() = GlUtil.deleteTexture(texture)

    companion object {
        const val CELL = 64
        private const val COLS = 32
        private const val ROWS = 16
        const val WIDTH = CELL * COLS
        const val HEIGHT = CELL * ROWS
        private const val EM_PX = 40f
        private const val ORIGIN_X = 12f
        private const val BASELINE_Y = 46f
        private const val SPREAD = 6f
        /** Icons are drawn 48 px inside the 64 px cell; a 24-unit icon of size S dp needs a quad S*64/48 wide. */
        const val ICON_QUAD_SCALE = 64f / 48f

        private val CHARS: String = buildString {
            for (c in 32..126) append(c.toChar())
            append("…°•–—’×▏·›")
        }

        /** Builds the atlas (CPU work ~100 ms) and uploads it. GL thread only. */
        fun build(context: Context): GlassAtlas {
            val regular = runCatching { ResourcesCompat.getFont(context, R.font.inter_regular) }.getOrNull() ?: Typeface.DEFAULT
            val strong = runCatching { ResourcesCompat.getFont(context, R.font.inter_semibold) }.getOrNull()
                ?: Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            val atlas = ByteArray(WIDTH * HEIGHT)
            val bmp = Bitmap.createBitmap(CELL, CELL, Bitmap.Config.ALPHA_8)
            val canvas = Canvas(bmp)
            val rowBytes = bmp.rowBytes
            val pixels = ByteArray(rowBytes * CELL)
            val cov = FloatArray(CELL * CELL)
            var slot = 0

            fun place(draw: (Canvas) -> Unit): Cell {
                bmp.eraseColor(Color.TRANSPARENT)
                draw(canvas)
                val buf = ByteBuffer.wrap(pixels)
                bmp.copyPixelsToBuffer(buf)
                for (y in 0 until CELL) for (x in 0 until CELL) cov[y * CELL + x] = (pixels[y * rowBytes + x].toInt() and 0xFF) / 255f
                val sdf = SdfGenerator.generate(cov, CELL, CELL, SPREAD)
                val cx = (slot % COLS) * CELL; val cy = (slot / COLS) * CELL
                for (y in 0 until CELL) System.arraycopy(sdf, y * CELL, atlas, (cy + y) * WIDTH + cx, CELL)
                slot++
                return Cell(cx.toFloat() / WIDTH, cy.toFloat() / HEIGHT, (cx + CELL).toFloat() / WIDTH, (cy + CELL).toFloat() / HEIGHT)
            }

            val maps = arrayOf(HashMap<Char, Glyph>(), HashMap<Char, Glyph>())
            for ((wi, tf) in listOf(regular, strong).withIndex()) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = tf; textSize = EM_PX; color = Color.WHITE }
                for (c in CHARS) {
                    val s = c.toString()
                    val cell = if (c == ' ') Cell(0f, 0f, 0f, 0f) else place { cv -> cv.drawText(s, ORIGIN_X, BASELINE_Y, paint) }
                    maps[wi][c] = Glyph(
                        cell, paint.measureText(s) / EM_PX,
                        left = -ORIGIN_X / EM_PX, right = (CELL - ORIGIN_X) / EM_PX,
                        top = BASELINE_Y / EM_PX, bottom = -(CELL - BASELINE_Y) / EM_PX,
                    )
                }
            }
            val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE; color = Color.WHITE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
                strokeWidth = GlassIconData.STROKE * 2f
            }
            val m = Matrix().apply { setScale(2f, 2f); postTranslate(8f, 8f) }
            val icons = HashMap<String, Cell>()
            for ((name, paths) in GlassIconData.paths) {
                icons[name] = place { cv ->
                    for (d in paths) {
                        val p = runCatching { PathParser.createPathFromPathData(d) }.getOrNull() ?: continue
                        p.transform(m)
                        cv.drawPath(p, iconPaint)
                    }
                }
            }
            bmp.recycle()

            val tex = GlUtil.genTexture()
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, GlUtil.mipLevels(WIDTH, HEIGHT).coerceAtMost(5), GLES30.GL_R8, WIDTH, HEIGHT)
            GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, WIDTH, HEIGHT, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, ByteBuffer.wrap(atlas))
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
            return GlassAtlas(tex, maps, icons)
        }
    }
}
