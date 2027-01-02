package com.deskvr.gl

import android.opengl.GLES30
import android.opengl.Matrix
import com.deskvr.core.render.SolidPart
import com.deskvr.core.render.SolidPrims
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer

/**
 * Draws small solid models (core [SolidPart]): the third-person avatar and the floating camera. Same
 * material family as the animated hands (HandMeshRenderer): soft top light, a bright rim, a thin darker
 * silhouette edge, with a colour and opacity per part, and an optional fade below a height (the avatar's
 * chest fades out instead of ending in a cut).
 *
 * Each part lays its own depth first, then colour where its nearest surface is, so a see-through model
 * reads as one surface. Leaves depth test as it found it (on). GL thread only.
 */
class SolidMeshRenderer {
    private val program = GlUtil.program(VS, FS)
    private val aPos = GLES30.glGetAttribLocation(program, "aPos")
    private val aNormal = GLES30.glGetAttribLocation(program, "aNormal")
    private val uVp = GLES30.glGetUniformLocation(program, "uVp")
    private val uEye = GLES30.glGetUniformLocation(program, "uEye")
    private val uColor = GLES30.glGetUniformLocation(program, "uColor")
    private val uFadeY = GLES30.glGetUniformLocation(program, "uFadeY")
    private val uGloss = GLES30.glGetUniformLocation(program, "uGloss")
    private val uColorOnly = GLES30.glGetUniformLocation(program, "uColorOnly")

    private class Buffers(val vbo: Int, val ibo: Int) { var indexCount = 0; var fb: FloatBuffer? = null }
    private val buffers = HashMap<SolidPart, Buffers>()

    private val inv = FloatArray(16)
    private val tmp = FloatArray(4)
    private val far = floatArrayOf(0f, 0f, 1f, 0f)

    /**
     * Draws [part] with [rgba] (alpha = opacity). [fadeY]: fragments below this world height fade out over
     * 15 cm (use a very low value for none). [gloss] 0..1: a sharper highlight (the goggles' visor).
     */
    fun draw(part: SolidPart, viewProj: FloatArray, rgba: FloatArray, fadeY: Float = -1e4f, gloss: Float = 0f) {
        if (part.indices.isEmpty() || part.w < part.vertices.size) return
        Matrix.invertM(inv, 0, viewProj, 0)
        Matrix.multiplyMV(tmp, 0, inv, 0, far, 0)
        val ew = if (kotlin.math.abs(tmp[3]) > 1e-9f) tmp[3] else 1f
        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(uVp, 1, false, viewProj, 0)
        GLES30.glUniform3f(uEye, tmp[0] / ew, tmp[1] / ew, tmp[2] / ew)
        GLES30.glUniform4f(uColor, rgba[0], rgba[1], rgba[2], rgba[3])
        GLES30.glUniform1f(uFadeY, fadeY)
        GLES30.glUniform1f(uGloss, gloss)
        val b = upload(part)
        val stride = SolidPrims.FLOATS_PER_VERTEX * 4
        GLES30.glEnableVertexAttribArray(aPos)
        GLES30.glEnableVertexAttribArray(aNormal)
        GLES30.glVertexAttribPointer(aPos, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glVertexAttribPointer(aNormal, 3, GLES30.GL_FLOAT, false, stride, 12)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(true)
        GLES30.glColorMask(false, false, false, false)
        GLES30.glDepthFunc(GLES30.GL_LESS)
        GLES30.glUniform1f(uColorOnly, 0f)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, b.indexCount, GLES30.GL_UNSIGNED_SHORT, 0)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDepthMask(false)
        GLES30.glUniform1f(uColorOnly, 1f)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, b.indexCount, GLES30.GL_UNSIGNED_SHORT, 0)
        GLES30.glDepthMask(true)
        GLES30.glDisableVertexAttribArray(aPos)
        GLES30.glDisableVertexAttribArray(aNormal)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    private fun upload(part: SolidPart): Buffers {
        val b = buffers.getOrPut(part) {
            val ids = IntArray(2).also { GLES30.glGenBuffers(2, it, 0) }
            Buffers(ids[0], ids[1])
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, b.vbo)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, b.ibo)
        val n = part.vertices.size
        val fb = b.fb ?: ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().also { b.fb = it }
        fb.clear(); fb.put(part.vertices, 0, n); fb.position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, n * 4, fb, GLES30.GL_STREAM_DRAW)
        if (b.indexCount == 0) {
            val ib: ShortBuffer = ByteBuffer.allocateDirect(part.indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
            ib.put(part.indices).position(0)
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, part.indices.size * 2, ib, GLES30.GL_STATIC_DRAW)
            b.indexCount = part.indices.size
        }
        return b
    }

    fun release() {
        for (b in buffers.values) GLES30.glDeleteBuffers(2, intArrayOf(b.vbo, b.ibo), 0)
        buffers.clear()
        GLES30.glDeleteProgram(program)
    }

    companion object {
        private const val VS = """#version 300 es
in vec3 aPos;
in vec3 aNormal;
uniform mat4 uVp;
out vec3 vWorld;
out vec3 vNormal;
void main() {
    vWorld = aPos;
    vNormal = aNormal;
    gl_Position = uVp * vec4(aPos, 1.0);
}"""

        private const val FS = """#version 300 es
precision highp float;
in vec3 vWorld;
in vec3 vNormal;
uniform vec3 uEye;
uniform vec4 uColor;
uniform float uFadeY;
uniform float uGloss;
uniform float uColorOnly;
out vec4 fragColor;
void main() {
    float fade = smoothstep(uFadeY - 0.15, uFadeY, vWorld.y);
    if (uColorOnly < 0.5) { if (fade < 0.02) discard; fragColor = vec4(0.0); return; }
    vec3 n = normalize(vNormal);
    vec3 v = normalize(uEye - vWorld);
    float ndv = abs(dot(n, v));
    float fres = pow(1.0 - ndv, 2.0);
    vec3 l = normalize(vec3(0.25, 0.85, 0.45));
    float diff = 0.7 + 0.3 * max(dot(n, l), 0.0);
    vec3 col = uColor.rgb * diff;
    col = mix(col, vec3(0.97, 0.98, 1.0), 0.35 * fres);
    // Visor shine: a sharp highlight from the same light.
    float spec = pow(max(dot(reflect(-l, n), v), 0.0), 40.0) * uGloss;
    col += vec3(spec);
    float edge = smoothstep(0.70, 0.96, 1.0 - ndv);
    col = mix(col, vec3(0.22, 0.25, 0.32), 0.7 * edge);
    float a = mix(uColor.a, min(1.0, uColor.a + 0.3), fres);
    fragColor = vec4(col, a * fade);
}"""
    }
}
