package com.deskvr.room

import android.opengl.GLES30
import android.opengl.Matrix
import android.util.Log
import com.deskvr.core.math.Quat
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.WorldRect
import com.deskvr.gl.Draw
import com.deskvr.gl.GlUtil
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Your real room, as a 360 degree backdrop for the third-person camera. The phone's camera only ever sees
 * what is in front of you, and the floating camera looks at the room from somewhere else, so the camera
 * picture can't simply be shown. Instead every few frames the live camera picture is painted into a cube
 * map at the direction you are looking, so the room fills in as you look around and stays live where you
 * are looking. The third-person view draws it behind everything.
 *
 * It is a backdrop at a distance (no depth), so it is right for the far walls and approximate up close;
 * parts of the room you have never looked at stay empty and show the plain backdrop behind.
 *
 * GL thread only. Allocated only while the floating camera is in the room (about 24 MB).
 */
class RoomPanorama {
    private var cube = 0
    private var fbo = 0
    private var prog = 0
    private var aPos = -1; private var uInv = -1; private var uCube = -1
    private var frame = 0
    var hasContent = false
        private set
    private val faceMvp = FloatArray(16)
    private val mvp = FloatArray(16)
    private val headRot = FloatArray(16)
    private val quad = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }

    val allocated: Boolean get() = cube != 0

    private fun alloc() {
        cube = GlUtil.genTexture()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, cube)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_CUBE_MAP, 1, GLES30.GL_RGBA8, SIZE, SIZE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        for (p in intArrayOf(GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_TEXTURE_WRAP_R))
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, p, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, 0)
        fbo = IntArray(1).also { GLES30.glGenFramebuffers(1, it, 0) }[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        for (f in 0 until 6) {
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_CUBE_MAP_POSITIVE_X + f, cube, 0)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        prog = GlUtil.program(VS, FS)
        aPos = GLES30.glGetAttribLocation(prog, "aPos")
        uInv = GLES30.glGetUniformLocation(prog, "uInvViewProj")
        uCube = GLES30.glGetUniformLocation(prog, "uCube")
        hasContent = false
        Log.i(TAG, "Room backdrop: ${SIZE}x$SIZE cube map")
    }

    /**
     * Paints the camera picture into the faces you are looking toward (every [EVERY_N_FRAMES] frames). Call
     * before the eyes are drawn; leaves the default framebuffer bound. [passRect] is the camera picture's
     * head-locked rectangle (as the passthrough draws it), [headQ] your head's turn.
     */
    fun capture(draw: Draw, oesTexture: Int, texMatrix: FloatArray, passRect: WorldRect, headQ: Quat) {
        if (++frame % EVERY_N_FRAMES != 0) return
        if (cube == 0) alloc()
        val fwd = headQ.forward()
        headQ.toMatrix(headRot)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glViewport(0, 0, SIZE, SIZE)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        for (f in 0 until 6) {
            val b = FACES[f]
            // Only faces the camera picture can reach (it is about 70 degrees wide around where you look).
            if (fwd.x * b[0] + fwd.y * b[1] + fwd.z * b[2] < -0.1f) continue
            GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_CUBE_MAP_POSITIVE_X + f, cube, 0)
            faceMatrix(b, faceMvp)
            Matrix.multiplyMM(mvp, 0, faceMvp, 0, headRot, 0)
            draw.texturedRect(passRect, oesTexture, oes = true, alpha = 1f, texMatrix = texMatrix, vFlip = false, mvp = mvp)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glEnable(GLES30.GL_BLEND)
        hasContent = true
    }

    /** Draws the backdrop over the whole view (blended: never-seen parts stay see-through). No depth. */
    fun draw(invViewProj: FloatArray) {
        if (cube == 0 || !hasContent) return
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glUseProgram(prog)
        GLES30.glUniformMatrix4fv(uInv, 1, false, invViewProj, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, cube)
        GLES30.glUniform1i(uCube, 0)
        quad.position(0)
        GLES30.glEnableVertexAttribArray(aPos)
        GLES30.glVertexAttribPointer(aPos, 2, GLES30.GL_FLOAT, false, 8, quad)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(aPos)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, 0)
    }

    fun release() {
        if (cube != 0) GlUtil.deleteTexture(cube)
        if (fbo != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
        if (prog != 0) GLES30.glDeleteProgram(prog)
        cube = 0; fbo = 0; prog = 0; hasContent = false
    }

    /** The GL context is gone: forget the handles without deleting them. */
    fun onContextLost() { cube = 0; fbo = 0; prog = 0; hasContent = false }

    companion object {
        private const val TAG = "DeskVR-Room"
        const val SIZE = 1024
        const val EVERY_N_FRAMES = 4

        /** Per face: major axis, +s, +t (OpenGL cube map convention, same table as the environment bake). */
        private val FACES = arrayOf(
            floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, -1f, 0f),
            floatArrayOf(-1f, 0f, 0f, 0f, 0f, 1f, 0f, -1f, 0f),
            floatArrayOf(0f, 1f, 0f, 1f, 0f, 0f, 0f, 0f, 1f),
            floatArrayOf(0f, -1f, 0f, 1f, 0f, 0f, 0f, 0f, -1f),
            floatArrayOf(0f, 0f, 1f, 1f, 0f, 0f, 0f, -1f, 0f),
            floatArrayOf(0f, 0f, -1f, -1f, 0f, 0f, 0f, -1f, 0f),
        )

        /**
         * World direction -> clip space for one face, column-major: x = d.S, y = d.T, w = d.M, so a direction
         * lands at (s, t) = (d.S / d.M, d.T / d.M) of the face, exactly where the bake shader's
         * vDir = M + s*S + t*T puts it. Directions behind the face (w < 0) are clipped.
         */
        fun faceMatrix(b: FloatArray, out: FloatArray) {
            java.util.Arrays.fill(out, 0f)
            out[0] = b[3]; out[4] = b[4]; out[8] = b[5]
            out[1] = b[6]; out[5] = b[7]; out[9] = b[8]
            out[3] = b[0]; out[7] = b[1]; out[11] = b[2]
        }

        private const val VS = """#version 300 es
in vec2 aPos;
uniform mat4 uInvViewProj;
out vec3 vDir;
void main() {
    vec4 far = uInvViewProj * vec4(aPos, 1.0, 1.0);
    vec4 near = uInvViewProj * vec4(aPos, -1.0, 1.0);
    vDir = far.xyz / far.w - near.xyz / near.w;
    gl_Position = vec4(aPos, 0.999, 1.0);
}"""

        private const val FS = """#version 300 es
precision highp float;
in vec3 vDir;
uniform samplerCube uCube;
out vec4 o;
void main() {
    vec4 c = texture(uCube, normalize(vDir));
    o = vec4(c.rgb * 0.92, c.a);
}"""
    }
}
