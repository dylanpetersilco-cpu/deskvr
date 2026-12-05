package com.deskvr.ui.glass

import android.content.Context
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.Matrix
import com.deskvr.core.ui.GlassTokens
import com.deskvr.gl.GlUtil
import com.deskvr.gl.RenderTarget
import java.nio.FloatBuffer

/**
 * Owns the DeskVR Glass GPU resources: shaders, the SDF atlas, the batch, the quarter-resolution
 * Kawase blur of the passthrough and the void background. GL thread only.
 */
class GlassRenderer(context: Context) {
    val shaders = GlassShaders()
    val atlas = GlassAtlas.build(context)
    val batch = GlassBatch(atlas)

    private val quad: FloatBuffer = GlUtil.floatBuffer(8).apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }
    private var blurA: RenderTarget? = null
    private var blurB: RenderTarget? = null
    private var lastSerial = -1L
    /** True when the blur texture holds a current passthrough image. */
    var blurReady = false
        private set

    /** Passthrough quad in head space at z = -20 m: centre x, y and size w, h. */
    val passRect = FloatArray(4)
    var passOpacity = 1f
    var blurEnabled = true
    var highContrast = false

    private val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val shadowData = FloatArray(32)
    private var shadowCount = 0

    /**
     * Blurs the newest camera frame at about a quarter of its resolution (3 Kawase passes).
     * Skipped when the camera hasn't produced a new frame since last time.
     */
    fun updateBlur(oesTexture: Int, texMatrix: FloatArray, serial: Long, uprightAspect: Float, available: Boolean) {
        if (!blurEnabled || !available || oesTexture == 0) { blurReady = false; return }
        if (serial == lastSerial && blurReady) return
        lastSerial = serial
        val w = 320; val h = (w / uprightAspect.coerceIn(0.3f, 3f)).toInt().coerceIn(64, 640)
        if (blurA?.width != w || blurA?.height != h) {
            blurA?.release(); blurB?.release()
            blurA = RenderTarget(w, h, depth = false); blurB = RenderTarget(w, h, depth = false)
        }
        val a = blurA!!; val b = blurB!!
        GLES30.glDisable(GLES30.GL_BLEND); GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        // Downsample OES -> A
        a.bind()
        val d = shaders.blurDown
        GLES30.glUseProgram(d.id)
        GLES30.glUniformMatrix4fv(d.uTexMatrix, 1, false, texMatrix, 0)
        GLES30.glUniform2f(d.uTexel, 1f / w, 1f / h)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexture)
        GLES30.glUniform1i(d.uTex, 0)
        fullscreen(d.aPos)
        // Kawase passes A->B->A->B
        val k = shaders.kawase
        GLES30.glUseProgram(k.id)
        GLES30.glUniformMatrix4fv(k.uTexMatrix, 1, false, identity, 0)
        GLES30.glUniform2f(k.uTexel, 1f / w, 1f / h)
        GLES30.glUniform1i(k.uTex, 0)
        val offsets = floatArrayOf(GlassTokens.Blur.offset0, GlassTokens.Blur.offset1, GlassTokens.Blur.offset2)
        var src = a; var dst = b
        for (o in offsets) {
            dst.bind()
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, src.texture)
            GLES30.glUniform1f(k.uOffset, o)
            fullscreen(k.aPos)
            val t = src; src = dst; dst = t
        }
        blurTex = src.texture
        blurReady = true
    }

    private var blurTex = 0

    private fun fullscreen(aPos: Int) {
        quad.position(0)
        GLES30.glEnableVertexAttribArray(aPos)
        GLES30.glVertexAttribPointer(aPos, 2, GLES30.GL_FLOAT, false, 8, quad)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(aPos)
    }

    /** Floor shadows for the void: up to 8 ellipses (x, z centre and radii, metres). */
    fun setFloorShadows(list: List<FloatArray>) {
        shadowCount = minOf(8, list.size)
        for (i in 0 until shadowCount) System.arraycopy(list[i], 0, shadowData, i * 4, 4)
    }

    /** Void gradient with floor shadows, drawn instead of passthrough. */
    fun drawBackground(invViewProj: FloatArray) {
        val p = shaders.background
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUseProgram(p.id)
        GLES30.glUniformMatrix4fv(p.uInvViewProj, 1, false, invViewProj, 0)
        rgb(p.uTop, GlassTokens.Color.voidTop); rgb(p.uHorizon, GlassTokens.Color.voidHorizon); rgb(p.uFloor, GlassTokens.Color.voidFloor)
        val s = GlassTokens.Color.voidShadow
        GLES30.glUniform4f(p.uShadow, c(s, 16), c(s, 8), c(s, 0), c(s, 24))
        GLES30.glUniform1f(p.uFloorY, GlassTokens.Layout.floorY)
        GLES30.glUniform4fv(p.uShadows, 8, shadowData, 0)
        GLES30.glUniform1i(p.uShadowCount, shadowCount)
        fullscreen(p.aPos)
        GLES30.glEnable(GLES30.GL_BLEND)
    }

    /** Draws a range of the batch for the current eye. */
    fun drawBatch(viewProj: FloatArray, headRot: FloatArray, first: Int, last: Int) {
        if (last <= first) return
        val p = shaders.glass
        GLES30.glUseProgram(p.id)
        GLES30.glUniformMatrix4fv(p.uViewProj, 1, false, viewProj, 0)
        GLES30.glUniformMatrix4fv(p.uHeadRot, 1, false, headRot, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, atlas.texture)
        GLES30.glUniform1i(p.uAtlas, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, if (blurReady) blurTex else 0)
        GLES30.glUniform1i(p.uBlur, 1)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glUniform4f(p.uPassRect, passRect[0], passRect[1], passRect[2], passRect[3])
        GLES30.glUniform4f(p.uBackdrop, if (blurReady && blurEnabled) 1f else 0f, passOpacity, GlassTokens.Color.backdropGain, 0f)
        rgb(p.uVoidTop, GlassTokens.Color.voidTop); rgb(p.uVoidHorizon, GlassTokens.Color.voidHorizon); rgb(p.uVoidFloor, GlassTokens.Color.voidFloor)
        val h = GlassTokens.Color.glassHighlight
        GLES30.glUniform4f(p.uHighlight, c(h, 16), c(h, 8), c(h, 0), if (highContrast) 0.9f else c(h, 24))
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        batch.draw(p, first, last)
    }

    private fun c(v: Long, s: Int) = ((v shr s) and 0xFF) / 255f
    private fun rgb(loc: Int, v: Long) = GLES30.glUniform3f(loc, c(v, 16), c(v, 8), c(v, 0))

    fun release() {
        blurA?.release(); blurB?.release(); blurA = null; blurB = null
        batch.release(); atlas.release()
    }
}
