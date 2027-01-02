package com.deskvr.mirror

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import com.deskvr.net.PcApi
import com.deskvr.record.EncoderSurface
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONObject

/**
 * "Show VR view" on the PC (Dylan, 17 Dec): the headset's first-person view, the same single view
 * "Record what you see" draws, encoded as H.264 and sent to the PC app over the encrypted /mirror
 * WebSocket on the control port (over the USB cable when it is plugged in). No sound.
 *
 * The link is opened whenever the PC is paired; the PC says {"type":"watch","on":true} only while its
 * "VR view" window is open, and only then does the phone draw and encode the extra view. GL-side calls
 * ([ensureEncoder], [frame], [releaseEncoder]) run on the GL thread; the rest is thread-safe.
 *
 * Encoder plumbing follows the same surface-input pattern as [com.deskvr.record.ViewRecorder].
 */
class MirrorStreamer(private val api: PcApi, private val controlPort: () -> Int) {
    /** What the PC asked for. */
    data class Request(val width: Int, val height: Int, val fps: Int, val kbps: Int)

    @Volatile var wanted: Request? = null
        private set
    @Volatile private var socket: WebSocket? = null
    @Volatile private var lastAttemptMs = 0L
    @Volatile private var keyRequested = false
    @Volatile private var enabled = true

    // GL thread only
    private var codec: MediaCodec? = null
    private var surface: EncoderSurface? = null
    private var drainThread: Thread? = null
    @Volatile private var draining = false
    var running: Request? = null
        private set
    /** Pictures dropped because the link was full (shown in the log). */
    @Volatile var dropped = 0
        private set

