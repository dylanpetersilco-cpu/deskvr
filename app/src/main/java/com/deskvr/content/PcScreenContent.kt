package com.deskvr.content

import com.deskvr.core.interact.TouchPoint
import com.deskvr.core.screens.ContentFit
import android.view.KeyEvent
import com.deskvr.core.config.PcVideoMode
import com.deskvr.core.input.PcInput
import com.deskvr.core.interact.TouchEvent
import com.deskvr.core.screens.ContentResolution
import com.deskvr.core.stream.StreamPlan
import com.deskvr.gl.Draw
import com.deskvr.net.PcApi
import com.deskvr.net.PcControl
import com.deskvr.net.PcInfo

/**
 * A floating screen showing ONE Windows display (a real monitor or a Virtual Display Driver
 * monitor) or ONE shared app window. Each instance has its own stream, so three of them are three
 * independent Windows desktops, not one desktop mirrored or split.
 *
 * Video: H.264 ([PcVideoContent]) for displays when the companion offers it, falling back to MJPEG
 * ([PcMirrorContent]) automatically. App windows ("window:HWND") are MJPEG only.
 * Input: [PcControl] (click, right-click, drag, wheel, keys), aimed at this display or window.
 * Input only works when "Allow mouse and keyboard" is on in the PC app (off by default).
 */
