package com.deskvr.gl

import android.opengl.GLES30
import com.deskvr.core.screens.StepThrough
import com.deskvr.core.screens.WorldRect
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Step-through screens (ST3): the screen's picture as a sky around your eyes, seen through the doorway from
 * outside, or all around you (except through the doorway, which shows your room) once you lean through.
 *
 * One full-view pass per eye, like the places' sky: for each pixel the eye's ray is tested against the doorway
 * (so the opening is exact in both eyes and needs no stencil), and its direction looks up the picture on a
 * sphere centred on the eye (StepThrough.skyUv: same sums, tested in core). Because the sphere moves with your
 * eyes, nothing in it ever bends as you lean; only turning your head looks around it. A cyan frame glows round
 * the doorway's edge from both sides.
 */
class SkyPortalRenderer {
    private var prog = 0
    private var aPos = -1; private var uInv = -1; private var uTex = -1; private var uDoorC = -1; private var uDoorR = -1
    private var uDoorU = -1; private var uDoorHalf = -1; private var uMode = -1; private var uSky = -1; private var uFlip = -1
    private var uAlpha = -1; private var uTime = -1
    private val quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }

    private fun ensure() {
        if (prog != 0) return
        prog = GlUtil.program(VS, FS)
        aPos = GLES30.glGetAttribLocation(prog, "aPos")
        uInv = GLES30.glGetUniformLocation(prog, "uInvViewProj")
        uTex = GLES30.glGetUniformLocation(prog, "uTex")
        uDoorC = GLES30.glGetUniformLocation(prog, "uDoorC")
        uDoorR = GLES30.glGetUniformLocation(prog, "uDoorR")
        uDoorU = GLES30.glGetUniformLocation(prog, "uDoorU")
        uDoorHalf = GLES30.glGetUniformLocation(prog, "uDoorHalf")
        uMode = GLES30.glGetUniformLocation(prog, "uMode")
        uSky = GLES30.glGetUniformLocation(prog, "uSky")
        uFlip = GLES30.glGetUniformLocation(prog, "uFlip")
        uAlpha = GLES30.glGetUniformLocation(prog, "uAlpha")
        uTime = GLES30.glGetUniformLocation(prog, "uTime")
    }

    /**
     * [door]: the doorway as drawn now (growing out of the window while it opens). [inside]: you leaned through.
     * [texture]: the screen's picture (0 = not arrived yet: a dark sky). [vFlip]: the picture's first row is the top.
     */
    fun draw(invViewProj: FloatArray, door: WorldRect, inside: Boolean, mode: StepThrough.SkyMode, aspect: Float,
             texture: Int, topRowFirst: Boolean, alpha: Float, timeS: Float) {
        ensure()
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(prog)
        GLES30.glUniformMatrix4fv(uInv, 1, false, invViewProj, 0)
        GLES30.glUniform3f(uDoorC, door.center.x, door.center.y, door.center.z)
        GLES30.glUniform3f(uDoorR, door.right.x, door.right.y, door.right.z)
        GLES30.glUniform3f(uDoorU, door.up.x, door.up.y, door.up.z)
        GLES30.glUniform2f(uDoorHalf, door.halfWidth, door.halfHeight)
        GLES30.glUniform3f(uMode, if (inside) 1f else 0f, if (mode == StepThrough.SkyMode.FULL_360) 1f else 0f, if (texture != 0) 1f else 0f)
        val (w, h) = StepThrough.frontSkySize(aspect)
        GLES30.glUniform2f(uSky, w, h)
        // Content textures are drawn with v = 0 at the top unless the picture is stored bottom row first.
        GLES30.glUniform1f(uFlip, if (topRowFirst) 0f else 1f)
        GLES30.glUniform1f(uAlpha, alpha)
        GLES30.glUniform1f(uTime, timeS)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glUniform1i(uTex, 0)
        quad.position(0)
        GLES30.glEnableVertexAttribArray(aPos)
        GLES30.glVertexAttribPointer(aPos, 2, GLES30.GL_FLOAT, false, 8, quad)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(aPos)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glDepthMask(true)
    }

    fun onContextLost() { prog = 0 }

    fun release() { if (prog != 0) GLES30.glDeleteProgram(prog); prog = 0 }

    companion object {
        private const val VS = """#version 300 es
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

        // Kept in step with StepThrough.skyUv (az = atan(x, -z), el = asin(y), in the doorway's frame).
        private const val FS = """#version 300 es
precision highp float;
in vec3 vDir;
in vec3 vNear;
uniform sampler2D uTex;
uniform vec3 uDoorC;
uniform vec3 uDoorR;
uniform vec3 uDoorU;
uniform vec2 uDoorHalf;
uniform vec3 uMode;      // x: inside, y: full 360, z: has a picture
uniform vec2 uSky;       // front sky width, height (radians)
uniform float uFlip;
uniform float uAlpha;
uniform float uTime;
out vec4 outColor;
const float PI = 3.14159265;
const float FRAME = 0.035;   // glowing frame width (m)

vec3 sky(vec3 d) {
    vec3 n = normalize(cross(uDoorR, uDoorU));     // toward you
    vec3 fwd = -n;
    float x = dot(d, uDoorR), y = dot(d, uDoorU), z = dot(d, fwd);
    float az = atan(x, z);
    float el = asin(clamp(y, -1.0, 1.0));
    vec2 uv;
    float edge = 1.0;
    if (uMode.y > 0.5) {
        uv = vec2(0.5 + az / (2.0 * PI), 0.5 - el / PI);
    } else {
        uv = vec2(0.5 + az / uSky.x, 0.5 - el / uSky.y);
        // Soft dark edge round the front sky, about 3 degrees.
        vec2 m = min(uv, 1.0 - uv) * uSky / 0.05;
        edge = clamp(min(m.x, m.y), 0.0, 1.0);
        if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) edge = 0.0;
    }
    if (uFlip > 0.5) uv.y = 1.0 - uv.y;
    vec3 dark = vec3(0.01, 0.012, 0.02) + 0.02 * vec3(0.2, 0.5, 1.0) * (0.5 + 0.5 * y);
    if (uMode.z < 0.5) return dark;
    vec3 pic = textureLod(uTex, clamp(uv, 0.0, 1.0), 0.0).rgb;
    return mix(dark, pic, edge);
}

