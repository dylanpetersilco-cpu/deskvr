package com.deskvr.room

import android.opengl.GLES30
import android.opengl.Matrix
import com.deskvr.core.math.Vec3
import com.deskvr.core.room.RoomOutline
import com.deskvr.gl.Shaders
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Draws [RoomOutline] as glowing neon lines (RR3): the floor as a faint grid, desk tops bright cyan, walls violet,
 * everything else (a chair, a monitor, a lamp) as magenta wire boxes. Each kind is drawn twice, wide and faint
 * then thin and bright, added on top of the place (additive blending), so it reads as light, not as a solid.
 *
 * The lines are kept in ARCore's world (fixed to the room); [draw] takes the matrix from there into DeskVR's world.
 * Uploaded to the GPU only when [RoomOutline.version] changes. GL thread only.
 */
class RoomOutlineRenderer(private val shaders: Shaders) {
    private val vbo = IntArray(RoomOutline.Kind.entries.size)
    private val counts = IntArray(RoomOutline.Kind.entries.size)
    private var uploaded = -1
    private val mvp = FloatArray(16)

    fun draw(room: RoomOutline, viewProj: FloatArray, arToWorld: FloatArray, alpha: Float, timeS: Float) {
        if (alpha <= 0.01f) return
        if (vbo[0] == 0) GLES30.glGenBuffers(vbo.size, vbo, 0)
        if (uploaded != room.version) upload(room)
        if (counts.all { it == 0 }) return
        Matrix.multiplyMM(mvp, 0, viewProj, 0, arToWorld, 0)
        val p = shaders.color
        GLES30.glUseProgram(p.id)
        GLES30.glUniformMatrix4fv(p.uMvp, 1, false, mvp, 0)
        GLES30.glUniform1f(p.uPointSize, 1f)
        GLES30.glUniform1f(p.uRound, 0f)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)
        // A slow breath, so it reads as alive and you notice it, without flicker.
        val breath = 0.85f + 0.15f * kotlin.math.sin(timeS * 1.6f)
        GLES30.glEnableVertexAttribArray(p.aPos)
        for (k in RoomOutline.Kind.entries) {
            val n = counts[k.ordinal]
            if (n == 0) continue
            val c = COLORS.getValue(k)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[k.ordinal])
            GLES30.glVertexAttribPointer(p.aPos, 3, GLES30.GL_FLOAT, false, 12, 0)
            // Glow: wide and faint, then the bright core.
            GLES30.glLineWidth(GLOW_WIDTH)
            GLES30.glUniform4f(p.uColor, c[0], c[1], c[2], c[3] * 0.22f * alpha * breath)
            GLES30.glDrawArrays(GLES30.GL_LINES, 0, n)
            GLES30.glLineWidth(CORE_WIDTH)
            GLES30.glUniform4f(p.uColor, c[0], c[1], c[2], c[3] * alpha * breath)
            GLES30.glDrawArrays(GLES30.GL_LINES, 0, n)
        }
        GLES30.glDisableVertexAttribArray(p.aPos)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glLineWidth(1f)
        GLES30.glDepthMask(true)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
    }

    private fun upload(room: RoomOutline) {
        uploaded = room.version
        val lines = room.lines()
        for (k in RoomOutline.Kind.entries) {
            val pts = lines[k].orEmpty()
            counts[k.ordinal] = pts.size
            val b = ByteBuffer.allocateDirect(maxOf(1, pts.size) * 12).order(ByteOrder.nativeOrder()).asFloatBuffer()
            for (v in pts) b.put(v.x).put(v.y).put(v.z)
            b.position(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo[k.ordinal])
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, maxOf(1, pts.size) * 12, b, GLES30.GL_DYNAMIC_DRAW)
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    fun release() {
        if (vbo[0] != 0) GLES30.glDeleteBuffers(vbo.size, vbo, 0)
        onContextLost()
    }

    fun onContextLost() { vbo.fill(0); counts.fill(0); uploaded = -1 }

    companion object {
        const val GLOW_WIDTH = 6f
        const val CORE_WIDTH = 2f
        private val COLORS = mapOf(
            RoomOutline.Kind.FLOOR to floatArrayOf(0.20f, 0.85f, 1.00f, 0.35f),
            RoomOutline.Kind.TABLE to floatArrayOf(0.25f, 1.00f, 0.95f, 0.95f),
            RoomOutline.Kind.WALL to floatArrayOf(0.62f, 0.45f, 1.00f, 0.55f),
            RoomOutline.Kind.CEILING to floatArrayOf(0.62f, 0.45f, 1.00f, 0.30f),
            RoomOutline.Kind.OBJECT to floatArrayOf(1.00f, 0.30f, 0.85f, 0.90f),
        )

        /**
         * The matrix from ARCore's world into DeskVR's, built from three points [toWorld] maps (it is a turn about
         * the vertical plus a shift). False if the mapping isn't known yet (no ARCore position yet).
         */
        fun arToWorldMatrix(toWorld: (Vec3) -> Vec3?, out: FloatArray): Boolean {
            val o = toWorld(Vec3.ZERO) ?: return false
            val x = (toWorld(Vec3(1f, 0f, 0f)) ?: return false) - o
            val y = (toWorld(Vec3(0f, 1f, 0f)) ?: return false) - o
            val z = (toWorld(Vec3(0f, 0f, 1f)) ?: return false) - o
            out[0] = x.x; out[1] = x.y; out[2] = x.z; out[3] = 0f
            out[4] = y.x; out[5] = y.y; out[6] = y.z; out[7] = 0f
            out[8] = z.x; out[9] = z.y; out[10] = z.z; out[11] = 0f
            out[12] = o.x; out[13] = o.y; out[14] = o.z; out[15] = 1f
            return true
        }
    }
}