class PcScreenContent(
    private val api: PcApi,
    source: String,
    private val fps: Int,
    private val kbps: Int,
    mode: PcVideoMode,
    /** What /info said when the screen opened; only a hint now (see [control]). */
    @Suppress("unused") private val controlEnabled: Boolean,
    controlPort: Int,
    override val title: String = PcInfo(emptyList(), false, 0).titleOf(source),
) : ScreenContent, PcScreen {
    /** "monitor:N" or "window:HWND". */
    val source: String = PcInfo.normalizeSource(source)
    private val windowHandle: Long? = this.source.takeIf { it.startsWith("window:") }?.substringAfter(':')?.toLongOrNull()
    override val monitor: Int = PcInfo.monitorOf(this.source) ?: 0
    // Always made (it connects on first use). It used to exist only if /info had already said control
    // was on when the screen was created, so screens restored at start-up, before /info answered, could
    // never click, and ticking "Allow mouse and keyboard" later never reached open screens.
    private val control: PcControl? = PcControl(api, monitor.coerceAtLeast(1), controlPort, windowHandle)

    /** True once the PC refused mouse/keyboard because "Allow mouse and keyboard control" is off there. */
    val controlOff: Boolean get() = control?.refusedOff == true
    @Volatile private var fallbackRequested = false
    // App windows use H.264 too (sharper than MJPEG); a PC that can't falls back to MJPEG by itself.
    private var useVideo = mode != PcVideoMode.MJPEG
    private var active: ScreenContent = makeActive()
    private var draw: Draw? = null
    private var resolution = ContentResolution(1920, 1080)
    private var lastPlan: StreamPlan? = null
    private val scroll = PcInput.ScrollAccumulator()
    /** Flick-to-keep-scrolling after a pinch-drag scroll (web pages and DeX apps do this natively). */
    private val fling = com.deskvr.core.interact.KineticScroll()
    /** Where the wheel is aimed while a fling runs (the point the drag let go at). */
    private var flingU = 0.5f; private var flingV = 0.5f

    /** True while the H.264 path is live (false: MJPEG, by choice, for a window, or after a fallback). */
    val isVideo get() = active is PcVideoContent

    private fun makeActive(): ScreenContent =
        if (useVideo) PcVideoContent(api, monitor, fps, kbps, windowHandle) { fallbackRequested = true }
        else PcMirrorContent(api, source, fps, title)

    override val texture get() = active.texture
    /** Raised when the H.264 content is swapped for MJPEG, whose own count starts again at 0. */
    private var serialBase = 0L
    override val frameSerial: Long get() = active.frameSerial.let { if (it < 0) it else serialBase + it }
    override val contentAspect: Float? get() = active.contentAspect
    @Volatile private var panelAspect = 0f
    override fun setPanelAspect(aspect: Float) { panelAspect = aspect }

    /** Panel point -> Windows point on a letterboxed picture; null on the bars (clamped instead when [clamp]). */
    private fun fit(u: Float, v: Float, clamp: Boolean): Pair<Float, Float>? {
        val ca = contentAspect ?: return u to v
        if (panelAspect <= 0f) return u to v
        ContentFit.toContent(u, v, panelAspect, ca)?.let { return it }
        if (!clamp) return null
        val (sx, sy) = ContentFit.scale(panelAspect, ca)
        return (((u - 0.5f) / sx + 0.5f).coerceIn(0f, 1f)) to (((v - 0.5f) / sy + 0.5f).coerceIn(0f, 1f))
    }

    private fun fit(p: TouchPoint, clamp: Boolean): TouchPoint? = fit(p.u, p.v, clamp)?.let { TouchPoint(it.first, it.second) }
    override val topRowFirst get() = active.topRowFirst
    override val acceptsText get() = control != null

    override fun initGl(draw: Draw, resolution: ContentResolution) {
        this.draw = draw; this.resolution = resolution
        active.initGl(draw, resolution)
        control?.open()
    }

    override fun updateGl(nowMs: Long, inView: Boolean) {
        if (fallbackRequested) {
            fallbackRequested = false
            serialBase += active.frameSerial.coerceAtLeast(0) + 1
            active.releaseGl()
            useVideo = false
            active = makeActive()
            draw?.let { active.initGl(it, resolution) }
            lastPlan?.let { applyPlan(it) }
        }
        active.updateGl(nowMs, inView)
        if (fling.flinging) {
            val (du, dv) = fling.step(android.os.SystemClock.uptimeMillis())
            if (control == null) fling.stop() else scrollDrag(flingU, flingV, du, dv)
        }
    }

    override fun setResolution(resolution: ContentResolution) {
        this.resolution = resolution
        active.setResolution(resolution)
    }

    /** Performance manager: stream size for this screen, or pause while it is long out of view. */
    fun applyPlan(plan: StreamPlan) {
        lastPlan = plan
        when (val a = active) {
            is PcVideoContent -> a.applyPlan(plan)
            is PcMirrorContent -> a.applyPlan(plan)
        }
    }

    /**
     * Taps [h] on the PC after bringing this display's window forward, so what it starts (Wispr Flow)
     * types there. False when there is no control link (PC app not reachable).
     */
    fun hotkey(h: com.deskvr.core.input.Hotkey): Boolean {
        val c = control ?: return false
        c.focusDisplay()
        return c.chord(h.key, h.ctrl, h.alt, h.shift, h.win)
    }

    override fun pointer(action: PointerAction, u0: Float, v0: Float) {
        val c = control ?: return
        val (u, v) = fit(u0, v0, clamp = action != PointerAction.DOWN) ?: return
        when (action) {
            PointerAction.DOWN -> c.down(u, v)
            PointerAction.MOVE -> c.move(u, v)
            PointerAction.UP, PointerAction.CANCEL -> c.up(u, v)
        }
    }

    /** 0 = none, 1 = scrolling (plain drag), 2 = mouse drag (drag after a long press). */
    private var dragMode = 0

    /** Left button held down by a long-press drag (so it can be carried onto another display). */
    val isMouseDragging get() = dragMode == 2 && control != null && windowHandle == null

    /**
     * Set by the scene while a mouse drag from this screen is over ANOTHER Windows display's screen:
     * (display number, u, v). Moves and the release then go to that display, so Windows drags across.
     */
    @Volatile var crossTarget: Triple<Int, Float, Float>? = null

    /** Panel uv (as hit) -> Windows uv on this display's picture, or null on letterbox bars. */
    fun toWindowsUv(u: Float, v: Float): Pair<Float, Float>? = fit(u, v, clamp = false)
    private var lastU = 0f; private var lastV = 0f

    /**
     * Pinches on a PC screen act like a laptop touchpad user expects: pinch-and-release = left click,
     * hold = right click, drag = scroll wheel (drag up to scroll down, like a touchscreen), hold then
     * drag = left-button drag (select text, move windows). A hesitant release cancels a drag.
     */
    override fun touch(ev0: TouchEvent) {
        val c = control ?: return
        // Letterboxed picture: a press on the bars does nothing; drags that leave the picture stick to its edge.
        val ev = when (ev0) {
            is TouchEvent.Down -> TouchEvent.Down(fit(ev0.at, false) ?: return)
            is TouchEvent.Click -> TouchEvent.Click(fit(ev0.at, false) ?: return)
            is TouchEvent.LongPress -> TouchEvent.LongPress(fit(ev0.at, false) ?: return)
            is TouchEvent.LongPressEnd -> TouchEvent.LongPressEnd(fit(ev0.at, true)!!)
            is TouchEvent.DragStart -> TouchEvent.DragStart(fit(ev0.from, true)!!, ev0.afterLongPress)
            is TouchEvent.DragMove -> TouchEvent.DragMove(fit(ev0.at, true)!!)
            is TouchEvent.DragEnd -> TouchEvent.DragEnd(fit(ev0.at, true)!!)
            TouchEvent.Cancel -> ev0
        }
        val now = android.os.SystemClock.uptimeMillis()
        // Any new pinch stops a page that is still gliding, like a finger on a phone screen.
        if (ev is TouchEvent.Down || ev is TouchEvent.Click || ev is TouchEvent.DragStart || ev == TouchEvent.Cancel) fling.stop()
        when (ev) {
            is TouchEvent.Down -> c.move(ev.at.u, ev.at.v)
            is TouchEvent.Click -> c.click(ev.at.u, ev.at.v, PcInput.Button.LEFT)
            is TouchEvent.LongPress -> Unit // no right-click by holding: a held pinch is a left click on release
            is TouchEvent.DragStart -> if (ev.afterLongPress) { dragMode = 2; lastU = ev.from.u; lastV = ev.from.v; c.down(ev.from.u, ev.from.v) } else { dragMode = 1; scroll.reset(); lastU = ev.from.u; lastV = ev.from.v; fling.begin(ev.from.u, ev.from.v, now) }
            is TouchEvent.DragMove -> when (dragMode) {
                2 -> crossTarget?.let { (m, u, v) -> c.moveOn(m, u, v) } ?: run { lastU = ev.at.u; lastV = ev.at.v; c.move(ev.at.u, ev.at.v) }
                1 -> { scrollDrag(ev.at.u, ev.at.v, ev.at.u - lastU, ev.at.v - lastV); lastU = ev.at.u; lastV = ev.at.v; fling.add(ev.at.u, ev.at.v, now) }
                else -> Unit
            }
            is TouchEvent.DragEnd -> {
                if (dragMode == 2) crossTarget?.let { (m, u, v) -> c.upOn(m, u, v) } ?: c.up(ev.at.u, ev.at.v)
                // Let go of a scroll while still moving: the page keeps going and slows down.
                if (dragMode == 1 && fling.release(now)) { flingU = lastU; flingV = lastV }
                dragMode = 0; crossTarget = null; endScroll()
            }
            TouchEvent.Cancel -> {
                // Let go where the pointer last was: releasing at the centre would drop a dragged window there.
                if (dragMode == 2) crossTarget?.let { (m, u, v) -> c.upOn(m, u, v) } ?: c.up(lastU, lastV)
                dragMode = 0; crossTarget = null; endScroll()
            }
            is TouchEvent.LongPressEnd -> Unit
        }
    }

    /** Called when the headset's focus moves to this screen: Windows keyboard focus follows. */
    fun focusOnPc() { control?.focusDisplay() }

    override fun rightClick(u: Float, v: Float) {
        val (fu, fv) = fit(u, v, clamp = false) ?: return
        control?.click(fu, fv, PcInput.Button.RIGHT)
    }

    override fun scrollDrag(u: Float, v: Float, du: Float, dv: Float) {
        val c = control ?: return
        val (dx, dy) = scroll.add(du, dv)
        c.scroll(u, v, dx, dy)
    }

    override fun endScroll() = scroll.reset()

    override fun key(event: KeyEvent) { control?.key(event) }
    override fun text(text: String) { control?.text(text) }

    override fun status(): String? = active.status()

    override val videoLatencyMs: Float get() = (active as? PcVideoContent)?.latencyMs ?: -1f
    override val videoDecodeMs: Float get() = (active as? PcVideoContent)?.decodeMs ?: -1f
    override val videoFps: Float get() = (active as? PcVideoContent)?.measuredFps ?: -1f
    override val videoMbit: Float get() = (active as? PcVideoContent)?.mbit ?: -1f

    override fun diagnostics(): String {
        val video = (active as? PcVideoContent)?.diagnostics()
            ?: if (windowHandle != null) "MJPEG (app window)" else "MJPEG (H.264 unavailable or off)"
        val input = when {
            control == null -> "input off (turn on \"Allow mouse and keyboard\" in the PC app)"
            control.connected -> "input on"
            else -> "input connecting"
        }
        val what = if (windowHandle != null) "Window \"$title\"" else "Display $monitor"
        return "$what · $video · $input"
    }

    override fun releaseGl() {
        active.releaseGl()
        control?.close()
    }
}
