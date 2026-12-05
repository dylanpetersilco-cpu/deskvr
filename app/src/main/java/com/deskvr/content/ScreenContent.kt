package com.deskvr.content

import android.view.KeyEvent
import com.deskvr.core.screens.ContentResolution
import com.deskvr.gl.Draw

/** Pointer phases injected at the ray hit point. */
enum class PointerAction { DOWN, MOVE, UP, CANCEL }

/**
 * What a floating screen displays. GL methods run on the GL thread; input methods may be called
 * from the GL thread and must hand work to the right thread themselves.
 */
interface ScreenContent {
    /** TEXTURE_2D with mipmaps, or 0 while nothing has arrived yet. */
    val texture: Int
    /** True if the texture's first row is the TOP of the image (bitmap uploads). */
    val topRowFirst: Boolean
    val title: String
    val currentUrl: String get() = ""
    val canGoBack: Boolean get() = false
    val acceptsText: Boolean get() = true

    fun initGl(draw: Draw, resolution: ContentResolution)
    /** Pull new frames. [inView] false means "update at most ~10 fps". */
    fun updateGl(nowMs: Long, inView: Boolean)
    fun setResolution(resolution: ContentResolution)
    fun pointer(action: PointerAction, u: Float, v: Float)
    fun key(event: KeyEvent)
    fun text(text: String)
    /** Short status line drawn over the screen (connection state etc.), or null. */
    fun status(): String?
    fun goBack() {}
    fun reload() {}
    fun navigate(input: String) {}
    fun releaseGl()
}
