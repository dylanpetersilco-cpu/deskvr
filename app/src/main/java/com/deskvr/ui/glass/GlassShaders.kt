package com.deskvr.ui.glass

import android.opengl.GLES30
import com.deskvr.gl.GlUtil

/**
 * Shaders for DeskVR Glass:
 * - [glass]: one program for every rounded shape, glass panel, soft shadow, SDF glyph and icon (batched).
 * - [blurDown] / [kawase]: quarter-resolution Kawase blur of the passthrough camera image.
 * - [background]: the "void" gradient with soft floor shadows under screens.
 */
class GlassShaders {
    val glass = Glass()
    val blurDown = Blit(BLIT_VS, DOWN_OES_FS)
    val kawase = Blit(BLIT_VS, KAWASE_FS)
    val background = Background()

    class Glass {
        val id = GlUtil.program(GLASS_VS, GLASS_FS)
        val aPos = GLES30.glGetAttribLocation(id, "aPos")
        val aLocal = GLES30.glGetAttribLocation(id, "aLocal")
        val aHalf = GLES30.glGetAttribLocation(id, "aHalf")
        val aParams = GLES30.glGetAttribLocation(id, "aParams")
        val aFill = GLES30.glGetAttribLocation(id, "aFill")
        val aStroke = GLES30.glGetAttribLocation(id, "aStroke")
        val uViewProj = GLES30.glGetUniformLocation(id, "uViewProj")
        val uHeadRot = GLES30.glGetUniformLocation(id, "uHeadRot")
        val uAtlas = GLES30.glGetUniformLocation(id, "uAtlas")
        val uBlur = GLES30.glGetUniformLocation(id, "uBlur")
        val uPassRect = GLES30.glGetUniformLocation(id, "uPassRect")
        val uBackdrop = GLES30.glGetUniformLocation(id, "uBackdrop")
        val uVoidTop = GLES30.glGetUniformLocation(id, "uVoidTop")
        val uVoidHorizon = GLES30.glGetUniformLocation(id, "uVoidHorizon")
        val uVoidFloor = GLES30.glGetUniformLocation(id, "uVoidFloor")
        val uHighlight = GLES30.glGetUniformLocation(id, "uHighlight")
    }

    class Blit(vs: String, fs: String) {
        val id = GlUtil.program(vs, fs)
        val aPos = GLES30.glGetAttribLocation(id, "aPos")
        val uTex = GLES30.glGetUniformLocation(id, "uTex")
        val uTexMatrix = GLES30.glGetUniformLocation(id, "uTexMatrix")
        val uTexel = GLES30.glGetUniformLocation(id, "uTexel")
        val uOffset = GLES30.glGetUniformLocation(id, "uOffset")
    }

    class Background {
        val id = GlUtil.program(BG_VS, BG_FS)
        val aPos = GLES30.glGetAttribLocation(id, "aPos")
        val uInvViewProj = GLES30.glGetUniformLocation(id, "uInvViewProj")
        val uTop = GLES30.glGetUniformLocation(id, "uTop")
        val uHorizon = GLES30.glGetUniformLocation(id, "uHorizon")
        val uFloor = GLES30.glGetUniformLocation(id, "uFloor")
        val uShadow = GLES30.glGetUniformLocation(id, "uShadow")
        val uFloorY = GLES30.glGetUniformLocation(id, "uFloorY")
        val uShadows = GLES30.glGetUniformLocation(id, "uShadows")
        val uShadowCount = GLES30.glGetUniformLocation(id, "uShadowCount")
    }

