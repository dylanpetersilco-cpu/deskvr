package com.deskvr.gl

import android.opengl.GLES30

/**
 * Copies an external OES texture (GeckoView output) into a mipmapped 2D texture.
 * External textures cannot have mipmaps, which makes small text shimmer at a distance;
 * the copy + glGenerateMipmap fixes that at the cost of one extra pass per new frame.
 */
class TextureCopier(private val draw: Draw) {
    private var target: RenderTarget? = null

    val texture: Int get() = target?.texture ?: 0

    fun ensure(w: Int, h: Int) {
        val t = target
        if (t != null && t.width == w && t.height == h) return
        t?.release()
        target = RenderTarget(w, h, depth = false, mipmapped = true)
    }

    /** Copies [oesTexture] using its SurfaceTexture transform matrix. Restores nothing: caller rebinds. */
    fun copy(oesTexture: Int, texMatrix: FloatArray) {
        val t = target ?: return
        t.bind()
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        draw.fullscreenTexture(oesTexture, oes = true, texMatrix = texMatrix, flipY = false)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        t.generateMipmaps()
    }

    fun release() { target?.release(); target = null }
}