void main() {
    vec3 d = normalize(vDir);
    vec3 n = normalize(cross(uDoorR, uDoorU));
    // Where this eye's ray meets the doorway's plane, in doorway coordinates.
    float den = dot(d, n);
    float t = abs(den) > 1e-5 ? dot(uDoorC - vNear, n) / den : -1.0;
    vec2 q = vec2(1e5);
    if (t > 0.0) { vec3 p = vNear + d * t - uDoorC; q = vec2(dot(p, uDoorR), dot(p, uDoorU)); }
    vec2 e2 = abs(q) - uDoorHalf;
    float e = max(e2.x, e2.y);                       // < 0 inside the opening
    float glow = 1.0 - smoothstep(0.0, FRAME, abs(e));
    glow *= 0.85 + 0.15 * sin(uTime * 2.4);
    vec3 glowCol = vec3(0.35, 0.9, 1.0);
    bool throughOpening = e < 0.0;
    if (uMode.x < 0.5) {
        // Outside: the sky only through the opening.
        if (!throughOpening) {
            if (glow <= 0.01) discard;
            outColor = vec4(glowCol, glow * uAlpha);
            return;
        }
        vec3 c = sky(d) + glowCol * glow * 0.6;
        outColor = vec4(c, uAlpha);
    } else {
        // Inside: everywhere but the opening, which shows your room behind you.
        if (throughOpening) {
            if (glow <= 0.01) discard;
            outColor = vec4(glowCol, glow * uAlpha);
            return;
        }
        outColor = vec4(sky(d) + glowCol * glow * 0.6, uAlpha);
    }
}"""
    }
}
