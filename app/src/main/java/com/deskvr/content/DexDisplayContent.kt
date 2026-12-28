package com.deskvr.content

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import com.deskvr.core.dex.DexDisplaySpec
import com.deskvr.core.dex.DexTouch
import com.deskvr.core.screens.ContentFit
import com.deskvr.core.screens.ContentResolution
import com.deskvr.dex.DexBridge
import com.deskvr.dex.IDexService
import com.deskvr.gl.Draw
import com.deskvr.gl.GlUtil
import com.deskvr.gl.TextureCopier
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * DeX mode: one of the phone's own virtual displays as a screen in the headset, either the desktop
 * (apps open on it in windows) or a single app in its own floating window.
 *
 * The display draws straight into this screen's SurfaceTexture (made by the DeX helper with the
 * Surface handed over the binder: no copies, no encoding, nothing leaves the phone), and the GL thread
 * copies new frames into a mipmapped texture like the PC screens do. Pinches are a finger on that
 * display (tap, long press and drag-to-scroll are the app's own touch handling), and keys and text
 * go to it too.
 *
 * The display outlives this object: when the GL context is recreated (VR paused and resumed) the
 * same display is given the new Surface, so the apps on it keep their state. [close] removes it.
 */
class DexDisplayContent(
    private val context: Context,
    /** The screen's id in the scene: the key for "this screen's display". */
    private val screenId: Int,
    private val spec: DexDisplaySpec,
    private val desktop: Boolean,
    /** App to open on the display when it is first made ("package/activity"), or null. */
    private val component: String?,
    override val title: String,
    /** Called (helper thread) with a message for the person: an app didn't open, etc. */
    private val onNotice: (String) -> Unit,
    /** The phone screen: shows the phone's home screen (Android's Home on this display) once it is made. */
    private val phone: Boolean = false,
) : ScreenContent {
    override val topRowFirst = false
    override val texture: Int get() = if (hasFrame) copier?.texture ?: 0 else 0
    override val contentAspect: Float get() = spec.aspect
    override val canGoBack: Boolean get() = displayId >= 0
    override val acceptsText: Boolean get() = displayId >= 0

    private var oesTex = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    private var copier: TextureCopier? = null
    private val texMatrix = FloatArray(16)
    private val frameAvailable = AtomicBoolean(false)
    @Volatile private var hasFrame = false
    /** A picture was taken from the display but not copied yet (it arrived while the screen was out of view). */
    private var copyPending = false
    override var frameSerial = 0L
        private set
    @Volatile private var statusText: String? = "Starting the phone display…"
    @Volatile private var panelAspect = 0f
    @Volatile private var downTime = 0L
    @Volatile private var released = false
    /** Times in a row the display was made again after the helper died (reset once one works). */
    @Volatile private var rebuilds = 0
    private val onHelperLost: () -> Unit = { helperLost() }

    /** The phone display this screen shows, or -1 before the helper made it. */
    val displayId: Int get() = live[screenId] ?: -1

    override fun setPanelAspect(aspect: Float) { panelAspect = aspect }

    override fun initGl(draw: Draw, resolution: ContentResolution) {
        oesTex = GlUtil.genOesTexture()
        val st = SurfaceTexture(oesTex)
        st.setDefaultBufferSize(spec.width, spec.height)
        st.setOnFrameAvailableListener { frameAvailable.set(true) }
        surfaceTexture = st
        val s = Surface(st)
        surface = s
        copier = TextureCopier(draw)
        released = false
        DexBridge.addHelperLostListener(onHelperLost)
        DexBridge.connect(context) { svc -> attach(svc, s) }
    }

    /**
     * The helper process died (Shizuku restarted, Android killed it): this screen's display and its apps
     * went with it. Forget the dead display number and make a new display on the same Surface, a few
     * times at most, so the screen comes back instead of staying black.
     */
    private fun helperLost() {
        if (released) return
        live.remove(screenId)
        hasFrame = false
        if (rebuilds >= MAX_REBUILDS) {
            statusText = "The phone helper keeps stopping. Check Shizuku is running, then close this screen and open it again."
            return
        }
        rebuilds++
        statusText = "The phone helper stopped. Reconnecting…"
        val s = surface ?: return
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (!released && surface === s) DexBridge.connect(context) { svc -> attach(svc, s) }
        }, REBUILD_DELAY_MS)
    }

    /** Helper thread: make (or reconnect) this screen's display and open its app. */
    private fun attach(svc: IDexService?, s: Surface) {
        if (released) return
        if (svc == null) {
            pending.clear()
            if (phone) {
                statusText = "Your phone screen needs the Shizuku helper: ${DexBridge.status}"
                onNotice("The phone screen needs Shizuku running. Open Shizuku on the phone and start it (needed again after every phone restart).")
                return
            }
            statusText = "Android apps need the Shizuku helper: ${DexBridge.status}"
            onNotice("Android apps need Shizuku running. Browser, Claude and YouTube still open as DeskVR web screens.")
            return
        }
        try {
            val existing = live[screenId]
            if (existing != null) {
                svc.setSurface(existing, s)
                statusText = null
                runPending(svc, existing)
                return
            }
            // The phone screen gets system decorations like the desktop: that is what gives it a home screen.
            val id = svc.createDisplay(if (phone) "DeskVR phone" else if (desktop) "DeskVR desktop" else "DeskVR $title",
                spec.width, spec.height, spec.dpi, s, desktop || phone)
            if (id < 0) { statusText = "The phone refused the display: ${svc.lastError()}"; return }
            if (released) { svc.releaseDisplay(id); return }
            live[screenId] = id
            statusText = if (desktop || phone) null else "Opening $title…"
            Log.i(TAG, "Screen $screenId shows phone display $id (${spec.width}x${spec.height}, desktop=$desktop)")
            if (component != null) {
                val why = svc.launchApp(id, component, desktop && DexBridge.freeformSupported(context))
                if (why.isNotEmpty()) { statusText = "$title didn't open: $why"; onNotice("$title didn't open: $why") }
            }
            if (phone) pressHome(svc, id)
            runPending(svc, id)
        } catch (e: Exception) {
            statusText = "The DeX helper stopped (${e.message?.take(60)})"
            Log.w(TAG, "attach failed: ${e.message}")
        }
    }

    /** Opens another app on this display (desktop: in a new window). Waits for the display if it is still being made. */
    fun launch(component: String, label: String) = call(queue = true) { svc, id ->
        val why = svc.launchApp(id, component, desktop && DexBridge.freeformSupported(context))
        if (why.isNotEmpty()) onNotice("$label didn't open: $why")
    }

    /** Opens a web address in the phone's browser on this display. */
    fun openUrl(url: String, label: String) = call(queue = true) { svc, id ->
        val why = svc.openUrl(id, url, desktop && DexBridge.freeformSupported(context))
        if (why.isNotEmpty()) onNotice("$label didn't open: $why")
    }

    override fun updateGl(nowMs: Long, inView: Boolean) {
        val st = surfaceTexture ?: return
        try {
            // The copy waits until the screen is looked at: an app that then stands still draws no newer picture.
            if (frameAvailable.getAndSet(false)) { st.updateTexImage(); copyPending = true }
            if (!copyPending || (!inView && hasFrame)) return
            st.getTransformMatrix(texMatrix)
            copier?.ensure(spec.width, spec.height)
            copier?.copy(oesTex, texMatrix)
            if (!hasFrame) rebuilds = 0 // the display works again
            hasFrame = true
            copyPending = false
            frameSerial++
            if (statusText?.startsWith("Opening") == true || statusText?.startsWith("Starting") == true) statusText = null
        } catch (e: Exception) {
            Log.w(TAG, "updateTexImage failed: ${e.message}")
        }
    }

    override fun setResolution(resolution: ContentResolution) = Unit

    /** Panel point -> display pixel on the letterboxed picture; null on the bars (clamped while a finger is down). */
    private fun toPixel(u: Float, v: Float, clamp: Boolean): Pair<Float, Float>? {
        var cu = u; var cv = v
        if (panelAspect > 0f) {
            val inside = ContentFit.toContent(u, v, panelAspect, spec.aspect)
            if (inside != null) { cu = inside.first; cv = inside.second }
            else if (!clamp) return null
            else { val (sx, sy) = ContentFit.scale(panelAspect, spec.aspect); cu = (u - 0.5f) / sx + 0.5f; cv = (v - 0.5f) / sy + 0.5f }
        }
        return DexTouch.toPixel(cu, cv, spec)
    }

    override fun pointer(action: PointerAction, u: Float, v: Float) {
        val (x, y) = toPixel(u, v, clamp = action != PointerAction.DOWN) ?: return
        val a = when (action) {
            PointerAction.DOWN -> { downTime = SystemClock.uptimeMillis(); MotionEvent.ACTION_DOWN }
            PointerAction.MOVE -> MotionEvent.ACTION_MOVE
            PointerAction.UP -> MotionEvent.ACTION_UP
            PointerAction.CANCEL -> MotionEvent.ACTION_CANCEL
        }
        if (a != MotionEvent.ACTION_DOWN && downTime == 0L) return
        val dt = downTime
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) downTime = 0L
        call { svc, id -> svc.touch(id, a, x, y, dt) }
    }

    override fun key(event: KeyEvent) = call { svc, id ->
        svc.key(id, event.action, event.keyCode, event.metaState, event.repeatCount, event.downTime)
    }

    override fun text(text: String) = call { svc, id -> svc.text(id, text) }

    /** Android's Back for this display. */
    override fun goBack() {
        val t = SystemClock.uptimeMillis()
        call { svc, id ->
            svc.key(id, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0, 0, t)
            svc.key(id, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0, 0, t)
        }
    }

    /** Android's Home for this display: the phone's home screen, where the phone's launcher supports a second screen. */
    fun goHome() = call { svc, id -> pressHome(svc, id) }

    private fun pressHome(svc: IDexService, id: Int) {
        val t = SystemClock.uptimeMillis()
        svc.key(id, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HOME, 0, 0, t)
        svc.key(id, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_HOME, 0, 0, t)
    }

    override fun status(): String? = statusText

    /** Launches asked for before the display exists; run once it does. */
    private val pending = java.util.concurrent.ConcurrentLinkedQueue<(IDexService, Int) -> Unit>()

    private fun call(queue: Boolean = false, block: (IDexService, Int) -> Unit) {
        val svc = DexBridge.service
        if (svc == null) { if (queue) pending.add(block); return }
        DexBridge.worker.execute {
            val id = live[screenId]
            if (id == null) { if (queue) pending.add(block); return@execute }
            try { block(svc, id) } catch (e: Exception) { Log.w(TAG, "DeX call failed: ${e.message}") }
        }
    }

    /** Helper thread, display just made or reconnected: run what was waiting for it. */
    private fun runPending(svc: IDexService, id: Int) {
        while (true) {
            val b = pending.poll() ?: break
            try { b(svc, id) } catch (e: Exception) { Log.w(TAG, "DeX call failed: ${e.message}") }
        }
    }

    /** The screen was closed: remove its display (the apps on it close too). */
    fun close() {
        released = true
        DexBridge.removeHelperLostListener(onHelperLost)
        val svc = DexBridge.service
        DexBridge.worker.execute {
            val id = live.remove(screenId) ?: return@execute
            try { svc?.releaseDisplay(id) } catch (_: Exception) {}
        }
    }

    override fun releaseGl() {
        released = true
        DexBridge.removeHelperLostListener(onHelperLost)
        // GL context going away: stop drawing into the old Surface but keep the display and its apps.
        val svc = DexBridge.service
        DexBridge.worker.execute {
            val id = live[screenId] ?: return@execute
            try { svc?.setSurface(id, null) } catch (_: Exception) {}
        }
        copier?.release(); copier = null
        surface?.release(); surface = null
        surfaceTexture?.release(); surfaceTexture = null
        GlUtil.deleteTexture(oesTex); oesTex = 0
        hasFrame = false; copyPending = false
    }

    companion object {
        private const val TAG = "DeskVR-Dex"
        private const val MAX_REBUILDS = 3
        private const val REBUILD_DELAY_MS = 1500L
        /** Screen id -> phone display id, for every display alive in this DeskVR process. */
        private val live = ConcurrentHashMap<Int, Int>()

        /** Leaving VR: forget all displays (the helper is stopped right after and removes them). */
        fun forgetAll() = live.clear()
    }
}
