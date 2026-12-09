package com.deskvr.content

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.KeyEvent
import android.view.Surface
import com.deskvr.core.interact.TouchEvent
import com.deskvr.core.net.H264Framer
import com.deskvr.core.net.MjpegParser
import com.deskvr.core.screens.ContentResolution
import com.deskvr.core.stream.StreamPlan
import com.deskvr.core.stream.StreamState
import com.deskvr.gl.Draw
import com.deskvr.gl.GlUtil
import com.deskvr.gl.TextureCopier
import com.deskvr.net.PcApi
import com.deskvr.net.PcInfo
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicReference

/**
 * Mirrors one PC monitor or app window ([source] = "monitor:N" / "window:HWND").
 *
 * Two transports, negotiated with the PC: H.264 (hardware MediaCodec decoder into a SurfaceTexture,
 * copied to a mipmapped 2D texture) or MJPEG (decoded to bitmaps, newest frame wins). If H.264 fails
 * to start or stalls, the screen falls back to MJPEG by itself and remembers that ([h264Failed]).
 * The performance manager drives it with [applyPlan]: resolution, frame rate, or pause when out of view.
 * Optional mouse/keyboard control over a WebSocket (OFF unless enabled on the PC).
 */
class PcMirrorContent(
    private val api: PcApi,
    source: String,
    private val fps: Int,
    controlEnabled: Boolean,
    private val controlPort: Int,
    /** "h264" or "mjpeg", from CodecChoice. */
    codec: String = "mjpeg",
    override val title: String = "PC monitor",
    private val kbps: Int = 8000,
) : ScreenContent {
    val source: String = PcInfo.normalizeSource(source)
    override val topRowFirst: Boolean get() = !h264Texture
    override val texture: Int get() = if (h264Texture) (if (h264HasFrame) copier?.texture ?: 0 else 0) else bitmapTex
    override val acceptsText get() = controlSocket != null

    // MJPEG path
    private var bitmapTex = 0
    private var texW = 0; private var texH = 0
    private val latest = AtomicReference<Bitmap?>(null)
    private val pool = ArrayBlockingQueue<Bitmap>(3)

    // H.264 path
    @Volatile private var useH264 = codec == "h264"
    @Volatile var h264Failed = false; private set
    @Volatile private var h264Texture = false
    @Volatile private var h264HasFrame = false
    @Volatile private var frameAvailable = false
    @Volatile private var videoW = 0
    @Volatile private var videoH = 0
    private var oesTex = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    private var copier: TextureCopier? = null
    private val texMatrix = FloatArray(16)
    private var frameThread: HandlerThread? = null

    @Volatile private var running = false
    @Volatile private var inView = true
    @Volatile private var paused = false
    @Volatile private var statusText: String? = "Connecting to PC…"
    @Volatile private var requested = ContentResolution(1280, 720)
    @Volatile private var requestedFps = fps
    @Volatile private var restartRequested = false
    private var thread: Thread? = null
    @Volatile private var currentResponse: Response? = null
    @Volatile private var controlSocket: WebSocket? = null
    private val wantControl = controlEnabled
    private var lastDecodeMs = 0L
    private val wake = Object()

    /** Which transport is live, for the debug report. */
    val transport: String get() = if (useH264) "H.264" else "MJPEG"

    override fun initGl(draw: Draw, resolution: ContentResolution) {
        requested = resolution
        if (useH264) setupH264Gl(draw)
        running = true
        thread = Thread({ streamLoop() }, "deskvr-pc-$source").also { it.start() }
        if (wantControl) openControl()
    }

    private fun setupH264Gl(draw: Draw) {
        oesTex = GlUtil.genOesTexture()
        val ht = HandlerThread("deskvr-pcframes").also { it.start() }
        frameThread = ht
        val st = SurfaceTexture(oesTex)
        st.setOnFrameAvailableListener({ frameAvailable = true }, Handler(ht.looper))
        surfaceTexture = st
        surface = Surface(st)
        copier = TextureCopier(draw)
    }

    /** Performance manager input: new size / fps, or pause (disconnect) when long out of view. */
    fun applyPlan(plan: StreamPlan) {
        val wasPaused = paused
        paused = plan.state == StreamState.PAUSED
        if (paused) {
            if (!wasPaused) { statusText = "Paused while out of view"; closeResponse() }
            return
        }
        val res = ContentResolution(plan.width, plan.height)
        // SLOW streams keep their connection; uploads are throttled locally (see updateGl).
        if (res != requested) { requested = res; restartRequested = true; closeResponse() }
        if (wasPaused) { statusText = "Resuming…"; synchronized(wake) { wake.notifyAll() } }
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
            if (paused) { synchronized(wake) { try { wake.wait(1000) } catch (_: InterruptedException) {} }; continue }
            try {
                val res = requested
                val h264 = useH264 && surface != null
                val url = api.streamUrl(source, res.width, res.height, requestedFps, h264, kbps)
                if (statusText == null || statusText!!.startsWith("Can't")) statusText = "Connecting to PC…"
                val call = api.client.newBuilder().readTimeout(java.time.Duration.ofSeconds(8)).build()
                    .newCall(Request.Builder().url(url).build())
                call.execute().use { r ->
                    currentResponse = r
                    when {
                        r.code == 401 || r.code == 403 -> { statusText = if (r.code == 403) "This screen isn't shared on the PC" else "PC rejected the pairing code (pair again in Settings)"; sleep(5000); return@use }
                        r.code == 404 && source.startsWith("window:") -> { statusText = "That window was closed on the PC"; sleep(5000); return@use }
                        r.code == 415 && h264 -> { fallBackToMjpeg("PC can't encode H.264"); return@use }
                        !r.isSuccessful -> { statusText = "PC error ${r.code}. Retrying…"; sleep(backoffMs); return@use }
                    }
                    backoffMs = 1000L
                    if (h264) runH264(r) else runMjpeg(r)
                }
                restartRequested = false
            } catch (e: Exception) {
                if (!running) break
                if (paused) continue
                if (restartRequested) { restartRequested = false; continue }
                statusText = "Can't reach PC at ${api.baseUrl("").host}. Retrying… (${e.message?.take(60)})"
                sleep(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(8000L)
            } finally {
                currentResponse = null
            }
        }
    }

    private fun runMjpeg(r: Response) {
        statusText = null
        val parser = MjpegParser()
        val input = r.body.byteStream()
        val chunk = ByteArray(64 * 1024)
        while (running && !restartRequested && !paused) {
            val n = input.read(chunk)
            if (n < 0) break
            val frames = parser.feed(chunk, 0, n)
            if (frames.isNotEmpty()) decode(frames.last())
        }
    }

    /** H.264 into MediaCodec (hardware decoder), output rendered to our SurfaceTexture. */
    private fun runH264(r: Response) {
        val framer = H264Framer()
        val input = r.body.byteStream()
        val chunk = ByteArray(64 * 1024)
        var codec: MediaCodec? = null
        val info = MediaCodec.BufferInfo()
        val startMs = System.currentTimeMillis()
        var rendered = 0
        try {
            while (running && !restartRequested && !paused) {
                val n = input.read(chunk)
                if (n < 0) break
                for (au in framer.feed(chunk, 0, n)) {
                    if (codec == null) {
                        if (!au.isKeyframe) continue // join at a keyframe (SPS/PPS + IDR)
                        codec = createDecoder(requested.width, requested.height) ?: run { fallBackToMjpeg("No H.264 decoder"); return }
                    }
                    val idx = codec.dequeueInputBuffer(20_000)
                    if (idx >= 0) {
                        val buf = codec.getInputBuffer(idx) ?: continue
                        if (au.data.size > buf.capacity()) { codec.queueInputBuffer(idx, 0, 0, au.ptsUs, 0); continue }
                        buf.clear(); buf.put(au.data)
                        codec.queueInputBuffer(idx, 0, au.data.size, au.ptsUs, 0)
                    }
                    while (true) {
                        val out = codec.dequeueOutputBuffer(info, 0)
                        if (out >= 0) { codec.releaseOutputBuffer(out, true); rendered++; statusText = null }
                        else if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) readFormat(codec.outputFormat)
                        else break
                    }
                }
                if (rendered == 0 && System.currentTimeMillis() - startMs > H264_START_TIMEOUT_MS) {
                    fallBackToMjpeg("H.264 produced no picture"); return
                }
            }
        } catch (e: MediaCodec.CodecException) {
            Log.w(TAG, "Decoder error: ${e.diagnosticInfo}")
            fallBackToMjpeg("H.264 decoder error")
        } catch (e: IllegalStateException) {
            if (running && !paused && !restartRequested) fallBackToMjpeg("H.264 decoder stopped")
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
        }
    }

    private fun createDecoder(w: Int, h: Int): MediaCodec? = try {
        val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fmt.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        fmt.setInteger(MediaFormat.KEY_PRIORITY, 0) // realtime
        val c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        c.configure(fmt, surface, null, 0)
        c.start()
        videoW = w; videoH = h
        c
    } catch (e: Exception) {
        Log.w(TAG, "Can't create H.264 decoder: ${e.message}")
        null
    }

    private fun readFormat(f: MediaFormat) {
        var w = f.getInteger(MediaFormat.KEY_WIDTH); var h = f.getInteger(MediaFormat.KEY_HEIGHT)
        if (f.containsKey("crop-right") && f.containsKey("crop-left")) w = f.getInteger("crop-right") - f.getInteger("crop-left") + 1
        if (f.containsKey("crop-bottom") && f.containsKey("crop-top")) h = f.getInteger("crop-bottom") - f.getInteger("crop-top") + 1
        videoW = w; videoH = h
    }

    private fun fallBackToMjpeg(why: String) {
        Log.w(TAG, "$why; switching $source to MJPEG")
        h264Failed = true
        useH264 = false
        statusText = "Switching to compatible video…"
        restartRequested = true
    }

    private fun closeResponse() { try { currentResponse?.close() } catch (_: Exception) {} }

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

    private var lastH264UploadMs = 0L

    override fun updateGl(nowMs: Long, inView: Boolean) {
        this.inView = inView
        if (useH264 && surfaceTexture != null) {
            if (frameAvailable && (inView || nowMs - lastH264UploadMs >= 100)) {
                frameAvailable = false
                lastH264UploadMs = nowMs
                try {
                    val st = surfaceTexture!!
                    st.updateTexImage()
                    st.getTransformMatrix(texMatrix)
                    if (videoW > 0 && videoH > 0) {
                        copier?.ensure(videoW, videoH)
                        copier?.copy(oesTex, texMatrix)
                        h264Texture = true; h264HasFrame = true
                    }
                } catch (e: Exception) { Log.w(TAG, "updateTexImage: ${e.message}") }
            }
            return
        }
        h264Texture = false
        val bmp = latest.getAndSet(null) ?: return
        if (bitmapTex == 0 || bmp.width != texW || bmp.height != texH) {
            GlUtil.deleteTexture(bitmapTex)
            bitmapTex = GlUtil.genTexture()
            texW = bmp.width; texH = bmp.height
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bitmapTex)
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, GlUtil.mipLevels(texW, texH), GLES30.GL_RGBA8, texW, texH)
            GlUtil.setSharpParams()
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bitmapTex)
        GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, bmp)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        if (!pool.offer(bmp)) bmp.recycle()
    }

    /** Screen resized by hand: the performance manager picks the actual stream size next frame. */
    override fun setResolution(resolution: ContentResolution) = Unit

    override fun pointer(action: PointerAction, u: Float, v: Float) {
        val ws = controlSocket ?: return
        val type = when (action) {
            PointerAction.DOWN -> "down"; PointerAction.MOVE -> "move"; PointerAction.UP -> "up"; PointerAction.CANCEL -> "up"
        }
        ws.send(JSONObject().put("type", type).put("source", source).put("x", u.toDouble()).put("y", v.toDouble()).toString())
    }

    /** 0 = none, 1 = scrolling (plain drag), 2 = mouse drag (drag after a long press). */
    private var dragMode = 0
    private var scrollAnchorV = 0f

    private fun send(type: String, u: Float, v: Float, extra: (JSONObject) -> Unit = {}) {
        val ws = controlSocket ?: return
        val o = JSONObject().put("type", type).put("source", source).put("x", u.toDouble()).put("y", v.toDouble())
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
                        send("scroll", ev.at.u, ev.at.v) { it.put("dy", ticks) }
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
        closeResponse()
        thread?.interrupt()
        synchronized(wake) { wake.notifyAll() }
        controlSocket?.close(1000, "bye"); controlSocket = null
        GlUtil.deleteTexture(bitmapTex); bitmapTex = 0
        copier?.release(); copier = null
        surfaceTexture?.release(); surfaceTexture = null
        surface?.release(); surface = null
        frameThread?.quitSafely(); frameThread = null
        GlUtil.deleteTexture(oesTex); oesTex = 0
        latest.getAndSet(null)?.recycle()
        while (true) { (pool.poll() ?: break).recycle() }
    }

    private fun sleep(ms: Long) { try { Thread.sleep(ms) } catch (_: InterruptedException) {} }

    companion object {
        private const val TAG = "DeskVR-PcMirror"
        private const val H264_START_TIMEOUT_MS = 4000L

        /** True if this phone has an H.264 decoder that can output to a Surface. */
        val hasAvcDecoder: Boolean by lazy {
            try {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { ci ->
                    !ci.isEncoder && ci.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) }
                }
            } catch (_: Exception) { false }
        }
        /** Wheel notches for dragging across the whole screen height. */
        private const val SCROLL_TICKS_PER_SCREEN = 14f
    }
}
