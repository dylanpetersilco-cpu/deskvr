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
    private var drawFloor = -1
    private var drawTime = -1
    private var drawWave = -1
    private var drawWaveMode = -1
    private var drawWaveTint = -1
    private var drawJarvis = -1
    /**
     * Jarvis's state for the Jarvis place's live layer, set once a frame: loudness 0..1 (the microphone while it
     * listens, or a voice-like pulse while it talks), talking 0/1, listening 0/1.
     */
    val jarvis = FloatArray(3)
    /** The wave between your room and the place (see core RoomFade): set once a frame by [setWave]. */
    private val wave = FloatArray(4)
    private var waveActive = false
    private var wavePlaceInside = true
    /** Place the draw program was built for (each place may add its own live, moving layer). */
    private var drawEnv: Environment? = null
    private val particles = EnvParticles()
    private val startMs = android.os.SystemClock.uptimeMillis()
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
            ensureDrawProgram(env)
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

    /**
     * The wave of light between your room and the place, for this frame. [ox],[oy],[oz] = where it starts (the
     * way you were facing, world, unit length); [front] = RoomFade.front 0..1; [placeInside] = the place is
     * behind the front (coming in) rather than ahead of it (going away). While [active], [draw] draws only the
     * place's part, with the glowing front, OVER whatever was drawn before it (your room's camera picture).
     */
    fun setWave(active: Boolean, ox: Float, oy: Float, oz: Float, front: Float, placeInside: Boolean) {
        waveActive = active
        wave[0] = ox; wave[1] = oy; wave[2] = oz
        // The front's angle from where it started: from just behind it (nothing yet) to past the back of your
        // head, with room for its ragged edge at both ends. Raised to a power so the opening straight ahead of
        // you (the part you actually see) takes about half the time, and the rest sweeps round behind you faster.
        wave[3] = -0.3f + Math.pow(front.toDouble(), 1.3).toFloat() * (Math.PI.toFloat() + 0.9f)
        wavePlaceInside = placeInside
    }

    /**
     * Draws the place over the whole eye view (no depth written), then its floating particles.
     * [viewProj] = the eye's view-projection (with head position), [invViewProj] its inverse.
     */
    fun draw(invViewProj: FloatArray, viewProj: FloatArray) {
        val env = baked
        if (!ready || drawProg == 0 || env == null) return
        // Seconds for the moving parts; wrapped every 20 minutes so float precision never runs out (every
        // loop in the shaders and particles is short, so the wrap is one jump, once in a long while).
        val t = ((android.os.SystemClock.uptimeMillis() - startMs) % 1_200_000L) / 1000f
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        if (waveActive) {
            // Premultiplied: the place (and the front's glow) over your room.
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        } else GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUseProgram(drawProg)
        GLES30.glUniformMatrix4fv(drawInv, 1, false, invViewProj, 0)
        GLES30.glUniform4f(drawWave, wave[0], wave[1], wave[2], wave[3])
        GLES30.glUniform2f(drawWaveMode, if (waveActive) 1f else 0f, if (wavePlaceInside) 1f else 0f)
        val tint = waveTint(env)
        GLES30.glUniform3f(drawWaveTint, tint[0], tint[1], tint[2])
        GLES30.glUniform3f(drawFloor, if (env.hasFloor) 1f else 0f, if (env.hasFloor) env.floorY else 0f, env.floorRadius)
        GLES30.glUniform1f(drawTime, t)
        if (drawJarvis >= 0) GLES30.glUniform3f(drawJarvis, jarvis[0], jarvis[1], jarvis[2])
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
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        particles.draw(env, viewProj, invViewProj, t, if (waveActive) wave else null, wavePlaceInside)
    }

    /** Frees the GPU memory (about 32 MB for the cube map and its mipmaps). */
    fun release() {
        if (cube != 0) GlUtil.deleteTexture(cube)
        if (earthTex != 0) GlUtil.deleteTexture(earthTex)
        if (fbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        if (bakeProg != 0) GLES30.glDeleteProgram(bakeProg)
        cube = 0; earthTex = 0; fbo = 0; bakeProg = 0
        baked = null; ready = false
        particles.release()
    }

    /** The GL context was lost (VR paused): every handle is invalid, forget them without deleting. */
    fun onContextLost() {
        cube = 0; earthTex = 0; fbo = 0; bakeProg = 0; drawProg = 0; drawEnv = null
        baked = null; ready = false
        particles.onContextLost()
    }

    private fun ensureDrawProgram(env: Environment) {
        if (drawProg != 0 && drawEnv == env) return
        if (drawProg != 0) GLES30.glDeleteProgram(drawProg)
        drawProg = 0
        drawProg = try {
            GlUtil.program(DRAW_VS, drawFragment(env))
        } catch (e: Exception) {
            // A live layer that won't compile on this GPU must not cost the whole place: draw it still.
            Log.e(TAG, "Live layer for $env failed, drawing it without movement", e)
            GlUtil.program(DRAW_VS, drawFragment(env, live = false))
        }
        drawEnv = env
        drawPos = GLES30.glGetAttribLocation(drawProg, "aPos")
        drawInv = GLES30.glGetUniformLocation(drawProg, "uInvViewProj")
        drawCube = GLES30.glGetUniformLocation(drawProg, "uCube")
        drawFloor = GLES30.glGetUniformLocation(drawProg, "uFloor")
        drawTime = GLES30.glGetUniformLocation(drawProg, "uTime")
        drawWave = GLES30.glGetUniformLocation(drawProg, "uWave")
        drawWaveMode = GLES30.glGetUniformLocation(drawProg, "uWaveMode")
        drawWaveTint = GLES30.glGetUniformLocation(drawProg, "uWaveTint")
        drawJarvis = GLES30.glGetUniformLocation(drawProg, "uJarvis")   // -1 except in the Jarvis place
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

    /** The place's live layer (env_<name>_live.glsl), or a pass-through when it has none. */
    private fun liveSource(env: Environment): String = try {
        asset("env_${env.name.lowercase()}_live.glsl")
    } catch (e: java.io.IOException) {
        PASS_LIVE
    }

    private fun drawFragment(env: Environment, live: Boolean = true): String = buildString {
        append("#version 300 es\nprecision highp float;\nprecision highp int;\n")
        append(asset("env_common.glsl")).append('\n')
        append(if (live) liveSource(env) else PASS_LIVE).append('\n')
        append(DRAW_FS_MAIN)
    }

    private fun bakeFragment(env: Environment): String = buildString {
        append("#version 300 es\nprecision highp float;\nprecision highp int;\n")
        // Parts a place draws live (moving) are left out of the bake: see env_*_live.glsl.
        append("#define DESKVR_BAKED 1\n")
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
        /** Colour of the wave's glowing front: each place's own light. */
        fun waveTint(env: Environment): FloatArray = when (env) {
            Environment.MOUNTAIN -> floatArrayOf(1f, 0.82f, 0.6f)
            Environment.SPACE -> floatArrayOf(0.5f, 0.75f, 1f)
            Environment.CINEMA -> floatArrayOf(1f, 0.78f, 0.5f)
            Environment.AURORA -> floatArrayOf(0.3f, 1f, 0.6f)
            Environment.OCEAN -> floatArrayOf(0.3f, 0.85f, 1f)
            Environment.NEON -> floatArrayOf(1f, 0.3f, 0.85f)
            Environment.BLACK_HOLE -> floatArrayOf(1f, 0.6f, 0.25f)
            Environment.ALIEN -> floatArrayOf(0.4f, 1f, 0.9f)
            Environment.VOLCANO -> floatArrayOf(1f, 0.45f, 0.1f)
            Environment.STORM -> floatArrayOf(0.7f, 0.8f, 1f)
            Environment.WARP -> floatArrayOf(0.55f, 0.7f, 1f)
            Environment.CRYSTAL -> floatArrayOf(0.55f, 0.5f, 1f)
            Environment.BLOSSOM -> floatArrayOf(1f, 0.7f, 0.8f)
            Environment.JARVIS -> floatArrayOf(0.3f, 0.8f, 1f)
            Environment.ROOM -> floatArrayOf(1f, 1f, 1f)
        }

        private const val PASS_LIVE = "vec3 live(vec3 col, vec3 d, vec3 eye, float t) { return col; }\n"

        /** Per face: major axis, direction of +s, direction of +t (OpenGL cube map convention). */
        internal val FACES = arrayOf(
            floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, -1f, 0f),
            floatArrayOf(-1f, 0f, 0f, 0f, 0f, 1f, 0f, -1f, 0f),
            floatArrayOf(0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f),
            floatArrayOf(0f, -1f, 0f, 1f, 0f, 0f, 0f, 0f, -1f),
            floatArrayOf(0f, 0f, 1f, 1f, 0f, 0f, 0f, -1f, 0f),
            floatArrayOf(0f, 0f, -1f, -1f, 0f, 0f, 0f, -1f, 0f),
        )

        internal const val BAKE_VS = """#version 300 es
in vec2 aPos;
uniform vec3 uM;
uniform vec3 uS;
uniform vec3 uT;
out vec3 vDir;
void main() {
    vDir = uM + aPos.x * uS + aPos.y * uT;
    gl_Position = vec4(aPos, 0.0, 1.0);
}"""

        internal const val DRAW_VS = """#version 300 es
in vec2 aPos;
uniform mat4 uInvViewProj;
out vec3 vDir;
out vec3 vNear;
void main() {
    vec4 far = uInvViewProj * vec4(aPos, 1.0, 1.0);
    vec4 near = uInvViewProj * vec4(aPos, -1.0, 1.0);
    vNear = near.xyz / near.w;
    vDir = far.xyz / far.w - vNear;
    gl_Position = vec4(aPos, 0.999, 1.0);
}"""

        /**
         * After the place's own live() layer. The ground (uFloor: has ground, its height, its reach) is looked
         * up where this eye's ray really meets it, so it has depth in stereo and shifts as you lean or walk; the
         * cube map was baked from the start position (0,0,0), so the lookup direction is just the hit point.
         */
        private const val DRAW_FS_MAIN = """
in vec3 vDir;
in vec3 vNear;
uniform samplerCube uCube;
uniform vec3 uFloor;
uniform float uTime;
uniform vec4 uWave;       // where the wave started (xyz), the front's angle from there (w, radians)
uniform vec2 uWaveMode;   // x: a wave is under way; y: the place is behind the front (coming in)
uniform vec3 uWaveTint;
out vec4 o;
void main() {
    vec3 d = normalize(vDir);
    // The whole place, ground included, is looked up by direction only (19 Dec, Dylan chose "ground stays
    // still"): the ground used to be met at this eye's real position, and the few centimetres the camera
    // tracking wobbles made it slide and stretch against the still sky, so places "bent" as he moved.
    vec3 c = texture(uCube, d).rgb;
    c = live(c, d, vec3(0.0), uTime);
    // A touch of dither so the dark cinema and space don't band.
    float n = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453);
    c = clamp(c, 0.0, 1.0) + (n - 0.5) / 255.0;
    if (uWaveMode.x < 0.5) { o = vec4(c, 1.0); return; }
    // The wave: a ragged, glowing front sweeping out from where you were looking and closing behind you.
    float ang = acos(clamp(dot(d, uWave.xyz), -1.0, 1.0));
    float rag = snoise(d * 2.3 + vec3(0.0, uTime * 0.5, 0.0)) * 0.22 + snoise(d * 7.0 - vec3(uTime * 0.9)) * 0.06;
    float e = ang + rag - uWave.w;              // < 0: the front has passed here
    float passed = 1.0 - smoothstep(-0.12, 0.03, e);
    bool placeIn = uWaveMode.y > 0.5;
    float a = placeIn ? passed : 1.0 - passed;  // how much of the place shows here
    // Just behind the front, the new world arrives bright and settles; just ahead of it, the old one dims.
    float fresh = exp(-max(-e, 0.0) * 4.0) * passed;
    float before = smoothstep(0.0, 0.08, e) * exp(-max(e, 0.0) * 2.5) * 0.45;
    if (placeIn) c *= 1.0 + 0.9 * fresh;
    else c *= 1.0 - before;
    float rim = exp(-e * e / 0.004);
    float sparkle = 0.6 + 0.8 * max(snoise(d * 38.0 + vec3(uTime * 3.0)), 0.0);
    vec3 glow = uWaveTint * rim * sparkle * 0.9 + vec3(1.0) * pow(rim, 6.0) * 0.35;
    // Premultiplied over your room: where the room shows it is dimmed ahead of the front, never covered.
    float dim = placeIn ? before : 0.0;
    o = vec4(c * a + glow, clamp(a + (1.0 - a) * dim, 0.0, 1.0));
}"""
    }
}
