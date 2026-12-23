package com.deskvr.ui.glass

import android.opengl.GLES30
import com.deskvr.core.math.Vec3
import com.deskvr.gl.GlUtil
import java.nio.FloatBuffer

/**
 * A flat 2D drawing surface placed in the world: [center] with [right]/[up] axes, measured in dp
 * from the top-left corner (x right, y down). [m] is metres per dp. [scale] and [alpha] apply the
 * panel's open/close animation about its centre.
 */
class Frame(
    val center: Vec3, val right: Vec3, val up: Vec3,
    val widthDp: Float, val heightDp: Float, val m: Float,
    val scale: Float = 1f, val alpha: Float = 1f,
) {
    val normal: Vec3 get() = right.cross(up)

    /** World point for panel coordinates (dp) with [z] dp toward the viewer. */
    fun world(x: Float, y: Float, z: Float = 0f): Vec3 {
        val k = m * scale
        return center + right * ((x - widthDp / 2f) * k) - up * ((y - heightDp / 2f) * k) + normal * (z * m)
    }

    fun withAlpha(a: Float) = Frame(center, right, up, widthDp, heightDp, m, scale, alpha * a)

    companion object {
        /** A frame for a rect in the world, e.g. a screen: [halfW]/[halfH] metres, [m] metres per dp. */
        fun around(center: Vec3, right: Vec3, up: Vec3, halfW: Float, halfH: Float, m: Float) =
            Frame(center, right, up, halfW * 2f / m, halfH * 2f / m, m)
    }
}

/** Text styles from the type scale. */
enum class TextStyle(val size: Float, val strong: Boolean) {
    DISPLAY(32f, true), TITLE(24f, true), HEADLINE(20f, true), LABEL(18f, true), BODY(17f, false), CAPTION(15f, false), MICRO(13f, false), KEY(21f, false)
}

enum class Align { LEFT, CENTER, RIGHT }

/**
 * Collects every rounded shape, glass panel, shadow, glyph and icon of a frame into one vertex
 * stream, drawn with a single program and texture: a whole layer of UI is one draw call.
 */
class GlassBatch(val atlas: GlassAtlas) {
    private var data = FloatArray(GlassShaders.STRIDE_FLOATS * 6 * 4096)
    private var count = 0 // vertices
    private var vbo = 0
    private var upload: FloatBuffer = GlUtil.floatBuffer(data.size)

    /** UI tint multipliers (reduce brightness for unfocused, etc.). */
    val vertexCount get() = count

    fun clear() { count = 0 }

    private fun ensure(extraVerts: Int) {
        val need = (count + extraVerts) * GlassShaders.STRIDE_FLOATS
        if (need > data.size) {
            data = data.copyOf(maxOf(need, data.size * 2))
            upload = GlUtil.floatBuffer(data.size)
        }
    }

    private fun vert(p: Vec3, lx: Float, ly: Float, hx: Float, hy: Float, r: Float, sw: Float, soft: Float, kind: Float,
                     fill: Long, fillA: Float, stroke: Long, strokeA: Float) {
        var i = count * GlassShaders.STRIDE_FLOATS
        val d = data
        d[i++] = p.x; d[i++] = p.y; d[i++] = p.z
        d[i++] = lx; d[i++] = ly; d[i++] = hx; d[i++] = hy
        d[i++] = r; d[i++] = sw; d[i++] = soft; d[i++] = kind
        d[i++] = ch(fill, 16); d[i++] = ch(fill, 8); d[i++] = ch(fill, 0); d[i++] = ch(fill, 24) * fillA
        d[i++] = ch(stroke, 16); d[i++] = ch(stroke, 8); d[i++] = ch(stroke, 0); d[i] = ch(stroke, 24) * strokeA
        count++
    }

    private fun ch(c: Long, shift: Int) = ((c shr shift) and 0xFF) / 255f

    /**
     * Rounded rectangle at dp rect ([x],[y],[w],[h]) of [f]. [glass] draws frosted glass (tint = [fill]).
     * [scale] grows the shape about its centre; [z] lifts it toward the viewer (dp).
     * [fillBottom] and [strokeBottom]: the colours at the lower edge, for a soft top-to-bottom shade.
     */
    fun roundRect(
        f: Frame, x: Float, y: Float, w: Float, h: Float, radius: Float, fill: Long,
        stroke: Long = 0L, strokeW: Float = 0f, glass: Boolean = false, z: Float = 0f, scale: Float = 1f, alpha: Float = 1f,
        fillBottom: Long = fill, strokeBottom: Long = stroke,
    ) {
        val a = alpha * f.alpha
        if (a <= 0.003f || w <= 0f || h <= 0f) return
        val cx = x + w / 2f; val cy = y + h / 2f
        val hw = w / 2f * scale; val hh = h / 2f * scale
        val pad = 1.5f
        quad(f, cx, cy, hw + pad, hh + pad, z) { p, lx, ly ->
            val fc = if (ly > 0f) fillBottom else fill; val sc = if (ly > 0f) strokeBottom else stroke
            if (glass) vert(p, lx, ly, hw, hh, radius * scale, strokeW, a, GlassShaders.KIND_GLASS, fc, 1f, sc, 1f)
            else vert(p, lx, ly, hw, hh, radius * scale, strokeW, 0f, GlassShaders.KIND_SHAPE, fc, a, sc, a)
        }
    }

