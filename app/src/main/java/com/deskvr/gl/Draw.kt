package com.deskvr.gl

import android.opengl.GLES11Ext
import android.opengl.GLES30
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.WorldRect
import java.nio.FloatBuffer
import kotlin.math.cos
import kotlin.math.sin

/** Immediate-style drawing helpers using client-side vertex arrays (small vertex counts). */
class Draw(val shaders: Shaders) {
    private val buf: FloatBuffer = GlUtil.floatBuffer(4096 * 5)
    private val identity = FloatArray(16).also { android.opengl.Matrix.setIdentityM(it, 0) }
    private val fullQuad: FloatBuffer = GlUtil.floatBuffer(8).apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }

    /** View-projection for the current eye. */
    val viewProj = FloatArray(16)

    /**
     * Draws a textured world rectangle (flat or curved) as a triangle strip.
     * uv: (0,0) top-left of the image. [oes] selects the external-texture program.
     */
    fun texturedRect(
        rect: WorldRect, texture: Int, oes: Boolean = false, alpha: Float = 1f,
        tint: FloatArray? = null, texMatrix: FloatArray = identity, cornerRadius: Float = 0f,
        uv0: Float = 0f, uv1: Float = 1f, vFlip: Boolean = true, mvp: FloatArray = viewProj,
    ) {
        val segs = if (rect.curveRadius > 0f) 32 else 1
        buf.clear()
        for (i in 0..segs) {
            val fx = i.toFloat() / segs
            val lx = (fx - 0.5f) * 2f * rect.halfWidth
            val top = rect.pointAt(lx, rect.halfHeight)
            val bot = rect.pointAt(lx, -rect.halfHeight)
            val u = uv0 + (uv1 - uv0) * fx
            val vTop = if (vFlip) 0f else 1f
            val vBot = if (vFlip) 1f else 0f
            buf.put(bot.x).put(bot.y).put(bot.z).put(u).put(vBot)
            buf.put(top.x).put(top.y).put(top.z).put(u).put(vTop)
        }
        val count = (segs + 1) * 2
        val p = if (oes) shaders.oes else shaders.tex
        GLES30.glUseProgram(p.id)
        GLES30.glUniformMatrix4fv(p.uMvp, 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(p.uTexMatrix, 1, false, texMatrix, 0)
        val t = tint ?: WHITE
        GLES30.glUniform4f(p.uTint, t[0], t[1], t[2], t[3] * alpha)
        val aspect = rect.halfWidth / rect.halfHeight
        GLES30.glUniform2f(p.uCorner, cornerRadius / aspect, cornerRadius)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(if (oes) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES30.GL_TEXTURE_2D, texture)
        GLES30.glUniform1i(p.uTex, 0)
        bindPosUv(p.aPos, p.aUv)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, count)
        unbind(p.aPos, p.aUv)
    }

    /** Solid-colour world rectangle. */
    fun solidRect(rect: WorldRect, color: FloatArray, mvp: FloatArray = viewProj) {
        val segs = if (rect.curveRadius > 0f) 32 else 1
        buf.clear()
        for (i in 0..segs) {
            val lx = (i.toFloat() / segs - 0.5f) * 2f * rect.halfWidth
            val b = rect.pointAt(lx, -rect.halfHeight); val t = rect.pointAt(lx, rect.halfHeight)
            buf.put(b.x).put(b.y).put(b.z).put(t.x).put(t.y).put(t.z)
        }
        drawColor(GLES30.GL_TRIANGLE_STRIP, (segs + 1) * 2, color, mvp)
    }

    fun lines(points: List<Vec3>, color: FloatArray, width: Float = 3f, mvp: FloatArray = viewProj) {
        if (points.size < 2) return
        buf.clear()
        for (p in points) buf.put(p.x).put(p.y).put(p.z)
        GLES30.glLineWidth(width)
        drawColor(GLES30.GL_LINES, points.size, color, mvp)
    }

    fun points(points: List<Vec3>, color: FloatArray, sizePx: Float, mvp: FloatArray = viewProj) {
        if (points.isEmpty()) return
        buf.clear()
        for (p in points) buf.put(p.x).put(p.y).put(p.z)
        drawColor(GLES30.GL_POINTS, points.size, color, mvp, pointSize = sizePx, round = true)
    }

    /** Ring (or arc for progress < 1) of radius r around [center] in the plane facing [normal]. */
    fun ring(center: Vec3, right: Vec3, up: Vec3, radius: Float, thickness: Float, progress: Float, color: FloatArray, mvp: FloatArray = viewProj) {
        val segs = 48
        val n = (segs * progress.coerceIn(0f, 1f)).toInt().coerceAtLeast(1)
        buf.clear()
        for (i in 0..n) {
            val a = (Math.PI / 2 - i.toDouble() / segs * 2 * Math.PI).toFloat()
            val d = right * cos(a) + up * sin(a)
            val o = center + d * (radius + thickness / 2f)
            val inn = center + d * (radius - thickness / 2f)
            buf.put(o.x).put(o.y).put(o.z).put(inn.x).put(inn.y).put(inn.z)
        }
        drawColor(GLES30.GL_TRIANGLE_STRIP, (n + 1) * 2, color, mvp)
    }

    /** Filled disc. */
    fun disc(center: Vec3, right: Vec3, up: Vec3, radius: Float, color: FloatArray, mvp: FloatArray = viewProj) {
        val segs = 40
        buf.clear()
        buf.put(center.x).put(center.y).put(center.z)
        for (i in 0..segs) {
            val a = (i.toDouble() / segs * 2 * Math.PI).toFloat()
            val p = center + (right * cos(a) + up * sin(a)) * radius
            buf.put(p.x).put(p.y).put(p.z)
        }
        drawColor(GLES30.GL_TRIANGLE_FAN, segs + 2, color, mvp)
    }

    /** Full-viewport quad with the distortion program. */
    fun distortionPass(eyeTexture: Int, lensCenterU: Float, k1: Float, k2: Float, aspectHOverW: Float) {
        val p = shaders.distortion
        GLES30.glUseProgram(p.id)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, eyeTexture)
        GLES30.glUniform1i(p.uTex, 0)
        GLES30.glUniform2f(p.uLensCenter, lensCenterU, 0.5f)
        GLES30.glUniform2f(p.uK, k1, k2)
        GLES30.glUniform1f(p.uAspect, aspectHOverW)
        fullQuad.position(0)
        GLES30.glEnableVertexAttribArray(p.aPos)
        GLES30.glVertexAttribPointer(p.aPos, 2, GLES30.GL_FLOAT, false, 8, fullQuad)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(p.aPos)
    }

    /** Draws a full-viewport textured quad (used by the texture copier). */
    fun fullscreenTexture(texture: Int, oes: Boolean, texMatrix: FloatArray, flipY: Boolean) {
        val p = if (oes) shaders.oes else shaders.tex
        GLES30.glUseProgram(p.id)
        GLES30.glUniformMatrix4fv(p.uMvp, 1, false, identity, 0)
        GLES30.glUniformMatrix4fv(p.uTexMatrix, 1, false, texMatrix, 0)
        GLES30.glUniform4f(p.uTint, 1f, 1f, 1f, 1f)
        GLES30.glUniform2f(p.uCorner, 0f, 0f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(if (oes) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES30.GL_TEXTURE_2D, texture)
        GLES30.glUniform1i(p.uTex, 0)
        buf.clear()
        val v0 = if (flipY) 1f else 0f; val v1 = if (flipY) 0f else 1f
        buf.put(floatArrayOf(-1f, -1f, 0f, 0f, v0, 1f, -1f, 0f, 1f, v0, -1f, 1f, 0f, 0f, v1, 1f, 1f, 0f, 1f, v1))
        bindPosUv(p.aPos, p.aUv)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        unbind(p.aPos, p.aUv)
    }

    private fun drawColor(mode: Int, count: Int, color: FloatArray, mvp: FloatArray, pointSize: Float = 1f, round: Boolean = false) {
        val p = shaders.color
        GLES30.glUseProgram(p.id)
        GLES30.glUniformMatrix4fv(p.uMvp, 1, false, mvp, 0)
        GLES30.glUniform4fv(p.uColor, 1, color, 0)
        GLES30.glUniform1f(p.uPointSize, pointSize)
        GLES30.glUniform1f(p.uRound, if (round) 1f else 0f)
        buf.position(0)
        GLES30.glEnableVertexAttribArray(p.aPos)
        GLES30.glVertexAttribPointer(p.aPos, 3, GLES30.GL_FLOAT, false, 12, buf)
        GLES30.glDrawArrays(mode, 0, count)
        GLES30.glDisableVertexAttribArray(p.aPos)
    }

    private fun bindPosUv(aPos: Int, aUv: Int) {
        buf.position(0)
        GLES30.glEnableVertexAttribArray(aPos)
        GLES30.glVertexAttribPointer(aPos, 3, GLES30.GL_FLOAT, false, 20, buf)
        buf.position(3)
        GLES30.glEnableVertexAttribArray(aUv)
        GLES30.glVertexAttribPointer(aUv, 2, GLES30.GL_FLOAT, false, 20, buf)
        buf.position(0)
    }

    private fun unbind(aPos: Int, aUv: Int) {
        GLES30.glDisableVertexAttribArray(aPos)
        GLES30.glDisableVertexAttribArray(aUv)
    }

    companion object {
        val WHITE = floatArrayOf(1f, 1f, 1f, 1f)
        fun rgba(c: Long): FloatArray = floatArrayOf(
            ((c shr 24) and 0xFF) / 255f, ((c shr 16) and 0xFF) / 255f, ((c shr 8) and 0xFF) / 255f, (c and 0xFF) / 255f)
    }
}
