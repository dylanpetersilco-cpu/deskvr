package com.deskvr.content

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.inputmethod.EditorInfo
import com.deskvr.core.perf.UpdateThrottle
import com.deskvr.core.screens.ContentResolution
import com.deskvr.gl.Draw
import com.deskvr.gl.GlUtil
import com.deskvr.gl.TextureCopier
import org.mozilla.geckoview.GeckoDisplay
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings

/** One GeckoRuntime per process (GeckoView requirement). Main thread only. */
object Gecko {
    private var runtime: GeckoRuntime? = null
    fun runtime(context: Context): GeckoRuntime =
        runtime ?: GeckoRuntime.create(context.applicationContext).also { runtime = it }
}

/**
 * A web page rendered by GeckoView into a SurfaceTexture -> OES texture -> mipmapped 2D copy.
 * GeckoView is used instead of Android WebView because Google blocks sign-in in embedded WebViews;
 * GeckoView is the Firefox engine and identifies as Firefox (no user-agent spoofing is done).
 */
class GeckoContent(
    private val context: Context,
    private val startUrl: String,
    override val title: String,
) : ScreenContent {
    private val main = Handler(Looper.getMainLooper())
    private var session: GeckoSession? = null
    private var display: GeckoDisplay? = null

    private var oesTex = 0
    private var surfaceTexture: SurfaceTexture? = null
    @Volatile private var surface: Surface? = null
    private var copier: TextureCopier? = null
    @Volatile private var frameAvailable = false
    private var res = ContentResolution(1920, 1080)
    private val throttle = UpdateThrottle(100)
    private val texMatrix = FloatArray(16)
    private var downTime = 0L
    /** When pointer(DOWN) was called (GL thread), to time the matching UP. */
    private var downCallMs = 0L
    private var hasFrame = false
    override var frameSerial = 0L
        private set

    @Volatile override var currentUrl: String = startUrl
        private set
    @Volatile override var canGoBack: Boolean = false
        private set
    @Volatile private var loading = true
    @Volatile private var pageTitle: String = ""

    override val texture: Int get() = if (hasFrame) copier?.texture ?: 0 else 0
    override val topRowFirst = false

    override fun initGl(draw: Draw, resolution: ContentResolution) {
        res = resolution
        oesTex = GlUtil.genOesTexture()
        val st = SurfaceTexture(oesTex)
        st.setDefaultBufferSize(res.width, res.height)
        st.setOnFrameAvailableListener({ frameAvailable = true }, main)
        surfaceTexture = st
        val s = Surface(st)
        surface = s
        copier = TextureCopier(draw).also { it.ensure(res.width, res.height) }
        val w = res.width; val h = res.height
        main.post { openSession(s, w, h) }
    }

    private fun openSession(s: Surface, w: Int, h: Int) {
        if (surface !== s) return // the screen was closed before the page could open
        val settings = GeckoSessionSettings.Builder()
            .usePrivateMode(false)
            .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
            .build()
        val gs = GeckoSession(settings)
        gs.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) { currentUrl = url; loading = true }
            override fun onPageStop(session: GeckoSession, success: Boolean) { loading = false }
        }
        gs.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) { pageTitle = title ?: "" }
        }
        gs.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) { this@GeckoContent.canGoBack = canGoBack }
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                // Pop-ups / target=_blank open in this same screen.
                session.loadUri(uri)
                return null
            }
        }
        gs.open(Gecko.runtime(context))
        gs.setActive(true)
        gs.setFocused(true)
        val d = gs.acquireDisplay()
        d.surfaceChanged(GeckoDisplay.SurfaceInfo.Builder(s).size(w, h).build())
        gs.loadUri(currentUrl)
        session = gs
        display = d
    }

    override fun updateGl(nowMs: Long, inView: Boolean) {
        if (!frameAvailable || !throttle.shouldUpdate(inView, nowMs)) return
        val st = surfaceTexture ?: return
        frameAvailable = false
        try {
            st.updateTexImage()
            st.getTransformMatrix(texMatrix)
            // Resized here, not in setResolution: a resized copy is empty until the page draws again (a black blink).
            copier?.ensure(res.width, res.height)
            copier?.copy(oesTex, texMatrix)
            hasFrame = true
            frameSerial++
        } catch (e: Exception) {
            Log.w(TAG, "updateTexImage failed: ${e.message}")
        }
    }

    override fun setResolution(resolution: ContentResolution) {
        if (resolution == res) return
        res = resolution
        surfaceTexture?.setDefaultBufferSize(res.width, res.height)
        val s = surface ?: return
        val w = res.width; val h = res.height
        main.post { display?.surfaceChanged(GeckoDisplay.SurfaceInfo.Builder(s).size(w, h).build()) }
    }

    override fun pointer(action: PointerAction, u: Float, v: Float) {
        val px = u.coerceIn(0f, 1f) * res.width
        val py = v.coerceIn(0f, 1f) * res.height
        val send = Runnable {
            val pzc = session?.panZoomController ?: return@Runnable
            val now = SystemClock.uptimeMillis()
            val a = when (action) {
                PointerAction.DOWN -> { downTime = now; MotionEvent.ACTION_DOWN }
                PointerAction.MOVE -> MotionEvent.ACTION_MOVE
                PointerAction.UP -> MotionEvent.ACTION_UP
                PointerAction.CANCEL -> MotionEvent.ACTION_CANCEL
            }
            // A finger, like a real touchscreen (the bare obtain() leaves the tool type unknown).
            val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
            val coords = arrayOf(MotionEvent.PointerCoords().apply { x = px; y = py; pressure = 1f; size = 0.05f })
            val ev = MotionEvent.obtain(downTime, now, a, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            pzc.onTouchEvent(ev)
            if (a != MotionEvent.ACTION_MOVE) android.util.Log.i("DeskVR-Web", "touch ${MotionEvent.actionToString(a)} at %.0f,%.0f of %dx%d".format(px, py, res.width, res.height))
            ev.recycle()
        }
        // A pinch-click sends DOWN and UP back to back. A tap that lasts no time at all can be dropped by the
        // page's own tap handling, so the finger stays down for a real tap's length (about 60 ms).
        val callMs = SystemClock.uptimeMillis()
        if (action == PointerAction.DOWN) downCallMs = callMs
        if (action == PointerAction.UP && downCallMs > 0L) {
            val held = callMs - downCallMs
            main.postDelayed(send, (TAP_MIN_MS - held).coerceIn(0L, TAP_MIN_MS))
        } else main.post(send)
    }

    override fun key(event: KeyEvent) {
        main.post {
            val ti = session?.textInput ?: return@post
            if (event.action == KeyEvent.ACTION_DOWN) ti.onKeyDown(event.keyCode, event) else ti.onKeyUp(event.keyCode, event)
        }
    }

    override fun text(text: String) {
        main.post {
            val ti = session?.textInput ?: return@post
            val ic = try { ti.onCreateInputConnection(EditorInfo()) } catch (_: Exception) { null }
            if (ic != null && ic.commitText(text, 1)) return@post
            // Fallback: synthesize key events for characters the virtual keymap knows.
            val events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray()) ?: return@post
            for (e in events) if (e.action == KeyEvent.ACTION_DOWN) ti.onKeyDown(e.keyCode, e) else ti.onKeyUp(e.keyCode, e)
        }
    }

    override fun status(): String? = if (!hasFrame) "Loading $title…" else null

    override fun goBack() { main.post { session?.goBack() } }
    override fun reload() { main.post { session?.reload() } }

    override fun navigate(input: String) {
        val url = UrlInput.toUrl(input)
        main.post { session?.loadUri(url) }
    }

    override fun releaseGl() {
        main.post {
            // Read here, on the main thread: a page still waiting to open when the screen closes was leaked before.
            val s = session; val d = display
            session = null; display = null
            try {
                d?.surfaceDestroyed()
                if (s != null && d != null) s.releaseDisplay(d)
                s?.close()
            } catch (e: Exception) { Log.w(TAG, "Gecko release: ${e.message}") }
        }
        copier?.release(); copier = null
        surfaceTexture?.release(); surfaceTexture = null
        surface?.release(); surface = null
        GlUtil.deleteTexture(oesTex); oesTex = 0
        hasFrame = false; frameAvailable = false
    }

    companion object {
        private const val TAP_MIN_MS = 60L
        private const val TAG = "DeskVR-Gecko"

    }
}

/** Address-bar input: a URL if it looks like one, otherwise a Google search. */
object UrlInput {
    fun toUrl(input: String): String {
        val t = input.trim()
        if (t.startsWith("http://") || t.startsWith("https://")) return t
        if (!t.contains(' ') && t.contains('.') && !t.endsWith('.')) return "https://$t"
        return "https://www.google.com/search?q=" + java.net.URLEncoder.encode(t, "UTF-8")
    }
}
