package com.deskvr.content

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Log
import android.view.KeyEvent
import com.deskvr.core.net.MjpegParser
import com.deskvr.core.screens.ContentResolution
import com.deskvr.gl.Draw
import com.deskvr.gl.GlUtil
import com.deskvr.net.PcApi
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import com.deskvr.core.interact.TouchEvent
import org.json.JSONObject
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicReference

/**
 * Mirrors one PC monitor: MJPEG over HTTP from the PC companion, decoded on a background thread
 * (bitmap reuse, only the newest frame is kept) and uploaded as a mipmapped texture on the GL thread.
 * Auto-reconnects with back-off. Optional mouse/keyboard control over a WebSocket.
 */
class PcMirrorContent(
    private val api: PcApi,
    private val monitor: Int,
    private val fps: Int,
    controlEnabled: Boolean,
    private val controlPort: Int,
) : ScreenContent {
    override val title = "PC monitor $monitor"
    override val topRowFirst = true
    override var texture = 0
        private set
    override val acceptsText get() = controlSocket != null

    private var texW = 0; private var texH = 0
    private val latest = AtomicReference<Bitmap?>(null)
    private val pool = ArrayBlockingQueue<Bitmap>(3)
    @Volatile private var running = false
    @Volatile private var inView = true
    @Volatile private var statusText: String? = "Connecting to PC…"
    @Volatile private var requested = ContentResolution(1280, 720)
    @Volatile private var restartRequested = false
    private var thread: Thread? = null
    private var currentResponse: Response? = null
    @Volatile private var controlSocket: WebSocket? = null
    private val wantControl = controlEnabled
    private var lastDecodeMs = 0L

    override fun initGl(draw: Draw, resolution: ContentResolution) {
        requested = resolution
        running = true
        thread = Thread({ streamLoop() }, "deskvr-pc-$monitor").also { it.start() }
        if (wantControl) openControl()
    }

    private fun openControl() {
        try {
            controlSocket = api.openControl(controlPort, object : WebSocketListener() {
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.w(TAG, "Control socket failed: ${t.message}")
                    controlSocket = null
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { controlSocket = null }
            })
        } catch (e: Exception) { Log.w(TAG, "Control unavailable: ${e.message}") }
    }

    private fun streamLoop() {
        var backoffMs = 1000L
        while (running) {
            if (!api.configured) { statusText = "Set the PC address in Settings"; sleep(2000); continue }
            try {
                val res = requested
                val url = api.streamUrl(monitor, res.width, res.height, fps)
                statusText = "Connecting to PC…"
                val call = api.client.newBuilder().readTimeout(java.time.Duration.ofSeconds(8)).build()
                    .newCall(Request.Builder().url(url).build())
                call.execute().use { r ->
                    currentResponse = r
                    when {
                        r.code == 401 || r.code == 403 -> { statusText = "PC rejected the token (check Settings)"; sleep(5000); return@use }
                        !r.isSuccessful -> { statusText = "PC error ${r.code}. Retrying…"; sleep(backoffMs); return@use }
                    }
                    statusText = null
                    backoffMs = 1000L
                    val parser = MjpegParser()
                    val input = r.body.byteStream()
                    val chunk = ByteArray(64 * 1024)
                    while (running && !restartRequested) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        val frames = parser.feed(chunk, 0, n)
                        if (frames.isNotEmpty()) decode(frames.last())
                    }
                }
                restartRequested = false
            } catch (e: Exception) {
                if (!running) break
                statusText = "Can't reach PC at ${api.baseUrl("").host}. Retrying… (${e.message?.take(60)})"
                sleep(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(8000L)
            }
        }
    }

    private fun decode(jpeg: ByteArray) {
        val now = System.currentTimeMillis()
        if (!inView && now - lastDecodeMs < 100) return // ~10 fps when out of view
        lastDecodeMs = now
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        val reuse = pool.poll()?.takeIf { it.width == bounds.outWidth && it.height == bounds.outHeight && it.isMutable }
        val opts = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inBitmap = reuse
        }
        val bmp = try { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts) } catch (e: IllegalArgumentException) {
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inMutable = true })
        } ?: return
        latest.getAndSet(bmp)?.let { if (!pool.offer(it)) it.recycle() }
    }

    override fun updateGl(nowMs: Long, inView: Boolean) {
        this.inView = inView
        val bmp = latest.getAndSet(null) ?: return
        if (texture == 0 || bmp.width != texW || bmp.height != texH) {
            GlUtil.deleteTexture(texture)
            texture = GlUtil.genTexture()
            texW = bmp.width; texH = bmp.height
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, GlUtil.mipLevels(texW, texH), GLES30.GL_RGBA8, texW, texH)
            GlUtil.setSharpParams()
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, bmp)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        if (!pool.offer(bmp)) bmp.recycle()
    }

    override fun setResolution(resolution: ContentResolution) {
        if (resolution == requested) return
        requested = resolution
        restartRequested = true
    }

    override fun pointer(action: PointerAction, u: Float, v: Float) {
        val ws = controlSocket ?: return
        val type = when (action) {
            PointerAction.DOWN -> "down"; PointerAction.MOVE -> "move"; PointerAction.UP -> "up"; PointerAction.CANCEL -> "up"
        }
        ws.send(JSONObject().put("type", type).put("monitor", monitor).put("x", u.toDouble()).put("y", v.toDouble()).toString())
    }

    /** 0 = none, 1 = scrolling (plain drag), 2 = mouse drag (drag after a long press). */
    private var dragMode = 0
    private var scrollAnchorV = 0f

    private fun send(type: String, u: Float, v: Float, extra: (JSONObject) -> Unit = {}) {
        val ws = controlSocket ?: return
        val o = JSONObject().put("type", type).put("monitor", monitor).put("x", u.toDouble()).put("y", v.toDouble())
        extra(o)
        ws.send(o.toString())
    }

    /**
     * Pinch gestures as mouse input: click = left click, long press = right click, drag = scroll
     * wheel (like a touchscreen: drag down to scroll up), long press then drag = left-button drag.
     * Only sent when control is enabled on the PC (off by default).
     */
    override fun touch(ev: TouchEvent) {
        when (ev) {
            is TouchEvent.Down -> send("move", ev.at.u, ev.at.v)
            is TouchEvent.Click -> send("click", ev.at.u, ev.at.v) { it.put("button", "left") }
            is TouchEvent.LongPress -> send("click", ev.at.u, ev.at.v) { it.put("button", "right") }
            is TouchEvent.DragStart -> if (ev.afterLongPress) {
                dragMode = 2; send("down", ev.from.u, ev.from.v)
            } else {
                dragMode = 1; scrollAnchorV = ev.from.v
            }
            is TouchEvent.DragMove -> when (dragMode) {
                2 -> send("move", ev.at.u, ev.at.v)
                1 -> {
                    val ticks = ((ev.at.v - scrollAnchorV) * SCROLL_TICKS_PER_SCREEN).toInt()
                    if (ticks != 0) {
                        controlSocket?.send(JSONObject().put("type", "scroll").put("dy", ticks).toString())
                        scrollAnchorV += ticks / SCROLL_TICKS_PER_SCREEN
                    }
                }
                else -> Unit
            }
            is TouchEvent.DragEnd -> { if (dragMode == 2) send("up", ev.at.u, ev.at.v); dragMode = 0 }
            TouchEvent.Cancel -> { if (dragMode == 2) controlSocket?.send(JSONObject().put("type", "release").toString()); dragMode = 0 }
            is TouchEvent.LongPressEnd -> Unit
        }
    }

    override fun key(event: KeyEvent) {
        val ws = controlSocket ?: return
        if (event.action != KeyEvent.ACTION_DOWN) return
        val name = when (event.keyCode) {
            KeyEvent.KEYCODE_ENTER -> "enter"; KeyEvent.KEYCODE_DEL -> "backspace"; KeyEvent.KEYCODE_TAB -> "tab"
            KeyEvent.KEYCODE_ESCAPE -> "esc"; KeyEvent.KEYCODE_DPAD_LEFT -> "left"; KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
            KeyEvent.KEYCODE_DPAD_UP -> "up"; KeyEvent.KEYCODE_DPAD_DOWN -> "down"; KeyEvent.KEYCODE_FORWARD_DEL -> "delete"
            else -> null
        }
        if (name != null) ws.send(JSONObject().put("type", "key").put("key", name).toString())
        else {
            val c = event.unicodeChar
            if (c != 0) text(String(Character.toChars(c)))
        }
    }

    override fun text(text: String) {
        controlSocket?.send(JSONObject().put("type", "text").put("text", text).toString())
    }

    override fun status(): String? = statusText

    override fun releaseGl() {
        running = false
        try { currentResponse?.close() } catch (_: Exception) {}
        thread?.interrupt()
        controlSocket?.close(1000, "bye"); controlSocket = null
        GlUtil.deleteTexture(texture); texture = 0
        latest.getAndSet(null)?.recycle()
        while (true) { (pool.poll() ?: break).recycle() }
    }

    private fun sleep(ms: Long) { try { Thread.sleep(ms) } catch (_: InterruptedException) {} }

    companion object {
        private const val TAG = "DeskVR-PcMirror"
        /** Wheel notches for dragging across the whole screen height. */
        private const val SCROLL_TICKS_PER_SCREEN = 14f
    }
}
