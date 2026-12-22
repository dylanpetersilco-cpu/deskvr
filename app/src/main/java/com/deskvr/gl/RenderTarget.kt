package com.deskvr.gl

import android.opengl.GLES30

/** Framebuffer with a colour texture (and optional depth) — eye buffers and texture copies. */
class RenderTarget(val width: Int, val height: Int, depth: Boolean, val mipmapped: Boolean = false) {
    val fbo: Int
    val texture: Int
    private val depthRb: Int

    init {
        texture = GlUtil.genTexture()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        if (mipmapped) {
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, GlUtil.mipLevels(width, height), GLES30.GL_RGBA8, width, height)
            GlUtil.setSharpParams()
        } else {
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA8, width, height)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        }
        val f = IntArray(1); GLES30.glGenFramebuffers(1, f, 0); fbo = f[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, texture, 0)
        depthRb = if (depth) {
            val r = IntArray(1); GLES30.glGenRenderbuffers(1, r, 0)
            GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, r[0])
            GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_DEPTH_COMPONENT24, width, height)
            GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_RENDERBUFFER, r[0])
            r[0]
        } else 0
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        check(status == GLES30.GL_FRAMEBUFFER_COMPLETE) { "Framebuffer incomplete: 0x${Integer.toHexString(status)}" }
    }

    fun bind() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glViewport(0, 0, width, height)
    }

    /**
     * Tells the GPU this target's depth is not needed after the eye is drawn. On the phone's tiled GPU the
     * depth of every tile is otherwise written out to memory each frame (about 11 MB an eye at 1.5x, 1.6 GB/s
     * at 72 fps) and never read again: memory traffic is a large share of the GPU's heat. The picture is unchanged.
     * Call with this target still bound, after the last draw into it.
     */
    fun invalidateDepth() {
        if (depthRb == 0) return
        GLES30.glInvalidateFramebuffer(GLES30.GL_FRAMEBUFFER, 1, DEPTH_ONLY, 0)
    }

    fun generateMipmaps() {
        if (!mipmapped) return
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
    }

    fun release() {
        GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        GlUtil.deleteTexture(texture)
        if (depthRb != 0) GLES30.glDeleteRenderbuffers(1, intArrayOf(depthRb), 0)
    }

    companion object {
        private val DEPTH_ONLY = intArrayOf(GLES30.GL_DEPTH_ATTACHMENT)
    }
}
