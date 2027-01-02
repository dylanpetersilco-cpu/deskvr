package com.deskvr.record

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.view.Surface

/**
 * The encoder's input [Surface] as a second EGL window surface on the headset's own GL context, so the
 * recording view is drawn by the same renderer, on the same thread, with the same textures (camera
 * picture, PC screens, hands). Create, draw and release only on the GL thread.
 */
class EncoderSurface(surface: Surface) {
    private val display = EGL14.eglGetCurrentDisplay()
    private val context = EGL14.eglGetCurrentContext()
    private val eglSurface: EGLSurface

    init {
        check(display != EGL14.EGL_NO_DISPLAY && context != EGL14.EGL_NO_CONTEXT) { "no GL context" }
        // The same config the context was made with (VrActivity asks for a recordable one).
        val id = IntArray(1)
        EGL14.eglQueryContext(display, context, EGL14.EGL_CONFIG_ID, id, 0)
        val configs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        EGL14.eglChooseConfig(display, intArrayOf(EGL14.EGL_CONFIG_ID, id[0], EGL14.EGL_NONE), 0, configs, 0, 1, n, 0)
        val config = configs[0] ?: throw IllegalStateException("GL config ${id[0]} not found")
        eglSurface = EGL14.eglCreateWindowSurface(display, config, surface, intArrayOf(EGL14.EGL_NONE), 0)
        if (eglSurface == EGL14.EGL_NO_SURFACE) throw IllegalStateException("EGL refused the encoder surface (0x${Integer.toHexString(EGL14.eglGetError())})")
    }

    /**
     * Makes the encoder surface current, runs [draw] (into framebuffer 0, the encoder's picture), stamps
     * it with [timeNs] and hands it to the encoder, then puts the headset's own surface back.
     * Returns false if EGL refused (the recording should stop).
     */
    fun frame(timeNs: Long, draw: () -> Unit): Boolean {
        val prevDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        val prevRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
        if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) return false
        var ok = true
        try {
            draw()
            EGLExt.eglPresentationTimeANDROID(display, eglSurface, timeNs)
            ok = EGL14.eglSwapBuffers(display, eglSurface)
        } finally {
            EGL14.eglMakeCurrent(display, prevDraw, prevRead, context)
        }
        return ok
    }

    fun release() {
        EGL14.eglDestroySurface(display, eglSurface)
    }
}
