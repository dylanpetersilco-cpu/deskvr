package com.deskvr.content

import android.view.KeyEvent
import com.deskvr.core.config.PcVideoMode
import com.deskvr.core.input.PcInput
import com.deskvr.core.screens.ContentResolution
import com.deskvr.gl.Draw
import com.deskvr.net.PcApi
import com.deskvr.net.PcControl

/**
 * A floating screen showing ONE Windows display (a real monitor or a Virtual Display Driver
 * monitor). Each instance has its own video stream, so three of them are three independent
 * Windows desktops, not one desktop mirrored or split.
 *
 * Video: H.264 ([PcVideoContent]) when the companion offers it, falling back to MJPEG
 * ([PcMirrorContent]) automatically. Input: [PcControl] (left/right click, drag, wheel, keys).
 */
class PcScreenContent(
    private val api: PcApi,
    override val monitor: Int,
    private val fps: Int,
    private val kbps: Int,
    mode: PcVideoMode,
    controlEnabled: Boolean,
    controlPort: Int,
) : ScreenContent, PcScreen {
    override val title = "PC display $monitor"
    private val control: PcControl? = if (controlEnabled) PcControl(api, monitor, controlPort) else null
    @Volatile private var fallbackRequested = false
    private var useVideo = mode != PcVideoMode.MJPEG
    private var active: ScreenContent = makeActive()
    private var draw: Draw? = null
    private var resolution = ContentResolution(1920, 1080)
    private val scroll = PcInput.ScrollAccumulator()

    private fun makeActive(): ScreenContent =
        if (useVideo) PcVideoContent(api, monitor, fps, kbps) { fallbackRequested = true }
        else PcMirrorContent(api, monitor, fps, controlEnabled = false, controlPort = 0)

    override val texture get() = active.texture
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
            active.releaseGl()
            useVideo = false
            active = makeActive()
            draw?.let { active.initGl(it, resolution) }
        }
        active.updateGl(nowMs, inView)
    }

    override fun setResolution(resolution: ContentResolution) {
        this.resolution = resolution
        active.setResolution(resolution)
    }

    override fun pointer(action: PointerAction, u: Float, v: Float) {
        val c = control ?: return
        when (action) {
            PointerAction.DOWN -> c.down(u, v)
            PointerAction.MOVE -> c.move(u, v)
            PointerAction.UP, PointerAction.CANCEL -> c.up(u, v)
        }
    }

    override fun rightClick(u: Float, v: Float) { control?.click(u, v, PcInput.Button.RIGHT) }

    override fun scrollDrag(u: Float, v: Float, du: Float, dv: Float) {
        val c = control ?: return
        val (dx, dy) = scroll.add(du, dv)
        c.scroll(u, v, dx, dy)
    }

    override fun endScroll() = scroll.reset()

    override fun key(event: KeyEvent) { control?.key(event) }
    override fun text(text: String) { control?.text(text) }

    override fun status(): String? = active.status()

    override fun diagnostics(): String {
        val video = (active as? PcVideoContent)?.diagnostics() ?: "MJPEG (H.264 unavailable or off)"
        val input = when {
            control == null -> "input off (allow_control in the PC's config.json)"
            control.connected -> "input on"
            else -> "input connecting"
        }
        return "Display $monitor · $video · $input"
    }

    override fun releaseGl() {
        active.releaseGl()
        control?.close()
    }
}
