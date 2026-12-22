package com.deskvr.env

import android.opengl.GLES30
import com.deskvr.core.env.Environment
import com.deskvr.gl.GlUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/**
 * Things floating around you in a virtual place, in real 3D: snow falling on the frozen lake and the
 * mountaintop, bubbles and specks rising in the ocean, sparks over the neon grid, embers orbiting the black
 * hole in its disk, spores on the alien world, dust in the cinema, embers off the lava, rain in the storm, specks
 * rushing past at warp speed, motes in the crystal cave and cherry petals. They give the place depth (each eye sees
 * them from its own spot, and they shift as you lean or walk) and movement, which the baked backdrop can't.
 *
 * All of it is one draw of GL points: positions are made once, and the vertex shader moves them with time and
 * wraps them into a box around your head, so there is no per-frame CPU work. They stay 1.3 m or more away from
 * your eyes, behind the screens you work on, and your hands are drawn over everything as always.
 *
 * GL thread only.
 */
class EnvParticles {
    /**
     * How a place's particles look and move. [vel] metres per second (world), [wobble] metres of sideways
     * sway, [size] metres across, [box] the side of the box around your head they wrap in, [orbit] = circle
     * the black hole in its disk instead of drifting.
     */
    private class Style(
        val count: Int,
        val vel: FloatArray,
        val wobble: Float,
        val size: Float,
        val box: Float,
        val colorA: FloatArray,
        val colorB: FloatArray,
        val brightness: Float,
        val orbit: Boolean = false,
        val bubbles: Boolean = false,
    )

    private fun styleFor(env: Environment): Style? = when (env) {
        Environment.AURORA -> Style(3200, floatArrayOf(0.06f, -0.55f, 0.02f), 0.22f, 0.032f, 14f,
            floatArrayOf(0.85f, 0.95f, 1f), floatArrayOf(0.7f, 1f, 0.85f), 1f)
        Environment.MOUNTAIN -> Style(2400, floatArrayOf(0.9f, -0.35f, 0.25f), 0.35f, 0.024f, 14f,
            floatArrayOf(1f, 1f, 1f), floatArrayOf(1f, 0.92f, 0.85f), 0.8f)
        Environment.OCEAN -> Style(2000, floatArrayOf(0.03f, 0.12f, 0.02f), 0.12f, 0.022f, 14f,
            floatArrayOf(0.6f, 0.85f, 0.9f), floatArrayOf(0.8f, 0.95f, 1f), 0.55f, bubbles = true)
        Environment.NEON -> Style(900, floatArrayOf(0f, 0.3f, 0.15f), 0.3f, 0.05f, 16f,
            floatArrayOf(1f, 0.25f, 0.8f), floatArrayOf(0.25f, 0.9f, 1f), 0.9f)
        Environment.BLACK_HOLE -> Style(2400, floatArrayOf(0f, 0f, 0f), 0f, 0.09f, 0f,
            floatArrayOf(1f, 0.55f, 0.2f), floatArrayOf(1f, 0.9f, 0.7f), 1f, orbit = true)
        Environment.ALIEN -> Style(1100, floatArrayOf(0.12f, 0.06f, 0.05f), 0.5f, 0.045f, 16f,
            floatArrayOf(0.3f, 1f, 0.85f), floatArrayOf(0.9f, 0.5f, 1f), 0.8f)
        Environment.CINEMA -> Style(700, floatArrayOf(0.01f, 0.02f, 0.0f), 0.08f, 0.01f, 10f,
            floatArrayOf(1f, 0.9f, 0.75f), floatArrayOf(0.9f, 0.9f, 1f), 0.35f)
        // Embers rising off the lava past you.
        Environment.VOLCANO -> Style(1600, floatArrayOf(0.08f, 0.9f, 0.05f), 0.35f, 0.035f, 14f,
            floatArrayOf(1f, 0.4f, 0.08f), floatArrayOf(1f, 0.75f, 0.3f), 1f)
        // Rain: many small, fast drops.
        Environment.STORM -> Style(4200, floatArrayOf(0.7f, -7.5f, 0.25f), 0.02f, 0.011f, 12f,
            floatArrayOf(0.7f, 0.78f, 0.9f), floatArrayOf(0.85f, 0.9f, 1f), 0.5f)
        // Specks of light rushing toward you and past.
        Environment.WARP -> Style(1500, floatArrayOf(0f, 0f, 16f), 0f, 0.045f, 30f,
            floatArrayOf(0.75f, 0.85f, 1f), floatArrayOf(0.9f, 0.7f, 1f), 1f)
        // Glowing motes drifting up through the cave.
        Environment.CRYSTAL -> Style(900, floatArrayOf(0.02f, 0.1f, 0.01f), 0.3f, 0.03f, 14f,
            floatArrayOf(0.3f, 0.9f, 1f), floatArrayOf(0.75f, 0.4f, 1f), 0.8f)
        // Petals tumbling down on the breeze.
        Environment.BLOSSOM -> Style(1400, floatArrayOf(0.35f, -0.4f, 0.15f), 0.55f, 0.04f, 14f,
            floatArrayOf(1f, 0.62f, 0.72f), floatArrayOf(1f, 0.85f, 0.9f), 0.65f)
        // Jarvis's deck: a few tiny data motes rising slowly through the air.
        Environment.JARVIS -> Style(700, floatArrayOf(0f, 0.08f, 0f), 0.15f, 0.018f, 12f,
            floatArrayOf(0.3f, 0.8f, 1f), floatArrayOf(1f, 0.75f, 0.35f), 0.6f)
        else -> null   // Space: nothing near you in orbit (and Your room is the camera)
    }

