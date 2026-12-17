package com.deskvr.gl

import android.opengl.GLES30
import android.opengl.Matrix
import com.deskvr.core.hand.HandMesh
import com.deskvr.core.math.Vec3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer

/**
 * Draws the animated hand (core [HandMesh]): a pale, slightly see-through hand with a soft bright rim and a
 * thin darker edge so it reads on white pages and dark places alike, fading out at the wrist, with the thumb
 * and index tips glowing as they pinch (DECISIONS 123, the look Dylan picked on 17 Dec).
 *
 * Called with the depth test off for everything else, so it is always in front of every screen and panel.
 * It clears depth, lays the hand's own depth first and then draws colour only where the nearest surface is,
 * so the overlapping knuckles and bones read as one smooth surface instead of stacked see-through layers.
 * Create and use on the GL thread.
 */
class HandMeshRenderer {
    private val program = GlUtil.program(VS, FS)
    private val aPos = GLES30.glGetAttribLocation(program, "aPos")
    private val aNormal = GLES30.glGetAttribLocation(program, "aNormal")
    private val uVp = GLES30.glGetUniformLocation(program, "uVp")
    private val uEye = GLES30.glGetUniformLocation(program, "uEye")
    private val uWrist = GLES30.glGetUniformLocation(program, "uWrist")
    private val uAxis = GLES30.glGetUniformLocation(program, "uAxis")
    private val uTipA = GLES30.glGetUniformLocation(program, "uTipA")
    private val uTipB = GLES30.glGetUniformLocation(program, "uTipB")
    private val uPinch = GLES30.glGetUniformLocation(program, "uPinch")
    private val uHeld = GLES30.glGetUniformLocation(program, "uHeld")
    private val uAlpha = GLES30.glGetUniformLocation(program, "uAlpha")
    private val uColorOnly = GLES30.glGetUniformLocation(program, "uColorOnly")

    private val vbo = IntArray(1).also { GLES30.glGenBuffers(1, it, 0) }[0]
    private val ibo = IntArray(1).also { GLES30.glGenBuffers(1, it, 0) }[0]
    private var vertexBuf: FloatBuffer? = null
    private var indexCount = 0
    private var indexUploaded = false

    private val inv = FloatArray(16)
    private val tmp = FloatArray(4)
    private val far = floatArrayOf(0f, 0f, 1f, 0f)

    /** One hand to draw this eye. [joints] are the same world points the mesh was built from. */
    class Item(val mesh: HandMesh, val joints: Array<Vec3>, val pinch: Float, val held: Boolean, val alpha: Float = 1f)