    fun circle(f: Frame, cx: Float, cy: Float, r: Float, fill: Long, stroke: Long = 0L, strokeW: Float = 0f,
               glass: Boolean = false, z: Float = 0f, alpha: Float = 1f) =
        roundRect(f, cx - r, cy - r, 2 * r, 2 * r, r, fill, stroke, strokeW, glass, z, 1f, alpha)

    /** Soft drop shadow for a rounded rect: [blur] dp softness, offset down by [dy] dp, drawn behind (z). */
    fun shadow(f: Frame, x: Float, y: Float, w: Float, h: Float, radius: Float, blur: Float, dy: Float, alphaMul: Float, z: Float = -0.5f, scale: Float = 1f) {
        val a = alphaMul * f.alpha
        if (a <= 0.003f) return
        val cx = x + w / 2f; val cy = y + h / 2f + dy
        val hw = w / 2f * scale; val hh = h / 2f * scale
        quad(f, cx, cy, hw + blur * 1.5f, hh + blur * 1.5f, z) { p, lx, ly ->
            vert(p, lx, ly, hw, hh, radius * scale, 0f, blur, GlassShaders.KIND_SHADOW, 0xFF000000L, a, 0L, 0f)
        }
    }

    /** Soft coloured halo around a rounded rect (hover glow); same soft-edge shape as [shadow]. */
    fun glow(f: Frame, x: Float, y: Float, w: Float, h: Float, radius: Float, blur: Float, color: Long, alpha: Float, z: Float = -0.4f) {
        val a = alpha * f.alpha
        if (a <= 0.003f) return
        val cx = x + w / 2f; val cy = y + h / 2f
        val hw = w / 2f; val hh = h / 2f
        quad(f, cx, cy, hw + blur * 1.5f, hh + blur * 1.5f, z) { p, lx, ly ->
            vert(p, lx, ly, hw, hh, radius, 0f, blur, GlassShaders.KIND_SHADOW, color, a, 0L, 0f)
        }
    }

    private inline fun quad(f: Frame, cx: Float, cy: Float, ex: Float, ey: Float, z: Float, emit: (Vec3, Float, Float) -> Unit) {
        ensure(6)
        val p00 = f.world(cx - ex, cy - ey, z); val p10 = f.world(cx + ex, cy - ey, z)
        val p01 = f.world(cx - ex, cy + ey, z); val p11 = f.world(cx + ex, cy + ey, z)
        emit(p00, -ex, -ey); emit(p01, -ex, ey); emit(p10, ex, -ey)
        emit(p10, ex, -ey); emit(p01, -ex, ey); emit(p11, ex, ey)
    }

    private fun atlasQuad(f: Frame, x0: Float, y0: Float, x1: Float, y1: Float, c: GlassAtlas.Cell, color: Long, alpha: Float, z: Float) {
        ensure(6)
        val p00 = f.world(x0, y0, z); val p10 = f.world(x1, y0, z)
        val p01 = f.world(x0, y1, z); val p11 = f.world(x1, y1, z)
        val k = GlassShaders.KIND_GLYPH
        vert(p00, c.u0, c.v0, 0f, 0f, 0f, 0f, alpha, k, color, 1f, 0L, 0f)
        vert(p01, c.u0, c.v1, 0f, 0f, 0f, 0f, alpha, k, color, 1f, 0L, 0f)
        vert(p10, c.u1, c.v0, 0f, 0f, 0f, 0f, alpha, k, color, 1f, 0L, 0f)
        vert(p10, c.u1, c.v0, 0f, 0f, 0f, 0f, alpha, k, color, 1f, 0L, 0f)
        vert(p01, c.u0, c.v1, 0f, 0f, 0f, 0f, alpha, k, color, 1f, 0L, 0f)
        vert(p11, c.u1, c.v1, 0f, 0f, 0f, 0f, alpha, k, color, 1f, 0L, 0f)
    }