    private var prog = 0
    private var vbo = 0
    private var builtFor: Environment? = null
    private var count = 0
    private val loc = HashMap<String, Int>()

    /**
     * [wave] = the room<->place wave (origin xyz, front angle) while one is under way, else null: particles
     * appear only once the front has passed them, as the place does.
     */
    fun draw(env: Environment, viewProj: FloatArray, invViewProj: FloatArray, t: Float, wave: FloatArray? = null, placeInside: Boolean = true) {
        val st = styleFor(env) ?: return
        try {
            if (prog == 0) build()
            if (builtFor != env) upload(env, st)
        } catch (e: Exception) {
            android.util.Log.e("DeskVR-Env", "Particles unavailable", e)
            return
        }
        // Eye position = centre of the near plane (5 cm in front of the eye: near enough for wrapping).
        val e = FloatArray(4)
        android.opengl.Matrix.multiplyMV(e, 0, invViewProj, 0, floatArrayOf(0f, 0f, -1f, 1f), 0)
        val ex = e[0] / e[3]; val ey = e[1] / e[3]; val ez = e[2] / e[3]
        // Pixels per metre at 1 m: the projection's x scale (length of the view-projection's first row)
        // times half the viewport width.
        val vp = IntArray(4)
        GLES30.glGetIntegerv(GLES30.GL_VIEWPORT, vp, 0)
        val p00 = kotlin.math.sqrt(viewProj[0] * viewProj[0] + viewProj[4] * viewProj[4] + viewProj[8] * viewProj[8])
        val focalPx = p00 * vp[2] / 2f

        GLES30.glUseProgram(prog)
        GLES30.glUniformMatrix4fv(loc.getValue("uVP"), 1, false, viewProj, 0)
        GLES30.glUniform3f(loc.getValue("uEye"), ex, ey, ez)
        GLES30.glUniform1f(loc.getValue("uTime"), t)
        GLES30.glUniform3f(loc.getValue("uVel"), st.vel[0], st.vel[1], st.vel[2])
        GLES30.glUniform1f(loc.getValue("uWobble"), st.wobble)
        GLES30.glUniform1f(loc.getValue("uBox"), st.box)
        GLES30.glUniform1f(loc.getValue("uSize"), st.size)
        GLES30.glUniform1f(loc.getValue("uFocal"), focalPx)
        GLES30.glUniform1f(loc.getValue("uOrbit"), if (st.orbit) 1f else 0f)
        GLES30.glUniform1f(loc.getValue("uBubbles"), if (st.bubbles) 1f else 0f)
        if (wave != null) GLES30.glUniform4f(loc.getValue("uWave"), wave[0], wave[1], wave[2], wave[3])
        GLES30.glUniform2f(loc.getValue("uWaveMode"), if (wave != null) 1f else 0f, if (placeInside) 1f else 0f)
        GLES30.glUniform3f(loc.getValue("uColA"), st.colorA[0] * st.brightness, st.colorA[1] * st.brightness, st.colorA[2] * st.brightness)
        GLES30.glUniform3f(loc.getValue("uColB"), st.colorB[0] * st.brightness, st.colorB[1] * st.brightness, st.colorB[2] * st.brightness)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)   // light adds up: glowing flakes, sparks and embers
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        val a = loc.getValue("aP")
        GLES30.glEnableVertexAttribArray(a)
        GLES30.glVertexAttribPointer(a, 4, GLES30.GL_FLOAT, false, 16, 0)
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, count)
        GLES30.glDisableVertexAttribArray(a)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
    }

    private fun build() {
        prog = GlUtil.program(VS, FS)
        for (n in listOf("uVP", "uEye", "uTime", "uVel", "uWobble", "uBox", "uSize", "uFocal", "uOrbit", "uBubbles", "uColA", "uColB", "uWave", "uWaveMode"))
            loc[n] = GLES30.glGetUniformLocation(prog, n)
        loc["aP"] = GLES30.glGetAttribLocation(prog, "aP")
        vbo = IntArray(1).also { GLES30.glGenBuffers(1, it, 0) }[0]
    }

    private fun upload(env: Environment, st: Style) {
        val rnd = Random(env.ordinal * 7919 + 17)
        val data = FloatArray(st.count * 4)
        for (i in 0 until st.count) {
            if (st.orbit) {
                // Disk radius (hole radii = metres here), angle, height above the disk, random.
                val u = rnd.nextFloat()
                data[i * 4] = 2.8f + 8f * u * u
                data[i * 4 + 1] = rnd.nextFloat() * 6.2831853f
                data[i * 4 + 2] = (rnd.nextFloat() - 0.5f) * 0.5f
            } else {
                data[i * 4] = (rnd.nextFloat() - 0.5f) * st.box
                data[i * 4 + 1] = (rnd.nextFloat() - 0.5f) * st.box
                data[i * 4 + 2] = (rnd.nextFloat() - 0.5f) * st.box
            }
            data[i * 4 + 3] = rnd.nextFloat()
        }
        val buf = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(data); position(0) }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, buf, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        count = st.count
        builtFor = env
    }

    fun release() {
        if (prog != 0) GLES30.glDeleteProgram(prog)
        if (vbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
        onContextLost()
    }

    fun onContextLost() { prog = 0; vbo = 0; builtFor = null; count = 0; loc.clear() }

    companion object {
        /** The black hole's centre and disk axis are the same as in env_black_hole.glsl (1 unit = 1 m here). */
        private const val VS = """#version 300 es
precision highp float;
in vec4 aP;
uniform mat4 uVP;
uniform vec3 uEye;
uniform float uTime;
uniform vec3 uVel;
uniform float uWobble;
uniform float uBox;
uniform float uSize;
uniform float uFocal;
uniform float uOrbit;
uniform float uBubbles;
uniform vec4 uWave;
uniform vec2 uWaveMode;
out float vA;
out float vR;
out float vRing;
void main() {
    vec3 p;
    float r = aP.w;
    vRing = 0.0;
    if (uOrbit > 0.5) {
        // Embers circling the hole in its disk, faster near the middle (Kepler: angle speed ~ r^-1.5).
        vec3 C = vec3(0.0, 0.0, -11.0);
        vec3 N = vec3(0.0, 0.9848, 0.1736);
        vec3 ex = normalize(cross(N, vec3(0.0, 0.0, 1.0)));
        vec3 ey = cross(N, ex);
        float rad = aP.x;
        float ang = aP.y + uTime * 2.2 / pow(rad, 1.5);
        p = C + rad * (cos(ang) * ex + sin(ang) * ey) + N * aP.z;
        float dist = length(p - uEye);
        vA = smoothstep(1.3, 2.5, dist) * (0.4 + 0.6 * smoothstep(11.0, 3.0, rad));
        // Embers on the far side are hidden by the hole's black shadow (about 14 degrees across its radius).
        vec3 toC = C - uEye;
        if (dist > length(toC) && dot(normalize(p - uEye), normalize(toC)) > cos(0.245)) vA = 0.0;
    } else {
        float speed = 0.7 + 0.6 * r;
        bool bubble = uBubbles > 0.5 && r > 0.88;
        if (bubble) { speed *= 4.0; vRing = 1.0; }
        p = aP.xyz + uVel * uTime * speed;
        p.x += sin(uTime * 0.7 + r * 40.0) * uWobble;
        p.z += cos(uTime * 0.53 + r * 31.0) * uWobble;
        p = uEye + mod(p - uEye + uBox * 0.5, uBox) - uBox * 0.5;
        float dist = length(p - uEye);
        // Never closer than 1.3 m (that's where your screens and hands are), fade out before the box edge.
        vA = smoothstep(1.3, 2.1, dist) * (1.0 - smoothstep(uBox * 0.38, uBox * 0.48, dist));
    }
    if (uWaveMode.x > 0.5) {
        // Only where the wave has brought the place (a little behind the front's glow).
        float ang = acos(clamp(dot(normalize(p - uEye), uWave.xyz), -1.0, 1.0));
        float passed = 1.0 - smoothstep(-0.25, -0.05, ang - uWave.w);
        vA *= uWaveMode.y > 0.5 ? passed : 1.0 - passed;
    }
    vec4 c = uVP * vec4(p, 1.0);
    gl_Position = c;
    float sz = uSize * (vRing > 0.5 ? 2.6 : (0.6 + 0.8 * fract(r * 13.0)));
    float px = sz * uFocal / max(c.w, 0.05);
    // Points smaller than a pixel would flicker: keep them 1.5 px and dim them instead.
    vA *= clamp(px / 1.5, 0.0, 1.0);
    gl_PointSize = clamp(px, 1.5, 48.0);
    vR = r;
}"""

        private const val FS = """#version 300 es
precision mediump float;
in float vA;
in float vR;
in float vRing;
uniform vec3 uColA;
uniform vec3 uColB;
uniform highp float uTime;
out vec4 o;
void main() {
    vec2 q = gl_PointCoord * 2.0 - 1.0;
    float d2 = dot(q, q);
    if (d2 > 1.0) discard;
    float a = vRing > 0.5 ? smoothstep(0.55, 0.85, d2) * (1.0 - smoothstep(0.85, 1.0, d2)) + 0.15 * (1.0 - d2)
                          : exp(-d2 * 3.0);
    float twinkle = 0.75 + 0.25 * sin(uTime * (1.5 + vR * 3.0) + vR * 50.0);
    vec3 c = mix(uColA, uColB, step(0.5, fract(vR * 7.0)));
    o = vec4(c * a * vA * twinkle, 1.0);
}"""
    }
}
