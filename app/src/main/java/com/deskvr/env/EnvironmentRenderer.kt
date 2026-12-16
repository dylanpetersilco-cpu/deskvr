package com.deskvr.env

import android.content.Context
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Log
import com.deskvr.core.env.Environment
import com.deskvr.gl.GlUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Draws the virtual places (core.env.Environment) behind your screens.
 *
 * Each place is a procedural GLSL program (assets/env/env_*.glsl). Running it for every pixel of both eyes,
 * 90-120 times a second, would cost far too much on a phone, so it is BAKED once into a cube map when the
 * place is chosen, a strip at a time over about a second (no frame is held up), and then drawn with a
 * single texture lookup per pixel: cheaper than the camera passthrough it replaces.
 *
 * GL thread only.
 */
class EnvironmentRenderer(private val context: Context) {
    /** Place in the cube map now (ready or being baked), or null. */
    var baked: Environment? = null
        private set
    /** True when [baked] is complete and can be drawn. */
    var ready = false
        private set

    private var cube = 0
    private var fbo = 0
    private var drawProg = 0
    private var drawPos = -1
    private var drawInv = -1
    private var drawCube = -1
    private var bakeProg = 0
    private var bakePos = -1
    private var uM = -1; private var uS = -1; private var uT = -1
    private var earthTex = 0
    private var face = 0
    private var row = 0
    private var bakeStartMs = 0L
    private val quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }

    /** Starts baking [env] (no-op if it is already baked or baking). ROOM frees the cube map. */
    fun prepare(env: Environment) {
        if (!env.isVirtual) { release(); return }
        if (baked == env) return
        try {
            ensureDrawProgram()
            if (cube == 0) allocCube()
            if (fbo == 0) fbo = IntArray(1).also { GLES30.glGenFramebuffers(1, it, 0) }[0]
            if (bakeProg != 0) GLES30.glDeleteProgram(bakeProg)
            bakeProg = GlUtil.program(BAKE_VS, bakeFragment(env))
            bakePos = GLES30.glGetAttribLocation(bakeProg, "aPos")
            uM = GLES30.glGetUniformLocation(bakeProg, "uM")
            uS = GLES30.glGetUniformLocation(bakeProg, "uS")
            uT = GLES30.glGetUniformLocation(bakeProg, "uT")
            if (env == Environment.SPACE) loadEarth()
            baked = env; ready = false; face = 0; row = 0
            bakeStartMs = android.os.SystemClock.uptimeMillis()
            Log.i(TAG, "Baking $env into a ${SIZE}x$SIZE cube map")
        } catch (e: Exception) {
            Log.e(TAG, "Environment $env could not be prepared", e)
            baked = null; ready = false
        }
    }

    /**
     * Bakes the next strip, if a bake is running. Call once per frame BEFORE the eyes are drawn; it leaves
     * the default framebuffer bound. Returns true when the bake has just finished.
     */
    fun bakeStep(): Boolean {
        if (ready || baked == null || bakeProg == 0) return false
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glViewport(0, 0, SIZE, SIZE)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_SCISSOR_TEST)
        GLES30.glUseProgram(bakeProg)
        if (earthTex != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, earthTex)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(bakeProg, "uEarthDay"), 0)
        }
        var strips = STRIPS_PER_FRAME
        while (strips-- > 0 && face < 6) {
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, cube, 0)
            val b = FACES[face]
            GLES30.glUniform3f(uM, b[0], b[1], b[2])
            GLES30.glUniform3f(uS, b[3], b[4], b[5])
            GLES30.glUniform3f(uT, b[6], b[7], b[8])
            GLES30.glScissor(0, row, SIZE, STRIP)
            quad.position(0)
            GLES30.glEnableVertexAttribArray(bakePos)
            GLES30.glVertexAttribPointer(bakePos, 2, GLES30.GL_FLOAT, false, 8, quad)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            GLES30.glDisableVertexAttribArray(bakePos)
            row += STRIP
            if (row >= SIZE) { row = 0; face++ }
        }
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glEnable(GLES30.GL_BLEND)
        if (face < 6) return false
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, cube)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_CUBE_MAP)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, 0)
        // The bake programs and the Earth picture are only needed while baking.
        GLES30.glDeleteProgram(bakeProg); bakeProg = 0
        GlUtil.deleteTexture(earthTex); earthTex = 0
        ready = true
        GlUtil.checkError("environment bake")
        Log.i(TAG, "Baked $baked in ${android.os.SystemClock.uptimeMillis() - bakeStartMs} ms")
        return true
    }

    /** Draws the place over the whole eye view (no depth written). [invViewProj] = inverse of the eye's view-projection. */
    fun draw(invViewProj: FloatArray) {
        if (!ready || drawProg == 0) return
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUseProgram(drawProg)
        GLES30.glUniformMatrix4fv(drawInv, 1, false, invViewProj, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, cube)
        GLES30.glUniform1i(drawCube, 0)
        quad.position(0)
        GLES30.glEnableVertexAttribArray(drawPos)
        GLES30.glVertexAttribPointer(drawPos, 2, GLES30.GL_FLOAT, false, 8, quad)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(drawPos)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, 0)
        GLES30.glEnable(GLES30.GL_BLEND)
    }

    /** Frees the GPU memory (about 32 MB for the cube map and its mipmaps). */
    fun release() {
        if (cube != 0) GlUtil.deleteTexture(cube)
        if (earthTex != 0) GlUtil.deleteTexture(earthTex)
        if (fbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        if (bakeProg != 0) GLES30.glDeleteProgram(bakeProg)
        cube = 0; earthTex = 0; fbo = 0; bakeProg = 0
        baked = null; ready = false
    }

    /** The GL context was lost (VR paused): every handle is invalid, forget them without deleting. */
    fun onContextLost() {
        cube = 0; earthTex = 0; fbo = 0; bakeProg = 0; drawProg = 0
        baked = null; ready = false
    }

    private fun ensureDrawProgram() {
        if (drawProg != 0) return
        drawProg = GlUtil.program(DRAW_VS, DRAW_FS)
        drawPos = GLES30.glGetAttribLocation(drawProg, "aPos")
        drawInv = GLES30.glGetUniformLocation(drawProg, "uInvViewProj")
        drawCube = GLES30.glGetUniformLocation(drawProg, "uCube")
    }

    private fun allocCube() {
        cube = GlUtil.genTexture()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, cube)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_CUBE_MAP, GlUtil.mipLevels(SIZE, SIZE), GLES30.GL_RGBA8, SIZE, SIZE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, 0)
    }

    private fun loadEarth() {
        if (earthTex != 0) return
        val bmp = context.assets.open("env/earth_day.jpg").use { BitmapFactory.decodeStream(it) }
            ?: throw IllegalStateException("earth picture unreadable")
        earthTex = GlUtil.genTexture()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, earthTex)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
        bmp.recycle()
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    private fun asset(name: String) = context.assets.open("env/$name").bufferedReader().use { it.readText() }

    private fun bakeFragment(env: Environment): String = buildString {
        append("#version 300 es\nprecision highp float;\nprecision highp int;\n")
        append("uniform sampler2D uEarthDay;\n")
        append(asset("env_common.glsl")).append('\n')
        append(asset("env_${env.name.lowercase()}.glsl")).append('\n')
        append("in vec3 vDir;\nout vec4 o;\n")
        append("void main() { o = vec4(clamp(environment(normalize(vDir)), 0.0, 1.0), 1.0); }\n")
    }

    companion object {
        private const val TAG = "DeskVR-Env"
        /** Cube face size: 1024 = ~11 pixels per degree, about what the S23 shows per eye (~13). */
        const val SIZE = 1024
        private const val STRIP = 64
        private const val STRIPS_PER_FRAME = 1

        /** Per face: major axis, direction of +s, direction of +t (OpenGL cube map convention). */
        private val FACES = arrayOf(
            floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, -1f, 0f),
            floatArrayOf(-1f, 0f, 0f, 0f, 0f, 1f, 0f, -1f, 0f),
            floatArrayOf(0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f),
            floatArrayOf(0f, -1f, 0f, 1f, 0f, 0f, 0f, 0f, -1f),
            floatArrayOf(0f, 0f, 1f, 1f, 0f, 0f, 0f, -1f, 0f),
            floatArrayOf(0f, 0f, -1f, -1f, 0f, 0f, 0f, -1f, 0f),
        )

        private const val BAKE_VS = """#version 300 es
in vec2 aPos;
uniform vec3 uM;
uniform vec3 uS;
uniform vec3 uT;
out vec3 vDir;
void main() {
    vDir = uM + aPos.x * uS + aPos.y * uT;
    gl_Position = vec4(aPos, 0.0, 1.0);
}"""

        private const val DRAW_VS = """#version 300 es
in vec2 aPos;
uniform mat4 uInvViewProj;
out vec3 vDir;
void main() {
    vec4 far = uInvViewProj * vec4(aPos, 1.0, 1.0);
    vec4 near = uInvViewProj * vec4(aPos, -1.0, 1.0);
    vDir = far.xyz / far.w - near.xyz / near.w;
    gl_Position = vec4(aPos, 0.999, 1.0);
}"""

        private const val DRAW_FS = """#version 300 es
precision mediump float;
in vec3 vDir;
uniform samplerCube uCube;
out vec4 o;
void main() {
    vec3 c = texture(uCube, normalize(vDir)).rgb;
    // A touch of dither so the dark cinema and space don't band.
    float n = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453);
    o = vec4(c + (n - 0.5) / 255.0, 1.0);
}"""
    }
}