    /** Connects if not connected (at most every [RETRY_MS]). Safe to call every frame. */
    fun ensureConnected() {
        if (!enabled || socket != null || !api.configured) return
        val now = SystemClock.uptimeMillis()
        if (now - lastAttemptMs < RETRY_MS) return
        lastAttemptMs = now
        val ended = java.util.concurrent.atomic.AtomicBoolean(false)
        try {
            val ws = api.openMirror(controlPort(), object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) { if (socket == null || webSocket === socket) handle(text) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    // An older PC app has no /mirror and refuses it: fine, try again later.
                    ended.set(true)
                    if (webSocket === socket) lost("link failed: ${t.message}")
                }
                // The PC app closing says goodbye first; without answering, OkHttp never reports the link as closed
                // and "Show VR view" would stay dead until VR restarts.
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    ended.set(true)
                    if (webSocket === socket) lost("closed ($code $reason)")
                }
            })
            socket = ws
            // The link may already have failed before openMirror returned it.
            if (ended.get()) lost("link failed")
        } catch (e: Exception) {
            lost(e.message ?: "unavailable")
        }
    }

    private fun lost(why: String) {
        socket = null
        if (wanted != null) Log.i(TAG, "PC view link: $why")
        wanted = null
    }

    /** VR paused/closed: drop the link (the GL side stops its encoder at the next frame or on release). */
    fun pause() { enabled = false; socket?.close(1000, "paused"); socket = null; wanted = null }

    fun resume() { enabled = true; lastAttemptMs = 0L }

    /**
     * Asks the PC app to open (or close) its "Show VR view" window ("Jarvis, show my view on the PC").
     * Returns false when there is no link to the PC app (not running, no cable, or an older version).
     */
    fun requestWindow(open: Boolean): Boolean {
        val s = socket ?: run { ensureConnected(); return false }
        return s.send(JSONObject().put("type", "window").put("open", open).toString())
    }

    private fun handle(text: String) {
        try {
            val o = JSONObject(text)
            when (o.optString("type")) {
                "watch" -> wanted = if (o.optBoolean("on")) Request(
                    o.optInt("width", 1280).coerceIn(320, 1920) and -16, // encoders want multiples of 16
                    o.optInt("height", 720).coerceIn(180, 1080) and -16,
                    o.optInt("fps", 30).coerceIn(5, 60),
                    o.optInt("kbps", 5000).coerceIn(500, 20_000),
                ) else null
                "key" -> keyRequested = true
            }
        } catch (e: Exception) {
            Log.w(TAG, "bad message from PC: ${e.message}")
        }
    }

    /**
     * GL thread, once a frame: starts the encoder when the PC starts watching, stops it when it stops.
     * Returns +1 when streaming just started, -1 when it just stopped, 0 otherwise.
     */
    fun ensureEncoder(): Int {
        val want = wanted
        if (want == running) return 0
        if (want != null && running == null && SystemClock.uptimeMillis() < retryAtMs) return 0
        val wasRunning = running != null
        releaseEncoder()
        if (want == null) return if (wasRunning) -1 else 0
        for ((w, h) in listOf(want.width to want.height, 960 to 540)) {
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            try {
                val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, want.kbps * 1000)
                    setInteger(MediaFormat.KEY_FRAME_RATE, want.fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, KEYFRAME_INTERVAL_S)
                    // Live picture: no B-frames (no reordering delay), real-time priority, low latency where offered.
                    setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                    setInteger(MediaFormat.KEY_PRIORITY, 0)
                    if (android.os.Build.VERSION.SDK_INT >= 30) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
                c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val input = c.createInputSurface()
                c.start()
                surface = try { EncoderSurface(input) } catch (e: Exception) { c.stop(); input.release(); throw e }
                codec = c
                running = want
                width = w; height = h
                startDrain(c)
                Log.i(TAG, "Showing the VR view on the PC: ${w}x$h@${want.fps}, ${want.kbps} kbit/s")
                return 1
            } catch (e: Exception) {
                Log.w(TAG, "encoder refused ${w}x$h", e)
                try { c.release() } catch (_: Exception) {}
            }
        }
        // Nothing worked: don't retry every frame until the PC asks again.
        running = want
        Log.e(TAG, "This phone's encoder refused the PC view")
        return 0
    }

    /** Size actually being encoded. */
    var width = 0
        private set
    var height = 0
        private set

    /** The encoder surface while streaming, or null. Frames are skipped while the link is backed up. */
    fun surfaceIfReady(): EncoderSurface? {
        val s = surface ?: return null
        val q = socket?.queueSize() ?: return null
        if (q > MAX_QUEUED_BYTES) { dropped++; return null }
        if (keyRequested) {
            keyRequested = false
            try { codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } catch (_: Exception) {}
        }
        return s
    }

    /** EGL refused a frame: stop and let the next [ensureEncoder] decide again. */
    fun failed() { releaseEncoder(); retryAtMs = SystemClock.uptimeMillis() + RETRY_ENCODER_MS }
    private var retryAtMs = 0L

    private fun startDrain(c: MediaCodec) {
        draining = true
        drainThread = Thread({
            val info = MediaCodec.BufferInfo()
            try {
                while (draining) {
                    val idx = c.dequeueOutputBuffer(info, 10_000)
                    if (idx < 0) continue
                    val buf = c.getOutputBuffer(idx)
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset); buf.limit(info.offset + info.size)
                        // Encoder settings (SPS/PPS) and pictures go as they come: one message each.
                        val bytes = ByteArray(info.size).also { buf.get(it) }
                        socket?.send(bytes.toByteString())
                    }
                    c.releaseOutputBuffer(idx, false)
                }
            } catch (e: Exception) {
                if (draining) Log.w(TAG, "PC view encoder stopped: ${e.message}")
            }
        }, "deskvr-mirror-encode").apply { isDaemon = true; start() }
    }

    /** GL thread: stops drawing into the encoder and frees it. */
    fun releaseEncoder() {
        surface?.let { try { it.release() } catch (_: Exception) {} }
        surface = null
        draining = false
        drainThread?.join(500); drainThread = null
        codec?.let { c -> try { c.stop() } catch (_: Exception) {}; try { c.release() } catch (_: Exception) {} }
        codec = null
        running = null
    }

    companion object {
        private const val TAG = "DeskVR-Mirror"
        const val RETRY_MS = 8000L
        const val RETRY_ENCODER_MS = 3000L
        const val KEYFRAME_INTERVAL_S = 2
        /** About a third of a second of 5 Mbit/s video waiting: skip pictures instead of falling behind. */
        const val MAX_QUEUED_BYTES = 256L * 1024
    }
}
