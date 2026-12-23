package com.deskvr.content

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.view.KeyEvent
import com.deskvr.core.screens.ContentResolution
import com.deskvr.gl.Draw
import com.deskvr.gl.GlUtil

/** Sharpness test pattern: line pairs, text from 8 to 48 px, a grid and the content resolution. */
class TestPatternContent : ScreenContent {
    override val title = "Test pattern"
    override val topRowFirst = true
    override val acceptsText = false
    override var texture = 0
        private set
    override var frameSerial = 0L
        private set
    private var res = ContentResolution(1920, 1080)
    private var dirty = true

    override fun initGl(draw: Draw, resolution: ContentResolution) { res = resolution; dirty = true }

    override fun updateGl(nowMs: Long, inView: Boolean) {
        if (!dirty) return
        dirty = false
        val bmp = render(res.width, res.height)
        GlUtil.deleteTexture(texture)
        texture = GlUtil.genTexture()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, GlUtil.mipLevels(bmp.width, bmp.height), GLES30.GL_RGBA8, bmp.width, bmp.height)
        GlUtil.setSharpParams()
        GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, bmp)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        bmp.recycle()
        frameSerial++
    }

    override fun setResolution(resolution: ContentResolution) { if (resolution != res) { res = resolution; dirty = true } }
    override fun pointer(action: PointerAction, u: Float, v: Float) = Unit
    override fun key(event: KeyEvent) = Unit
    override fun text(text: String) = Unit
    override fun status(): String? = null
    override fun releaseGl() { GlUtil.deleteTexture(texture); texture = 0 }

    companion object {
        fun render(w: Int, h: Int): Bitmap {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.drawColor(Color.WHITE)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            // Grid every 100 px.
            p.color = Color.rgb(200, 200, 200); p.strokeWidth = 1f
            for (x in 0 until w step 100) c.drawLine(x.toFloat(), 0f, x.toFloat(), h.toFloat(), p)
            for (y in 0 until h step 100) c.drawLine(0f, y.toFloat(), w.toFloat(), y.toFloat(), p)
            // Line-pair blocks: 1, 2, 3, 4 px.
            p.isAntiAlias = false; p.color = Color.BLACK
            for ((i, lw) in listOf(1, 2, 3, 4).withIndex()) {
                val x0 = 40 + i * 180
                for (k in 0 until 20) c.drawRect((x0 + k * lw * 2).toFloat(), 40f, (x0 + k * lw * 2 + lw).toFloat(), 160f, p)
                for (k in 0 until 20) c.drawRect(x0.toFloat(), (180 + k * lw * 2).toFloat(), (x0 + 150).toFloat(), (180 + k * lw * 2 + lw).toFloat(), p)
            }
            p.isAntiAlias = true
            p.typeface = Typeface.DEFAULT
            var y = 300f
            for (size in listOf(8, 10, 12, 14, 16, 18, 20, 24, 28, 32, 40, 48)) {
                p.textSize = size.toFloat()
                c.drawText("$size px  The quick brown fox jumps over the lazy dog 0123456789", 40f, y, p)
                y += size * 1.6f
                if (y > h - 60) break
            }
            p.textSize = 36f; p.typeface = Typeface.DEFAULT_BOLD; p.color = Color.rgb(0, 90, 200)
            c.drawText("DeskVR test pattern  ${w}x$h", 40f, h - 30f, p)
            // Corner markers.
            p.color = Color.RED
            c.drawRect(0f, 0f, 20f, 20f, p); c.drawRect(w - 20f, 0f, w.toFloat(), 20f, p)
            c.drawRect(0f, h - 20f, 20f, h.toFloat(), p); c.drawRect(w - 20f, h - 20f, w.toFloat(), h.toFloat(), p)
            return b
        }
    }
}