    /** Draws [items] for the current eye. [viewProj]: the eye's world view-projection. */
    fun draw(items: List<Item>, viewProj: FloatArray) {
        if (items.isEmpty()) return
        // The eye's position: the point the projection sends to infinity, read back from the matrix
        // (works for both eyes and the recording view without passing the view separately).
        Matrix.invertM(inv, 0, viewProj, 0)
        Matrix.multiplyMV(tmp, 0, inv, 0, far, 0)
        val ew = if (kotlin.math.abs(tmp[3]) > 1e-9f) tmp[3] else 1f
        val ex = tmp[0] / ew; val ey = tmp[1] / ew; val ez = tmp[2] / ew

        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(uVp, 1, false, viewProj, 0)
        GLES30.glUniform3f(uEye, ex, ey, ez)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
        val stride = HandMesh.FLOATS_PER_VERTEX * 4
        GLES30.glEnableVertexAttribArray(aPos)
        GLES30.glEnableVertexAttribArray(aNormal)

        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(true)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        for (item in items) {
            upload(item.mesh)
            GLES30.glVertexAttribPointer(aPos, 3, GLES30.GL_FLOAT, false, stride, 0)
            GLES30.glVertexAttribPointer(aNormal, 3, GLES30.GL_FLOAT, false, stride, 12)
            val j = item.joints
            val w = j[0]; val m = j[9]
            val ax = (m - w).normalized()
            GLES30.glUniform3f(uWrist, w.x, w.y, w.z)
            GLES30.glUniform3f(uAxis, ax.x, ax.y, ax.z)
            GLES30.glUniform3f(uTipA, j[4].x, j[4].y, j[4].z)
            GLES30.glUniform3f(uTipB, j[8].x, j[8].y, j[8].z)
            GLES30.glUniform1f(uPinch, item.pinch.coerceIn(0f, 1f))
            GLES30.glUniform1f(uHeld, if (item.held) 1f else 0f)
            GLES30.glUniform1f(uAlpha, item.alpha.coerceIn(0f, 1f))
            // Pass 1: the hand's own depth only. Pass 2: colour where that nearest surface is.
            GLES30.glColorMask(false, false, false, false)
            GLES30.glDepthFunc(GLES30.GL_LESS)
            GLES30.glUniform1f(uColorOnly, 0f)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_SHORT, 0)
            GLES30.glColorMask(true, true, true, true)
            GLES30.glDepthFunc(GLES30.GL_LEQUAL)
            GLES30.glDepthMask(false)
            GLES30.glUniform1f(uColorOnly, 1f)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_SHORT, 0)
            GLES30.glDepthMask(true)
        }
        GLES30.glDisableVertexAttribArray(aPos)
        GLES30.glDisableVertexAttribArray(aNormal)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        // Leave the state as the caller had it: depth test off (everything after is an overlay).
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
    }

    private fun upload(mesh: HandMesh) {
        val n = mesh.vertices.size
        val vb = vertexBuf?.takeIf { it.capacity() >= n }
            ?: ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().also { vertexBuf = it }
        vb.clear(); vb.put(mesh.vertices, 0, n); vb.position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, n * 4, vb, GLES30.GL_STREAM_DRAW)
        if (!indexUploaded) {
            val ib: ShortBuffer = ByteBuffer.allocateDirect(mesh.indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
            ib.put(mesh.indices).position(0)
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, mesh.indices.size * 2, ib, GLES30.GL_STATIC_DRAW)
            indexCount = mesh.indices.size
            indexUploaded = true
        }
    }

    companion object {
        private const val VS = """#version 300 es
in vec3 aPos;
in vec3 aNormal;
uniform mat4 uVp;
out vec3 vWorld;
// Both passes must land on exactly the same depth, or the colour pass loses to the hand's own depth.
invariant gl_Position;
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
uniform vec3 uWrist;
uniform vec3 uAxis;
uniform vec3 uTipA;
uniform vec3 uTipB;
uniform float uPinch;
uniform float uHeld;
uniform float uAlpha;
uniform float uColorOnly;
out vec4 fragColor;
void main() {
    // Fade out along the forearm: solid from the wrist up, gone 4.5 cm behind it.
    float along = dot(vWorld - uWrist, uAxis);
    float fade = smoothstep(-0.045, 0.005, along);
    if (uColorOnly < 0.5) { if (fade < 0.02) discard; fragColor = vec4(0.0); return; }
    vec3 n = normalize(vNormal);
    vec3 v = normalize(uEye - vWorld);
    float ndv = abs(dot(n, v));
    float fres = pow(1.0 - ndv, 2.0);
    // Soft light from above and slightly in front, so fingers and knuckles read as rounded.
    vec3 l = normalize(vec3(0.25, 0.85, 0.45));
    float diff = 0.72 + 0.28 * max(dot(n, l), 0.0);
    vec3 base = mix(vec3(0.72, 0.75, 0.82), vec3(0.55, 0.74, 1.0), 0.45 * uHeld);
    vec3 col = base * diff;
    col = mix(col, vec3(0.97, 0.98, 1.0), 0.4 * fres);
    // A thin darker edge at the silhouette: the pale hand still shows against a white web page.
    float edge = smoothstep(0.70, 0.96, 1.0 - ndv);
    col = mix(col, vec3(0.22, 0.25, 0.32), 0.85 * edge);
    float a = mix(0.62 + 0.15 * uHeld, 0.95, fres);
    // Pinch: thumb and index tips glow as they close.
    float d = min(distance(vWorld, uTipA), distance(vWorld, uTipB));
    float g = uPinch * (1.0 - smoothstep(0.006, 0.026, d));
    col = mix(col, vec3(0.62, 0.84, 1.0), g);
    a = max(a, g * 0.95);
    fragColor = vec4(col, a * fade * uAlpha);
}"""
    }
}
