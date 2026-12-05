package com.deskvr.gl

import android.opengl.GLES30

/** All shader programs used by the renderer. Create on the GL thread. */
class Shaders {
    val tex = TexProgram(TEX_VS, TEX_FS)
    val oes = TexProgram(TEX_VS, OES_FS)
    val color = ColorProgram()
    val distortion = DistortionProgram()

    class TexProgram(vs: String, fs: String) {
        val id = GlUtil.program(vs, fs)
        val aPos = GLES30.glGetAttribLocation(id, "aPos")
        val aUv = GLES30.glGetAttribLocation(id, "aUv")
        val uMvp = GLES30.glGetUniformLocation(id, "uMvp")
        val uTexMatrix = GLES30.glGetUniformLocation(id, "uTexMatrix")
        val uTex = GLES30.glGetUniformLocation(id, "uTex")
        val uTint = GLES30.glGetUniformLocation(id, "uTint")
        val uCorner = GLES30.glGetUniformLocation(id, "uCorner")
    }

    class ColorProgram {
        val id = GlUtil.program(COLOR_VS, COLOR_FS)
        val aPos = GLES30.glGetAttribLocation(id, "aPos")
        val uMvp = GLES30.glGetUniformLocation(id, "uMvp")
        val uColor = GLES30.glGetUniformLocation(id, "uColor")
        val uPointSize = GLES30.glGetUniformLocation(id, "uPointSize")
        val uRound = GLES30.glGetUniformLocation(id, "uRound")
    }

    class DistortionProgram {
        val id = GlUtil.program(DIST_VS, DIST_FS)
        val aPos = GLES30.glGetAttribLocation(id, "aPos")
        val uTex = GLES30.glGetUniformLocation(id, "uTex")
        val uLensCenter = GLES30.glGetUniformLocation(id, "uLensCenter")
        val uK = GLES30.glGetUniformLocation(id, "uK")
        val uAspect = GLES30.glGetUniformLocation(id, "uAspect")
    }

    companion object {
        const val TEX_VS = """#version 300 es
in vec3 aPos;
in vec2 aUv;
uniform mat4 uMvp;
uniform mat4 uTexMatrix;
out vec2 vUv;
out vec2 vRaw;
void main() {
    gl_Position = uMvp * vec4(aPos, 1.0);
    vUv = (uTexMatrix * vec4(aUv, 0.0, 1.0)).xy;
    vRaw = aUv;
}"""

        // uCorner > 0 rounds the corners of the quad with an anti-aliased signed distance
        // (uCorner = radius as a fraction of width/height). uTint multiplies the colour.
        const val TEX_FS = """#version 300 es
precision mediump float;
in vec2 vUv;
in vec2 vRaw;
uniform sampler2D uTex;
uniform vec4 uTint;
uniform vec2 uCorner;
out vec4 outColor;
void main() {
    vec4 c = texture(uTex, vUv) * uTint;
    if (uCorner.x > 0.0) {
        // Work in units of the corner radius so the curve is circular on non-square quads.
        vec2 p = (min(vRaw, 1.0 - vRaw)) / uCorner;
        vec2 q = vec2(1.0) - p;
        float d = (q.x > 0.0 && q.y > 0.0) ? length(q) - 1.0 : -1.0;
        float aa = max(fwidth(d), 1e-4);
        c.a *= 1.0 - smoothstep(-aa, aa, d);
        if (c.a <= 0.0) discard;
    }
    outColor = c;
}"""

        const val OES_FS = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
in vec2 vUv;
in vec2 vRaw;
uniform samplerExternalOES uTex;
uniform vec4 uTint;
uniform vec2 uCorner;
out vec4 outColor;
void main() {
    outColor = texture(uTex, vUv) * uTint;
}"""

        const val COLOR_VS = """#version 300 es
in vec3 aPos;
uniform mat4 uMvp;
uniform float uPointSize;
void main() {
    gl_Position = uMvp * vec4(aPos, 1.0);
    gl_PointSize = uPointSize;
}"""

        const val COLOR_FS = """#version 300 es
precision mediump float;
uniform vec4 uColor;
uniform float uRound;
out vec4 outColor;
void main() {
    if (uRound > 0.5) {
        vec2 p = gl_PointCoord * 2.0 - 1.0;
        if (dot(p, p) > 1.0) discard;
    }
    outColor = uColor;
}"""

        const val DIST_VS = """#version 300 es
in vec2 aPos;
out vec2 vUv;
void main() {
    vUv = aPos * 0.5 + 0.5;
    gl_Position = vec4(aPos, 0.0, 1.0);
}"""

        // Radial pre-distortion: sample the eye texture at centre + d * (1 + k1 r^2 + k2 r^4),
        // r measured in units of the eye viewport half-width, aspect-corrected.
        const val DIST_FS = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uTex;
uniform vec2 uLensCenter;
uniform vec2 uK;
uniform float uAspect; // viewport height / width
out vec4 outColor;
void main() {
    vec2 d = vUv - uLensCenter;
    vec2 p = vec2(d.x * 2.0, d.y * 2.0 * uAspect);
    float r2 = dot(p, p);
    float f = 1.0 + uK.x * r2 + uK.y * r2 * r2;
    vec2 src = vec2(0.5) + d * f;
    if (src.x < 0.0 || src.x > 1.0 || src.y < 0.0 || src.y > 1.0) {
        outColor = vec4(0.0, 0.0, 0.0, 1.0);
    } else {
        outColor = texture(uTex, src);
    }
}"""
    }
}
