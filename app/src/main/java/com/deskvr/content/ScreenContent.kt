package com.deskvr.content

import android.view.KeyEvent
import com.deskvr.core.interact.TouchEvent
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
    /**
     * Goes up each time the picture in [texture] changes (GL thread). The view is drawn again only when
     * something changed (FrameGate), so a content must count every new picture. Negative: not counted,
     * then a new picture is assumed on every frame.
     */
    val frameSerial: Long get() = -1L
    val currentUrl: String get() = ""
    val canGoBack: Boolean get() = false
    val acceptsText: Boolean get() = true
    /**
     * Width/height of a picture with a fixed shape (a Windows display or window), or null when the
     * content fills whatever shape the panel has (web pages reflow). A fixed picture on a freeform-resized
     * panel is letterboxed, never stretched.
     */
    val contentAspect: Float? get() = null
    /** The panel's current width/height, so touches on a letterboxed picture land on the right pixel. */
    fun setPanelAspect(aspect: Float) {}

    fun initGl(draw: Draw, resolution: ContentResolution)
    /** Pull new frames. [inView] false means "update at most ~10 fps". */
    fun updateGl(nowMs: Long, inView: Boolean)
    fun setResolution(resolution: ContentResolution)
    fun pointer(action: PointerAction, u: Float, v: Float)

    /**
     * A pinch from the hand on this screen. The default behaves like a touchscreen: finger down on
     * pinch, moves while dragging, finger up on release. A hesitant release ([TouchEvent.Cancel])
     * cancels so nothing is clicked by accident.
     */
    fun touch(ev: TouchEvent) {
        // The finger goes down only when the pinch is released (a tap) or starts to drag. Pressing it on
        // pinch-down made every held pinch an Android long press, and Dylan holds pinches for seconds, so
        // nothing ever clicked on web or DeX screens (12 Dec goggles log).
        when (ev) {
            is TouchEvent.Down -> Unit
            is TouchEvent.DragStart -> { pointer(PointerAction.DOWN, ev.from.u, ev.from.v); pointer(PointerAction.MOVE, ev.from.u, ev.from.v) }
            is TouchEvent.DragMove -> pointer(PointerAction.MOVE, ev.at.u, ev.at.v)
            is TouchEvent.DragEnd -> pointer(PointerAction.UP, ev.at.u, ev.at.v)
            is TouchEvent.Click -> { pointer(PointerAction.DOWN, ev.at.u, ev.at.v); pointer(PointerAction.UP, ev.at.u, ev.at.v) }
            is TouchEvent.LongPressEnd -> pointer(PointerAction.UP, ev.at.u, ev.at.v)
            is TouchEvent.LongPress -> Unit
            TouchEvent.Cancel -> pointer(PointerAction.CANCEL, 0.5f, 0.5f)
        }
    }
    fun key(event: KeyEvent)
    fun text(text: String)
    /** Short status line drawn over the screen (connection state etc.), or null. */
    fun status(): String?
    fun goBack() {}
    fun reload() {}
    fun navigate(input: String) {}
    fun releaseGl()
}