    /**
     * Text with its baseline vertically centred on [cy] (cap-height centred), anchored per [align] at [x].
     * Returns the drawn width in dp. [maxW] ellipsizes.
     */
    fun text(
        f: Frame, s: String, x: Float, cy: Float, style: TextStyle, color: Long,
        align: Align = Align.LEFT, maxW: Float = Float.MAX_VALUE, z: Float = 0.2f, alpha: Float = 1f, sizeMul: Float = 1f,
    ): Float {
        val a = alpha * f.alpha
        val size = style.size * sizeMul
        val str = if (maxW < Float.MAX_VALUE) atlas.ellipsize(s, size, style.strong, maxW) else s
        val w = atlas.measure(str, size, style.strong)
        if (a <= 0.003f) return w
        var pen = when (align) { Align.LEFT -> x; Align.CENTER -> x - w / 2f; Align.RIGHT -> x - w }
        val baseline = cy + size * CAP_HEIGHT / 2f
        for (c in str) {
            val g = atlas.glyph(style.strong, c) ?: continue
            if (c != ' ') atlasQuad(f, pen + g.left * size, baseline - g.top * size, pen + g.right * size, baseline - g.bottom * size, g.cell, color, a, z)
            pen += g.advance * size
        }
        return w
    }

    fun measure(s: String, style: TextStyle, sizeMul: Float = 1f) = atlas.measure(s, style.size * sizeMul, style.strong)

    /** Icon centred at ([cx],[cy]) with visual size [size] dp. */
    fun icon(f: Frame, name: String, cx: Float, cy: Float, size: Float, color: Long, z: Float = 0.2f, alpha: Float = 1f) {
        val a = alpha * f.alpha
        if (a <= 0.003f) return
        val c = atlas.icon(name) ?: return
        val half = size * GlassAtlas.ICON_QUAD_SCALE / 2f
        atlasQuad(f, cx - half, cy - half, cx + half, cy + half, c, color, a, z)
    }

    /** A world-space strip (e.g. the pointer ray) from [a] to [b], [width] metres wide, facing [toViewer]. */
    fun beam(a: Vec3, b: Vec3, width: Float, colorA: Long, colorB: Long, toViewer: Vec3) {
        val dir = (b - a)
        val side = dir.cross(toViewer).normalized() * (width / 2f)
        ensure(6)
        val big = 1e4f
        fun v(p: Vec3, c: Long, lx: Float) = vert(p, lx, 0f, big, big, 0f, 0f, 0f, GlassShaders.KIND_SHAPE, c, 1f, 0L, 0f)
        v(a - side, colorA, -1f); v(a + side, colorA, 1f); v(b - side, colorB, -1f)
        v(b - side, colorB, -1f); v(a + side, colorA, 1f); v(b + side, colorB, 1f)
    }

    private val signer = com.deskvr.core.render.FrameSignature()
    private var uploadedSignature = 0L
    /** Fingerprint of the vertices uploaded last: unchanged means the glass UI looks the same. */
    var signature = 0L
        private set

    /** Uploads the collected vertices (unless they are the same as last time). Once per frame, before drawing eyes. */
    fun upload() {
        signature = signer.reset().add(count).add(data, count * GlassShaders.STRIDE_FLOATS).value
        if (vbo != 0 && signature == uploadedSignature) return
        uploadedSignature = signature
        if (vbo == 0) { val b = IntArray(1); GLES30.glGenBuffers(1, b, 0); vbo = b[0] }
        upload.clear(); upload.put(data, 0, count * GlassShaders.STRIDE_FLOATS); upload.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, count * GlassShaders.STRIDE_FLOATS * 4, upload, GLES30.GL_STREAM_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    /** Draws vertices [first] until [last] (exclusive) with the glass program. Uniforms must be set by [GlassRenderer]. */
    fun draw(p: GlassShaders.Glass, first: Int, last: Int) {
        val n = last - first
        if (n <= 0 || vbo == 0) return
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        val stride = GlassShaders.STRIDE_FLOATS * 4
        fun attr(loc: Int, size: Int, offFloats: Int) {
            if (loc < 0) return
            GLES30.glEnableVertexAttribArray(loc)
            GLES30.glVertexAttribPointer(loc, size, GLES30.GL_FLOAT, false, stride, offFloats * 4)
        }
        attr(p.aPos, 3, 0); attr(p.aLocal, 2, 3); attr(p.aHalf, 2, 5); attr(p.aParams, 4, 7); attr(p.aFill, 4, 11); attr(p.aStroke, 4, 15)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, first, n)
        for (l in listOf(p.aPos, p.aLocal, p.aHalf, p.aParams, p.aFill, p.aStroke)) if (l >= 0) GLES30.glDisableVertexAttribArray(l)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    fun release() { if (vbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0); vbo = 0 }

    companion object {
        /** Inter's cap height in em (used to centre labels optically). */
        const val CAP_HEIGHT = 0.727f
    }
}