    companion object {
        /** Floats per vertex in the glass batch: pos3 local2 half2 params4 fill4 stroke4. */
        const val STRIDE_FLOATS = 19

        const val KIND_SHAPE = 0f
        const val KIND_GLASS = 1f
        const val KIND_GLYPH = 2f
        const val KIND_SHADOW = 3f

        const val GLASS_VS = """#version 300 es
in vec3 aPos;
in vec2 aLocal;
in vec2 aHalf;
in vec4 aParams;
in vec4 aFill;
in vec4 aStroke;
uniform mat4 uViewProj;
uniform mat4 uHeadRot;
out vec2 vLocal;
out vec2 vHalf;
out vec4 vParams;
out vec4 vFill;
out vec4 vStroke;
out vec3 vHead;
void main() {
    gl_Position = uViewProj * vec4(aPos, 1.0);
    vHead = (uHeadRot * vec4(aPos, 1.0)).xyz;
    vLocal = aLocal; vHalf = aHalf; vParams = aParams; vFill = aFill; vStroke = aStroke;
}"""

        // params: x = corner radius (dp), y = stroke width (dp), z = softness (shadow) or opacity (glass/glyph), w = kind
        const val GLASS_FS = """#version 300 es
precision highp float;
in vec2 vLocal;
in vec2 vHalf;
in vec4 vParams;
in vec4 vFill;
in vec4 vStroke;
in vec3 vHead;
uniform sampler2D uAtlas;
uniform sampler2D uBlur;
uniform vec4 uPassRect;   // passthrough quad at z=-20 in head space: centre xy, size wh
uniform vec4 uBackdrop;   // x = blur available (0/1), y = passthrough opacity, z = backdrop gain, w = unused
uniform vec3 uVoidTop;
uniform vec3 uVoidHorizon;
uniform vec3 uVoidFloor;
uniform vec4 uHighlight;
out vec4 outColor;

float sdRound(vec2 p, vec2 b, float r) {
    r = min(r, min(b.x, b.y));
    vec2 q = abs(p) - b + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

vec3 voidColor(vec3 dir) {
    float y = dir.y;
    vec3 sky = mix(uVoidHorizon, uVoidTop, smoothstep(0.0, 0.6, y));
    return y >= 0.0 ? sky : mix(uVoidHorizon, uVoidFloor, smoothstep(0.0, 0.08, -y));
}

vec3 backdrop() {
    vec3 dir = normalize(vHead);
    vec3 bg = voidColor(dir);
    if (uBackdrop.x > 0.5 && dir.z < -0.01) {
        vec2 p = dir.xy * (20.0 / -dir.z);
        vec2 uv = (p - uPassRect.xy) / uPassRect.zw + 0.5;
        if (uv.x >= 0.0 && uv.x <= 1.0 && uv.y >= 0.0 && uv.y <= 1.0) {
            bg = mix(bg, texture(uBlur, uv).rgb, uBackdrop.y);
        }
    }
    return bg * uBackdrop.z;
}

void main() {
    int kind = int(vParams.w + 0.5);
    if (kind == 2) {
        float dist = texture(uAtlas, vLocal).r;
        float w = clamp(fwidth(dist) * 0.7, 0.02, 0.25);
        float a = smoothstep(0.5 - w, 0.5 + w, dist);
        if (a <= 0.0) discard;
        outColor = vec4(vFill.rgb, vFill.a * a * vParams.z);
        return;
    }
    float d = sdRound(vLocal, vHalf, vParams.x);
    if (kind == 3) {
        float soft = max(vParams.z, 0.5);
        float a = 1.0 - smoothstep(-soft, soft, d);
        a *= a;
        if (a <= 0.0) discard;
        outColor = vec4(vFill.rgb, vFill.a * a);
        return;
    }
    float aa = max(fwidth(d), 1e-4);
    float cover = 1.0 - smoothstep(-aa, aa, d);
    if (cover <= 0.0) discard;
    vec4 col = vFill;
    if (kind == 1) {
        float opacity = vParams.z;
        if (uBackdrop.x > 0.5) {
            col = vec4(mix(backdrop(), vFill.rgb, vFill.a), opacity);
        } else {
            col = vec4(vFill.rgb, vFill.a * opacity);
        }
        // 1 dp inner highlight, brighter along the top edge.
        float rim = 1.0 - smoothstep(0.0, 1.2, -d);
        float topBias = 0.45 + 0.55 * clamp(-vLocal.y / max(vHalf.y, 1.0), 0.0, 1.0);
        col.rgb += uHighlight.rgb * uHighlight.a * rim * topBias;
    }
    if (vParams.y > 0.0) {
        float sw = vParams.y;
        float sa = 1.0 - smoothstep(-aa, aa, abs(d + sw * 0.5) - sw * 0.5);
        float s = vStroke.a * sa;
        col = vec4(mix(col.rgb, vStroke.rgb, s), s + col.a * (1.0 - s));
    }
    outColor = vec4(col.rgb, col.a * cover);
}"""

        const val BLIT_VS = """#version 300 es
in vec2 aPos;
uniform mat4 uTexMatrix;
out vec2 vUv;
void main() {
    vec2 uv = aPos * 0.5 + 0.5;
    vUv = (uTexMatrix * vec4(uv, 0.0, 1.0)).xy;
    gl_Position = vec4(aPos, 0.0, 1.0);
}"""

        const val DOWN_OES_FS = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision mediump float;
in vec2 vUv;
uniform samplerExternalOES uTex;
uniform vec2 uTexel;
out vec4 outColor;
void main() {
    vec2 o = uTexel * 0.5;
    outColor = 0.25 * (texture(uTex, vUv + vec2(-o.x, -o.y)) + texture(uTex, vUv + vec2(o.x, -o.y))
                     + texture(uTex, vUv + vec2(-o.x, o.y)) + texture(uTex, vUv + vec2(o.x, o.y)));
}"""

        const val KAWASE_FS = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uTex;
uniform vec2 uTexel;
uniform float uOffset;
out vec4 outColor;
void main() {
    vec2 o = uTexel * (uOffset + 0.5);
    outColor = 0.25 * (texture(uTex, vUv + vec2(-o.x, -o.y)) + texture(uTex, vUv + vec2(o.x, -o.y))
                     + texture(uTex, vUv + vec2(-o.x, o.y)) + texture(uTex, vUv + vec2(o.x, o.y)));
}"""

        const val BG_VS = """#version 300 es
in vec2 aPos;
uniform mat4 uInvViewProj;
out vec3 vDir;
void main() {
    vec4 far = uInvViewProj * vec4(aPos, 1.0, 1.0);
    vec4 near = uInvViewProj * vec4(aPos, -1.0, 1.0);
    vDir = far.xyz / far.w - near.xyz / near.w;
    gl_Position = vec4(aPos, 0.999, 1.0);
}"""

        const val BG_FS = """#version 300 es
precision highp float;
in vec3 vDir;
uniform vec3 uTop;
uniform vec3 uHorizon;
uniform vec3 uFloor;
uniform vec4 uShadow;
uniform float uFloorY;
uniform vec4 uShadows[8];   // xz centre, xz radii
uniform int uShadowCount;
out vec4 outColor;
void main() {
    vec3 d = normalize(vDir);
    vec3 col;
    if (d.y >= 0.0) {
        col = mix(uHorizon, uTop, smoothstep(0.0, 0.6, d.y));
    } else {
        float t = uFloorY / d.y;            // floor hit distance (floorY < 0)
        vec2 p = d.xz * t;
        col = mix(uHorizon, uFloor, smoothstep(0.0, 0.08, -d.y));
        float shade = 0.0;
        for (int i = 0; i < 8; i++) {
            if (i >= uShadowCount) break;
            vec2 q = (p - uShadows[i].xy) / uShadows[i].zw;
            shade = max(shade, 1.0 - smoothstep(0.2, 1.0, length(q)));
        }
        col = mix(col, uShadow.rgb, shade * uShadow.a);
        // Very faint reflection of the horizon glow close to the viewer.
        col += uHorizon * 0.06 * (1.0 - smoothstep(0.0, 6.0, t));
    }
    outColor = vec4(col, 1.0);
}"""
    }
}
