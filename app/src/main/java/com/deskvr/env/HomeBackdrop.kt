package com.deskvr.env

import android.content.Context
import android.opengl.GLES30
import android.util.Log
import com.deskvr.gl.GlUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Home's own background (assets/env/home_backdrop.glsl): soft sheets of light all around you, instead of
 * your room. Painted once into a small cube map, so standing in Home costs one texture read a pixel, and it
 * stays still, so nothing is redrawn because of it. GL thread.
 */
class HomeBackdrop(private val context: Context) {
    private var cube = 0
    private var prog = 0
    private var failed = false
    private val quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }

    val ready: Boolean get() = cube != 0

    /** Paints it the first time it is wanted. Leaves the default framebuffer bound: call before the eyes are drawn. */
    fun prepare() {
        if (cube != 0 || failed) return
        try {
            val t0 = android.os.SystemClock.uptimeMillis()
            prog = GlUtil.program(EnvironmentRenderer.DRAW_VS, DRAW_FS)
            cube = bake()
            GlUtil.checkError("home backdrop")
            Log.i(TAG, "Home backdrop painted in ${android.os.SystemClock.uptimeMillis() - t0} ms")
        } catch (e: Exception) {
            // Home then stands in your darkened room, as it does with the background off.
            Log.e(TAG, "Home backdrop could not be painted", e)
            failed = true
        }
    }

    private fun bake(): Int {
        fun asset(name: String) = context.assets.open("env/$name").bufferedReader().use { it.readText() }
        val p = GlUtil.program(EnvironmentRenderer.BAKE_VS, "#version 300 es\nprecision highp float;\nprecision highp int;\n" +
            asset("env_common.glsl") + "\n" + asset("home_backdrop.glsl") +
            "\nin vec3 vDir;\nout vec4 o;\nvoid main() { o = vec4(clamp(environment(normalize(vDir)), 0.0, 1.0), 1.0); }\n")
        val tex = GlUtil.genTexture()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, tex)
        // Ten bits a colour: in eight, gradients this dark and this wide show as bands.
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_CUBE_MAP, 1, GLES30.GL_RGB10_A2, SIZE, SIZE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        for (wrap in intArrayOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_TEXTURE_WRAP_R))
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, wrap, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, 0)
        val fbo = IntArray(1).also { GLES30.glGenFramebuffers(1, it, 0) }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo[0])
        GLES30.glViewport(0, 0, SIZE, SIZE)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUseProgram(p)
        EnvironmentRenderer.FACES.forEachIndexed { face, b ->
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, tex, 0)
            GLES30.glUniform3f(GLES30.glGetUniformLocation(p, "uM"), b[0], b[1], b[2])
            GLES30.glUniform3f(GLES30.glGetUniformLocation(p, "uS"), b[3], b[4], b[5])
            GLES30.glUniform3f(GLES30.glGetUniformLocation(p, "uT"), b[6], b[7], b[8])
            fill(p)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glDeleteFramebuffers(1, fbo, 0)
        GLES30.glDeleteProgram(p)
        GLES30.glEnable(GLES30.GL_BLEND)
        return tex
    }

    /** Over the whole eye view, [alpha] 0..1, turned so its best side is where Home faces ([yaw]). No depth is written. */
    fun draw(invViewProj: FloatArray, yaw: Float, alpha: Float) {
        if (cube == 0 || alpha <= 0.003f) return
        GLES30.glUseProgram(prog)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(prog, "uInvViewProj"), 1, false, invViewProj, 0)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(prog, "uTurn"), kotlin.math.cos(yaw), kotlin.math.sin(yaw), alpha)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, cube)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(prog, "uCube"), 0)
        fill(prog)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, 0)
    }

    private fun fill(p: Int) {
        val pos = GLES30.glGetAttribLocation(p, "aPos")
        quad.position(0)
        GLES30.glEnableVertexAttribArray(pos)
        GLES30.glVertexAttribPointer(pos, 2, GLES30.GL_FLOAT, false, 8, quad)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(pos)
    }

    /** The GL context was lost: every handle is invalid. */
    fun onContextLost() { cube = 0; prog = 0; failed = false }

    companion object {
        private const val TAG = "DeskVR-Home"
        /** Everything in it is soft, so a small cube map is enough (about 6 MB). */
        private const val SIZE = 512
        private const val DRAW_FS = """#version 300 es
precision highp float;
in vec3 vDir;
in vec3 vNear;
uniform samplerCube uCube;
uniform vec3 uTurn;   // cos and sin of Home's heading, and how much of the background shows
out vec4 o;
void main() {
    vec3 d = normalize(vDir);
    d = vec3(d.x * uTurn.x - d.z * uTurn.y, d.y, d.x * uTurn.y + d.z * uTurn.x);
    float n = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453);
    o = vec4(texture(uCube, d).rgb + (n - 0.5) / 255.0, uTurn.z);
}"""
    }
}
