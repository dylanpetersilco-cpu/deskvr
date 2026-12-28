package com.deskvr.content

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLUtils
import android.view.KeyEvent
import com.deskvr.core.net.MjpegParser
import com.deskvr.core.screens.ContentResolution
import com.deskvr.core.stream.StreamPlan
import com.deskvr.core.stream.StreamState
import com.deskvr.gl.Draw
import com.deskvr.gl.GlUtil
import com.deskvr.net.PcApi
import com.deskvr.net.PcInfo
import okhttp3.Request
import okhttp3.Response
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicReference

/**
 * MJPEG picture of one PC display or one shared app window ([source] = "monitor:N" / "window:HWND").
 * The compatible path: used when H.264 is off or failed, and always for app windows.
 *
 * Picture only. Mouse and keyboard go through [PcScreenContent]'s [com.deskvr.net.PcControl].
 * The performance manager drives it with [applyPlan]: stream size, or pause when long out of view.
 */
class PcMirrorContent(
    private val api: PcApi,
    source: String,
    private val fps: Int,
    override val title: String = "PC display",
) : ScreenContent {
    val source: String = PcInfo.normalizeSource(source)
    override val topRowFirst = true
    override val texture: Int get() = bitmapTex
    override val acceptsText = false

    private var bitmapTex = 0
    override var frameSerial = 0L
        private set
    private var texW = 0; private var texH = 0
    override val contentAspect: Float? get() = if (texW > 0 && texH > 0) texW.toFloat() / texH else null
    private val latest = AtomicReference<Bitmap?>(null)
    private val pool = ArrayBlockingQueue<Bitmap>(3)

    @Volatile private var running = false
    @Volatile private var inView = true
    @Volatile private var paused = false
    @Volatile private var statusText: String? = "Connecting to PC…"
    @Volatile private var requested = ContentResolution(1280, 720)
    @Volatile private var restartRequested = false
    @Volatile private var currentResponse: Response? = null
    private var thread: Thread? = null
    private var lastDecodeMs = 0L
    private var lastRestartMs = 0L
    private val wake = Object()

    override fun initGl(draw: Draw, resolution: ContentResolution) {
        requested = resolution
        running = true
        thread = Thread({ streamLoop() }, "deskvr-mjpeg-$source").also { it.start() }
    }

    /** Performance manager input: new stream size, or pause (disconnect) when long out of view. */
    fun applyPlan(plan: StreamPlan) {
        val wasPaused = paused
        paused = plan.state == StreamState.PAUSED
        if (paused) {
            if (!wasPaused) { statusText = "Paused while out of view"; closeResponse() }
            return
        }
        val res = ContentResolution(plan.width, plan.height)
        // SLOW streams keep their connection; decodes are throttled locally (see decode).
        // Same rule as the H.264 path: reopening on every small size change made screens blink, so only
        // a 1.5x change, at most every 30 s (the phone scales the picture in between).
        val ratio = res.height.toFloat() / requested.height.coerceAtLeast(1)
        val now = android.os.SystemClock.uptimeMillis()
        if (res != requested && (ratio > 1.5f || ratio < 1f / 1.5f) && now - lastRestartMs > 30_000L) {
            lastRestartMs = now; requested = res; restartRequested = true; closeResponse()
        }
        if (wasPaused) { statusText = "Resuming…"; synchronized(wake) { wake.notifyAll() } }
    }

    private fun streamLoop() {
        var backoffMs = 1000L
        while (running) {
            if (!api.configured) { statusText = "Set the PC address in Settings"; sleep(2000); continue }
            if (paused) { synchronized(wake) { try { wake.wait(1000) } catch (_: InterruptedException) {} }; continue }
            try {
                val res = requested
                val url = api.streamUrl(source, res.width, res.height, fps)
                if (statusText?.startsWith("Can't") != false) statusText = "Connecting to PC…"
                val call = api.client.newBuilder().readTimeout(java.time.Duration.ofSeconds(8)).build()
                    .newCall(Request.Builder().url(url).build())
                call.execute().use { r ->
                    currentResponse = r
                    when {
                        r.code == 401 -> { statusText = "The PC doesn't know this headset. Pair again in Settings."; sleep(5000); return@use }
                        r.code == 403 -> { statusText = "Window sharing is off on the PC"; sleep(5000); return@use }
                        r.code == 404 && source.startsWith("window:") -> { statusText = "That window was closed on the PC"; sleep(5000); return@use }
                        !r.isSuccessful -> { statusText = "PC error ${r.code}. Retrying…"; sleep(backoffMs); return@use }
                    }
                    backoffMs = 1000L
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

    private fun closeResponse() { try { currentResponse?.close() } catch (_: Exception) {} }

    private fun decode(jpeg: ByteArray) {
        val now = System.currentTimeMillis()
        if (!inView && now - lastDecodeMs < 100) return // about 10 fps when out of view
        lastDecodeMs = now
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        val reuse = pool.poll()?.takeIf { it.width == bounds.outWidth && it.height == bounds.outHeight && it.isMutable }
        val opts = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inBitmap = reuse
        }
        val bmp = try { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts) } catch (_: IllegalArgumentException) {
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inMutable = true })
        } ?: return
        latest.getAndSet(bmp)?.let { if (!pool.offer(it)) it.recycle() }
    }

    override fun updateGl(nowMs: Long, inView: Boolean) {
        this.inView = inView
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
        frameSerial++
        if (!pool.offer(bmp)) bmp.recycle()
    }

    /** Hand resizes are handled by the performance manager through [applyPlan]. */
    override fun setResolution(resolution: ContentResolution) {
        if (resolution != requested) { requested = resolution; restartRequested = true; closeResponse() }
    }

    override fun pointer(action: PointerAction, u: Float, v: Float) = Unit
    override fun key(event: KeyEvent) = Unit
    override fun text(text: String) = Unit
    override fun status(): String? = statusText

    override fun releaseGl() {
        running = false
        closeResponse()
        thread?.interrupt()
        synchronized(wake) { wake.notifyAll() }
        GlUtil.deleteTexture(bitmapTex); bitmapTex = 0
        latest.getAndSet(null)?.recycle()
        while (true) { (pool.poll() ?: break).recycle() }
    }

    private fun sleep(ms: Long) { try { Thread.sleep(ms) } catch (_: InterruptedException) {} }
}
