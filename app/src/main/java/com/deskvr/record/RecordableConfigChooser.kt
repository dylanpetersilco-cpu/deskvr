package com.deskvr.record

import android.opengl.GLSurfaceView
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay

/**
 * RGBA 8888 + 16-bit depth for OpenGL ES 3 (what DeskVR always used), preferring a config marked
 * EGL_RECORDABLE_ANDROID so the same GL context can also draw into the video encoder's surface.
 * Falls back to the plain config when the phone offers no recordable one.
 */
class RecordableConfigChooser : GLSurfaceView.EGLConfigChooser {
    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        return pick(egl, display, recordable = true) ?: pick(egl, display, recordable = false)
            ?: throw IllegalArgumentException("No RGBA8888/depth16 OpenGL ES 3 config")
    }

    private fun pick(egl: EGL10, display: EGLDisplay, recordable: Boolean): EGLConfig? {
        val attrs = ArrayList<Int>()
        attrs += listOf(EGL10.EGL_RED_SIZE, 8, EGL10.EGL_GREEN_SIZE, 8, EGL10.EGL_BLUE_SIZE, 8, EGL10.EGL_ALPHA_SIZE, 8,
            EGL10.EGL_DEPTH_SIZE, 16, EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT)
        if (recordable) attrs += listOf(EGL_RECORDABLE_ANDROID, 1)
        attrs += EGL10.EGL_NONE
        val arr = attrs.toIntArray()
        val count = IntArray(1)
        if (!egl.eglChooseConfig(display, arr, null, 0, count) || count[0] <= 0) return null
        val configs = arrayOfNulls<EGLConfig>(count[0])
        if (!egl.eglChooseConfig(display, arr, configs, count[0], count)) return null
        // Exactly 8 bits per channel (eglChooseConfig also returns deeper ones first), least stencil.
        fun attr(c: EGLConfig, a: Int): Int { val v = IntArray(1); egl.eglGetConfigAttrib(display, c, a, v); return v[0] }
        return configs.filterNotNull()
            .filter { attr(it, EGL10.EGL_RED_SIZE) == 8 && attr(it, EGL10.EGL_GREEN_SIZE) == 8 && attr(it, EGL10.EGL_BLUE_SIZE) == 8 && attr(it, EGL10.EGL_ALPHA_SIZE) == 8 }
            .minByOrNull { attr(it, EGL10.EGL_STENCIL_SIZE) * 100 + attr(it, EGL10.EGL_DEPTH_SIZE) }
    }

    companion object {
        private const val EGL_OPENGL_ES3_BIT = 0x40
        private const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}
