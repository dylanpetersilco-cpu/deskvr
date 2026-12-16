package com.deskvr.gl

import android.opengl.GLES30

/** All shader programs used by the renderer. Create on the GL thread. */
class Shaders {
    val tex = TexProgram(TEX_VS, TEX_FS)
    val oes = TexProgram(TEX_VS, OES_FS)
    val color = ColorProgram()
    val distortion = DistortionProgram()
    val handMask = HandMaskProgram()

    /** Real-hands cutout: camera pixels inside a soft hand-shaped mask (see core HandMaskShape). */
    class HandMaskProgram {
        val id = GlUtil.program(MASK_VS, MASK_FS)
        val aPos = GLES30.glGetAttribLocation(id, "aPos")
        val aUv = GLES30.glGetAttribLocation(id, "aUv")
        val uMvp = GLES30.glGetUniformLocation(id, "uMvp")
        val uTexMatrix = GLES30.glGetUniformLocation(id, "uTexMatrix")
        val uTex = GLES30.glGetUniformLocation(id, "uTex")
        val uAspect = GLES30.glGetUniformLocation(id, "uAspect")
        val uSeg = GLES30.glGetUniformLocation(id, "uSeg")
        val uRad = GLES30.glGetUniformLocation(id, "uRad")
        val uSegN = GLES30.glGetUniformLocation(id, "uSegN")
        val uPoly = GLES30.glGetUniformLocation(id, "uPoly")
        val uPolyN = GLES30.glGetUniformLocation(id, "uPolyN")
        val uFeather = GLES30.glGetUniformLocation(id, "uFeather")
        val uAlpha = GLES30.glGetUniformLocation(id, "uAlpha")
        val uTint = GLES30.glGetUniformLocation(id, "uTint")
        /** x: 1 = ghost hands, y: fill opacity, z: rim width, w: finger-to-palm blend width. */
        val uGhost = GLES30.glGetUniformLocation(id, "uGhost")
        /** Ghost wrist fade: wrist x, y and the wrist -> knuckle direction over its length. */
        val uWrist = GLES30.glGetUniformLocation(id, "uWrist")
    }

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
        val uFill = GLES30.glGetUniformLocation(id, "uFill")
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

        const val MASK_VS = """#version 300 es
in vec3 aPos;
in vec2 aUv;
uniform mat4 uMvp;
out vec2 vRaw;
void main() {
    gl_Position = uMvp * vec4(aPos, 1.0);
    vRaw = aUv;
}"""

        // Same signed-distance formula as core HandMaskShape.coverage (unit-tested there).
        // Works in "aspect units": x = image x * aspect, y = 1 - image y.
        const val MASK_FS = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
in vec2 vRaw;
uniform samplerExternalOES uTex;
uniform mat4 uTexMatrix;
uniform float uAspect;
uniform vec4 uSeg[16];
uniform float uRad[16];
uniform int uSegN;
uniform vec2 uPoly[8];
uniform int uPolyN;
uniform float uFeather;
uniform float uAlpha;
uniform vec4 uTint;
out vec4 outColor;
float segDist(vec2 p, vec2 a, vec2 b) {
    vec2 v = b - a;
    float l2 = dot(v, v);
    float t = l2 < 1e-12 ? 0.0 : clamp(dot(p - a, v) / l2, 0.0, 1.0);
    return length(p - (a + v * t));
}
uniform vec4 uGhost;
uniform vec4 uWrist;
float smin(float a, float b, float k) {
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    return b + (a - b) * h - k * h * (1.0 - h);
}
void main() {
    vec2 p = vec2(vRaw.x * uAspect, vRaw.y);
    bool ghost = uGhost.x > 0.5;
    float palmSize = uGhost.w / 0.07;  // HandMaskShape.GHOST_BLEND
    float d = 1e9;
    float pd = 1e9;
    if (uPolyN >= 3) {
        bool inside = true;
        float e = 1e9;
        for (int i = 0; i < 8; i++) {
            if (i >= uPolyN) break;
            vec2 a = uPoly[i];
            vec2 b = uPoly[(i + 1 == uPolyN) ? 0 : i + 1];
            e = min(e, segDist(p, a, b));
            if ((b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x) < 0.0) inside = false;
        }
        pd = inside ? -e : e;
    }
    if (ghost) {
        // Same as core HandMaskShape.ghostDistance: smooth union, palm grown by 6% of the palm size.
        d = pd - palmSize * 0.06;
        for (int i = 0; i < 16; i++) {
            if (i >= uSegN) break;
            d = smin(d, segDist(p, uSeg[i].xy, uSeg[i].zw) - uRad[i], max(uGhost.w, 1e-5));
        }
    } else {
        for (int i = 0; i < 16; i++) {
            if (i >= uSegN) break;
            d = min(d, segDist(p, uSeg[i].xy, uSeg[i].zw) - uRad[i]);
        }
        d = min(d, pd);
    }
    float t = clamp((d + uFeather * 0.5) / uFeather, 0.0, 1.0);
    float cov = 1.0 - t * t * (3.0 - 2.0 * t);
    if (cov <= 0.002) discard;
    if (ghost) {
        // Same formula as core HandMaskShape.ghostAlpha (unit-tested there).
        float inside = -d;
        float fres = 1.0 - smoothstep(0.0, uGhost.z, inside);
        float edge = 1.0 - smoothstep(0.0, uGhost.z * 0.22, inside);
        float a = uGhost.y + max(0.66 - uGhost.y, 0.0) * fres + 0.28 * edge;
        float fade = 1.0;
        if (dot(uWrist.zw, uWrist.zw) > 0.0) fade = smoothstep(-0.30, 0.35, dot(p - uWrist.xy, uWrist.zw));
        outColor = vec4(0.90, 0.925, 0.96, clamp(a * cov * fade, 0.0, 1.0) * uAlpha);
        return;
    }
    vec2 uv = (uTexMatrix * vec4(vRaw, 0.0, 1.0)).xy;
    vec3 c = texture(uTex, uv).rgb;
    c = mix(c, uTint.rgb, uTint.a);
    outColor = vec4(c, cov * uAlpha);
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
uniform float uFill;  // < 1 magnifies so the picture fills the lens instead of a small centre patch
uniform float uAspect; // viewport height / width
out vec4 outColor;
void main() {
    vec2 d = vUv - uLensCenter;
    vec2 p = vec2(d.x * 2.0, d.y * 2.0 * uAspect);
    float r2 = dot(p, p);
    float f = 1.0 + uK.x * r2 + uK.y * r2 * r2;
    vec2 src = vec2(0.5) + d * f * uFill;
    if (src.x < 0.0 || src.x > 1.0 || src.y < 0.0 || src.y > 1.0) {
        outColor = vec4(0.0, 0.0, 0.0, 1.0);
    } else {
        outColor = texture(uTex, src);
    }
}"""
    }
}
