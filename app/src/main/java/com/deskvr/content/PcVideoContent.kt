package com.deskvr.content

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.KeyEvent
import android.view.Surface
import com.deskvr.core.net.AnnexB
import com.deskvr.core.net.VideoStream
import com.deskvr.core.net.VideoStreamParser
import com.deskvr.core.screens.ContentResolution
import com.deskvr.core.stream.StreamPlan
import com.deskvr.core.stream.StreamState
import com.deskvr.gl.Draw
import com.deskvr.gl.GlUtil
import com.deskvr.gl.TextureCopier
import com.deskvr.net.PcApi
import okhttp3.Request
import okhttp3.Response
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One Windows display as H.264 video: the companion encodes that display (hardware encoder on the
 * PC where available), Android's hardware decoder (MediaCodec) writes frames straight into a
 * SurfaceTexture, and the GL thread copies them into a mipmapped texture for sharp text at a distance.
 *
 * Compared with MJPEG this needs roughly a fifth of the bandwidth at the same sharpness and does no
 * per-frame JPEG decoding on the phone's CPU, which is what makes three screens at once practical.
 *
 * [onUnsupported] is called (from a background thread) when the companion has no /video endpoint
 * or no encoder, so the caller can fall back to MJPEG.
 */
class PcVideoContent(
    private val api: PcApi,
    private val monitor: Int,
    private val fps: Int,
    private val kbps: Int,
    /** An app window's handle (H.264 of that window), or null for a whole display. */
    private val windowHandle: Long? = null,
    private val onUnsupported: () -> Unit,
) : ScreenContent {
    override val title = if (windowHandle != null) "PC window" else "PC display $monitor"
    override val topRowFirst = false
    override val texture: Int get() = if (hasFrame) copier?.texture ?: 0 else 0
    override val contentAspect: Float? get() = streamSize.let { (w, h) -> if (w > 0 && h > 0) w.toFloat() / h else null }

    private var draw: Draw? = null
    private var oesTex = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    private var copier: TextureCopier? = null
    private val texMatrix = FloatArray(16)
    private val frameAvailable = AtomicBoolean(false)
    @Volatile private var hasFrame = false
    /** A picture was taken from the decoder but not copied yet (it arrived while the screen was out of view). */
    private var copyPending = false
    override var frameSerial = 0L
        private set
    @Volatile private var running = false
    @Volatile private var statusText: String? = "Connecting to PC…"
    @Volatile private var requested = ContentResolution(1920, 1080)
    @Volatile private var restartRequested = false
    @Volatile private var streamSize = Pair(0, 0)
    @Volatile private var pendingSize: Pair<Int, Int>? = null
    private var thread: Thread? = null
    @Volatile private var currentResponse: Response? = null
    @Volatile private var paused = false
    private val wake = Object()

    // Statistics (written by the network thread, read by diagnostics)
    @Volatile var decoderName = ""; private set
    @Volatile private var statFps = 0f
    @Volatile private var statMbit = 0f
    @Volatile private var statDecodeMs = 0f
    /** Capture on the PC to decoded on the phone, from the PC clock offset (ms; -1 = not measured). */
    @Volatile private var statLatencyMs = -1f
    @Volatile private var statLatencyErrMs = 0f
    private var lastPtsUs = Long.MIN_VALUE
    private var latencySumUs = 0L
    private var latencyCount = 0

    override fun initGl(draw: Draw, resolution: ContentResolution) {
        this.draw = draw
        requested = resolution
        oesTex = GlUtil.genOesTexture()
        val st = SurfaceTexture(oesTex)
        st.setOnFrameAvailableListener { frameAvailable.set(true) }
        surfaceTexture = st
        surface = Surface(st)
        copier = TextureCopier(draw)
        running = true
        thread = Thread({ streamLoop() }, "deskvr-h264-$monitor").also { it.start() }
    }

    private fun streamLoop() {
        var backoffMs = 1000L
        while (running) {
            if (!api.configured) { statusText = "Set the PC address in Settings"; sleep(2000); continue }
            if (paused) { synchronized(wake) { try { wake.wait(1000) } catch (_: InterruptedException) {} }; continue }
            var codec: MediaCodec? = null
            lastPtsUs = Long.MIN_VALUE // the PC's clock may have been set back since the last stream
            try {
                val res = requested
                try { api.ensureClockSynced() } catch (_: Exception) {}
                val url = api.videoUrl(monitor, res.width, res.height, fps, kbps, windowHandle)
                // A planned reconnect (new resolution) keeps showing the last picture instead of a blank
                // "Connecting" card: on Dylan's S23 that card flashed black every few seconds.
                if (!hasFrame) statusText = "Connecting to PC…"
                // 20 s: a busy laptop took 5-18 s to send the first byte of a stream (11 Dec), and with 8 s every
                // stream timed out and retried, adding more load. A live stream sends at least once a second.
                val call = api.client.newBuilder().readTimeout(java.time.Duration.ofSeconds(20)).build()
                    .newCall(Request.Builder().url(url).build())
                call.execute().use { r ->
                    currentResponse = r
                    when {
                        // Window sharing off or the window gone: the MJPEG path shows the PC's reason.
                        windowHandle != null && r.code == 403 -> { running = false; onUnsupported(); return@use }
                        r.code == 404 || r.code == 503 -> { statusText = "PC has no H.264; using MJPEG"; running = false; onUnsupported(); return@use }
                        r.code == 401 || r.code == 403 -> { statusText = "PC rejected the token (pair again in Settings)"; sleep(5000); return@use }
                        !r.isSuccessful -> { statusText = "PC error ${r.code}. Retrying…"; sleep(backoffMs); return@use }
                        // A PC from before window H.264 ignores ?source= and would send display 1: use MJPEG.
                        windowHandle != null && r.header("X-DeskVR-Source") != "window:$windowHandle" -> {
                            running = false; onUnsupported(); return@use
                        }
                    }
                    val parser = VideoStreamParser()
                    val input = r.body.byteStream()
                    val chunk = ByteArray(128 * 1024)
                    var configured = false
                    var needKeyframe = false
                    var droppedAtNs = 0L
                    val info = MediaCodec.BufferInfo()
                    var frames = 0; var bytes = 0L; var decodeNs = 0L; var tReport = System.nanoTime()
                    while (running && !restartRequested && !paused) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        for (f in parser.feed(chunk, 0, n)) {
                            val hdr = parser.header ?: continue
                            if (hdr.codec != VideoStream.CODEC_H264) throw IllegalStateException("Unknown codec ${hdr.codec}")
                            if (!configured) {
                                // Wait for a keyframe carrying SPS/PPS, then start the hardware decoder.
                                // Only start on a real keyframe: some encoders repeat SPS/PPS before P-frames, and
                                // starting there shows black, speckled blocks until the next keyframe.
                                if (!f.isKeyframe) continue
                                val ps = AnnexB.parameterSets(f.data) ?: continue
                                codec = startDecoder(hdr.width, hdr.height, ps.first, ps.second)
                                configured = true
                                statusText = null
                                backoffMs = 1000L
                            }
                            val c = codec ?: continue
                            // After a dropped frame every frame up to the next keyframe would decode as
                            // smeared blocks: hold the last good picture until a keyframe instead.
                            if (needKeyframe && !f.isKeyframe) {
                                // The PC sends a keyframe only every 4 s. Rather than freeze that long, reopen the
                                // stream after 0.5 s: a new stream starts with a keyframe (the last picture stays up).
                                if (System.nanoTime() - droppedAtNs > 500_000_000L) { restartRequested = true; break }
                                continue
                            }
                            val t0 = System.nanoTime()
                            needKeyframe = !queue(c, f.data, f.ptsMicros, f.isKeyframe)
                            if (needKeyframe) droppedAtNs = System.nanoTime()
                            drain(c, info)
                            decodeNs += System.nanoTime() - t0
                            frames++; bytes += f.data.size
                        }
                        codec?.let { drain(it, info) }
                        val now = System.nanoTime()
                        if (now - tReport > 2_000_000_000L) {
                            val secs = (now - tReport) / 1e9f
                            statFps = frames / secs; statMbit = bytes * 8 / secs / 1e6f
                            statDecodeMs = if (frames > 0) decodeNs / 1e6f / frames else 0f
                            if (latencyCount > 0) {
                                statLatencyMs = latencySumUs / 1000f / latencyCount
                                statLatencyErrMs = (api.clock.errorUs ?: 0L) / 1000f
                            }
                            latencySumUs = 0; latencyCount = 0
                            frames = 0; bytes = 0; decodeNs = 0; tReport = now
                        }
                    }
                }
                // The PC ended the stream by itself (DeskVR closed, display removed): don't hammer it.
                if (!restartRequested && running && !paused) sleep(500)
                restartRequested = false
            } catch (e: Exception) {
                if (!running) break
                if (paused) continue
                if (restartRequested) { restartRequested = false; continue }
                Log.w(TAG, "Video stream error: ${e.message}")
                statusText = "Can't reach PC at ${api.baseUrl("").host}. Retrying… (${e.message?.take(60)})"
                sleep(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(8000L)
            } finally {
                try { codec?.stop() } catch (_: Exception) {}
                try { codec?.release() } catch (_: Exception) {}
            }
        }
    }

    private fun startDecoder(w: Int, h: Int, sps: ByteArray, pps: ByteArray): MediaCodec {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(sps))
            setByteBuffer("csd-1", ByteBuffer.wrap(pps))
            setInteger(MediaFormat.KEY_PRIORITY, 0) // real-time
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
        }
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        decoderName = codec.name
        pendingSize = Pair(w, h)
        codec.configure(format, surface, null, 0)
        codec.start()
        Log.i(TAG, "Display $monitor: ${w}x$h decoding with ${codec.name}")
        return codec
    }

    /** False when the frame could not be given to the decoder (then the next keyframe is awaited). */
    private fun queue(codec: MediaCodec, data: ByteArray, ptsUs: Long, key: Boolean): Boolean {
        // Waits up to 50 ms for a free input buffer; a decoder that far behind is about to catch up.
        val idx = codec.dequeueInputBuffer(50_000)
        if (idx < 0) { Log.w(TAG, "Decoder busy, frame dropped; waiting for the next keyframe"); return false }
        val buf = codec.getInputBuffer(idx) ?: return false
        buf.clear()
        if (data.size > buf.capacity()) { codec.queueInputBuffer(idx, 0, 0, ptsUs, 0); return false }
        buf.put(data)
        codec.queueInputBuffer(idx, 0, data.size, ptsUs, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
        return true
    }

    private fun drain(codec: MediaCodec, info: MediaCodec.BufferInfo) {
        while (true) {
            val out = codec.dequeueOutputBuffer(info, 0)
            when {
                out >= 0 -> {
                    // pts is the PC's capture time. Repeated keep-alive frames reuse an old pts: skip them.
                    if (info.presentationTimeUs > lastPtsUs) {
                        lastPtsUs = info.presentationTimeUs
                        api.clock.ageUs(info.presentationTimeUs, System.currentTimeMillis() * 1000)
                            ?.takeIf { it in 0..5_000_000 }?.let { latencySumUs += it; latencyCount++ }
                    }
                    codec.releaseOutputBuffer(out, true) // straight to the SurfaceTexture
                }
                out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val f = codec.outputFormat
                    pendingSize = Pair(f.getInteger(MediaFormat.KEY_WIDTH), f.getInteger(MediaFormat.KEY_HEIGHT))
                }
                else -> return
            }
        }
    }

    override fun updateGl(nowMs: Long, inView: Boolean) {
        val st = surfaceTexture ?: return
        pendingSize?.let { (w, h) ->
            pendingSize = null
            streamSize = Pair(w, h)
            st.setDefaultBufferSize(w, h)
            // The copy target is resized only when the first frame of the new size is copied (below):
            // resizing it here showed an empty (black) texture until the new decoder's first frame.
        }
        // The decoder keeps running out of view (H.264 frames depend on each other); only the copy is skipped.
        // The copy waits until the screen is looked at: a display that then stands still sends no newer picture,
        // so forgetting it would leave the old one up.
        try {
            if (frameAvailable.getAndSet(false)) { st.updateTexImage(); copyPending = true }
            if (!copyPending || (!inView && hasFrame)) return
            st.getTransformMatrix(texMatrix)
            if (streamSize.first > 0) {
                copier?.ensure(streamSize.first, streamSize.second)
                copier?.copy(oesTex, texMatrix)
                hasFrame = true
                copyPending = false
                frameSerial++
            }
        } catch (e: Exception) {
            Log.w(TAG, "updateTexImage failed: ${e.message}")
        }
    }

    override fun setResolution(resolution: ContentResolution) {
        if (resolution == requested) return
        requested = resolution
        restart()
    }

    private fun restart() {
        lastRestartMs = android.os.SystemClock.uptimeMillis()
        restartRequested = true
        try { currentResponse?.close() } catch (_: Exception) {}
    }

    /** Resolution the planner wants, and since when (it must hold before the stream is reopened). */
    private var wantedRes: ContentResolution? = null
    private var wantedSinceMs = 0L
    @Volatile private var lastRestartMs = 0L

    /**
     * Every resolution change reopens the stream (new capture and encoder on the PC, a new keyframe).
     * Held in a hand, the phone's view of a screen changes size constantly, and the stream was being
     * reopened every couple of seconds: black flashes on the phone and wasted work on the PC. A new
     * size must now be wanted for [RES_HOLD_MS], at most once every [RES_MIN_GAP_MS].
     */
    private fun requestResolution(res: ContentResolution) {
        val now = android.os.SystemClock.uptimeMillis()
        if (res == requested) { wantedRes = null; return }
        // Small changes (under 1.5x in height) are not worth a reopen: the phone scales the picture.
        val ratio = res.height.toFloat() / requested.height.coerceAtLeast(1)
        if (ratio in (1f / RES_MIN_RATIO)..RES_MIN_RATIO) { wantedRes = null; return }
        if (res != wantedRes) { wantedRes = res; wantedSinceMs = now; return }
        if (now - wantedSinceMs < RES_HOLD_MS || now - lastRestartMs < RES_MIN_GAP_MS) return
        wantedRes = null
        setResolution(res)
    }

    /**
     * Performance manager input. PAUSED closes the stream (the PC stops encoding this display) until
     * the screen comes back into view; otherwise the stream is resized to what the screen can show.
     * The decoder keeps every frame while streaming because H.264 frames depend on each other.
     */
    fun applyPlan(plan: StreamPlan) {
        val wasPaused = paused
        paused = plan.state == StreamState.PAUSED
        if (paused) {
            if (!wasPaused) { statusText = "Paused while out of view"; try { currentResponse?.close() } catch (_: Exception) {} }
            return
        }
        if (wasPaused) setResolution(ContentResolution(plan.width, plan.height))
        else requestResolution(ContentResolution(plan.width, plan.height))
        if (wasPaused) { statusText = "Resuming…"; synchronized(wake) { wake.notifyAll() } }
    }

    // Input goes through PcScreenContent's PcControl; these are unused here.
    override fun pointer(action: PointerAction, u: Float, v: Float) {}
    override fun key(event: KeyEvent) {}
    override fun text(text: String) {}

    override fun status(): String? = statusText

    fun diagnostics(): String = if (decoderName.isEmpty()) "H.264: connecting" else
        "H.264 ${streamSize.first}x${streamSize.second} · %.0f fps · %.1f Mbit/s · decode %.1f ms · %s"
            .format(statFps, statMbit, statDecodeMs, decoderName.substringAfterLast('.')) +
            (if (statLatencyMs >= 0) " · PC→decoded %.0f ms (±%.0f)".format(statLatencyMs, statLatencyErrMs) else "")

    /** Latest capture-to-decoded latency in ms, or -1 before it is measured (for the performance HUD). */
    val latencyMs: Float get() = statLatencyMs
    val decodeMs: Float get() = if (decoderName.isEmpty()) -1f else statDecodeMs
    val mbit: Float get() = if (decoderName.isEmpty()) -1f else statMbit
    val measuredFps: Float get() = if (decoderName.isEmpty()) -1f else statFps

    override fun releaseGl() {
        running = false
        try { currentResponse?.close() } catch (_: Exception) {}
        synchronized(wake) { wake.notifyAll() }
        thread?.interrupt()
        try { thread?.join(300) } catch (_: InterruptedException) {}
        thread = null
        copier?.release(); copier = null
        surface?.release(); surface = null
        surfaceTexture?.release(); surfaceTexture = null
        GlUtil.deleteTexture(oesTex); oesTex = 0
        hasFrame = false; copyPending = false
    }

    private fun sleep(ms: Long) { try { Thread.sleep(ms) } catch (_: InterruptedException) {} }

    companion object {
        private const val TAG = "DeskVR-H264"
        // Measured on Dylan's S23 held in a hand: with 2.5 s / 8 s each display still reopened 8 times
        // in 70 s. A new size must now be wanted for 6 s, at most every 30 s, and differ by 1.5x.
        private const val RES_HOLD_MS = 6000L
        private const val RES_MIN_GAP_MS = 30_000L
        private const val RES_MIN_RATIO = 1.5f
    }
}
