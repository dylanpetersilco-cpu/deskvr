package com.deskvr.gl

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.opengl.GLES30
import android.opengl.GLUtils

/**
 * A texture drawn with Android's Canvas (text, buttons, icons). Redrawn only when [invalidate]d.
 * Uploaded with mipmaps + anisotropic filtering so small text stays readable.
 */
class CanvasTexture(val width: Int, val height: Int, private val painter: (Canvas, Int, Int) -> Unit) {
    private val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    var texture = 0
        private set
    private var dirty = true

    fun invalidate() { dirty = true }

    /** Redraws and uploads if needed. GL thread only. Returns the texture id. */
    fun update(): Int {
        if (texture == 0) {
            texture = GlUtil.genTexture()
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, GlUtil.mipLevels(width, height), GLES30.GL_RGBA8, width, height)
            GlUtil.setSharpParams()
        }
        if (dirty) {
            dirty = false
            bitmap.eraseColor(Color.TRANSPARENT)
            painter(canvas, width, height)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
            GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, bitmap)
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        }
        return texture
    }

    fun release() { GlUtil.deleteTexture(texture); texture = 0; bitmap.recycle() }
}
