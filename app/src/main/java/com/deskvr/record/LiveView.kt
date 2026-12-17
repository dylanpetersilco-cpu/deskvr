package com.deskvr.record

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.deskvr.net.PcApi
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject

/**
 * "Show VR view" on the PC (Dylan, 17 Dec; DECISIONS 130): the headset's own view, live, in a window on the
 * laptop whenever the phone is connected. The same first-person picture as "Record what you see" (one eye's
 * worth, flat 16:9), H.264-encoded on the phone and sent over the PC link (wss /vrview, pinned TLS; over the
 * USB cable that is the adb-reversed loopback).
 *
 * The link to the PC stays open while VR runs and costs nothing; the phone only encodes while the PC says a
 * window is open ({"type":"want","on":true}). The scene polls [wanted] on the GL thread and calls
 * [startEncoder] / [stopEncoder] there; the encoder is drained on its own thread straight into the socket.
 */
class LiveView(private val api: PcApi, private val controlPort: () -> Int) {
    /** The PC has a VR view window open. */
    @Volatile var wanted = false
        private set
    @Volatile private var socket: WebSocket? = null
    @Volatile private var lastAttemptMs = 0L
    @Volatile private var codec: MediaCodec? = null
    @Volatile private var csd: ByteArray? = null
    @Volatile private var needKey = false
    /** The phone's encoder refused: don't try again for a while (and don't spam the log). */
    @Volatile private var refusedUntilMs = 0L
    var width = WIDTH
        private set
    var height = HEIGHT
        private set

    val encoding: Boolean get() = codec != null

    /** Connects to the PC if not connected (at most every [RETRY_MS]). Safe to call every frame. */
    fun ensureConnected() {
        val now = SystemClock.uptimeMillis()
        if (socket != null || now - lastAttemptMs < RETRY_MS || !api.configured) return
        val port = controlPort()
        if (port <= 0) return
        lastAttemptMs = now
        try {
            socket = api.openVrView(port, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(JSONObject().put("type", "hello").put("w", width).put("h", height).toString())
                }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val o = JSONObject(text)
                        when (o.optString("type")) {
                            "want" -> { wanted = o.optBoolean("on"); Log.i(TAG, "PC VR view window ${if (wanted) "open" else "closed"}") }
                            "key" -> needKey = true
                        }
                    } catch (e: Exception) { Log.w(TAG, "bad message: ${e.message}") }
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (webSocket === socket) lost()
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (webSocket === socket) lost()
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "VR view link: ${e.message}")
            socket = null
        }
    }

    private fun lost() { socket = null; wanted = false }

    /** GL thread: starts the encoder and returns its input surface, or null if the phone refused (logged). */
    fun startEncoder(): Surface? {
        if (codec != null || SystemClock.uptimeMillis() < refusedUntilMs) return null
        for ((w, h) in listOf(WIDTH to HEIGHT, 960 to 540)) {
            val c = try { MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC) } catch (e: Exception) { break }
            try {
                val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
                    setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    // Low latency where the encoder supports it (ignored elsewhere).
                    setInteger(MediaFormat.KEY_LATENCY, 1)
                    setInteger(MediaFormat.KEY_PRIORITY, 1)
                }
                c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                val surface = c.createInputSurface()
                c.start()
                codec = c; width = w; height = h; csd = null
                Thread({ drain(c) }, "deskvr-liveview").start()
                Log.i(TAG, "VR view to the PC: ${w}x$h $FPS fps")
                return surface
            } catch (e: Exception) {
                Log.w(TAG, "encoder refused ${w}x$h", e)
                c.release()
            }
        }
        refusedUntilMs = SystemClock.uptimeMillis() + 30_000L
        return null
    }

    /** GL thread, after the encoder's EGL surface is released. */
    fun stopEncoder() {
        val c = codec ?: return
        codec = null
        try { c.signalEndOfInputStream() } catch (_: Exception) { try { c.stop() } catch (_: Exception) {}; c.release() }
        Log.i(TAG, "VR view to the PC: stopped")
    }

    /** VR closing: stop sending and drop the link. */
    fun close() {
        stopEncoder()
        socket?.close(1000, "bye"); socket = null; wanted = false
    }

    private fun drain(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        try {
            while (true) {
                if (needKey) { needKey = false; requestKey(c) }
                val idx = c.dequeueOutputBuffer(info, 10_000)
                if (idx < 0) continue // try again later / format changed
                val buf = c.getOutputBuffer(idx)
                if (buf != null && info.size > 0) {
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    val bytes = ByteArray(info.size).also { buf.get(it) }
                    when {
                        info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0 -> csd = bytes
                        else -> send(c, bytes, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
                    }
                }
                c.releaseOutputBuffer(idx, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        } catch (e: Exception) {
            Log.w(TAG, "VR view encoder stopped: ${e.message}")
        } finally {
            try { c.stop() } catch (_: Exception) {}
            try { c.release() } catch (_: Exception) {}
        }
    }

    private var dropping = false

    private fun send(c: MediaCodec, frame: ByteArray, key: Boolean) {
        val ws = socket ?: return
        // A slow link: skip pictures until the next key frame instead of falling further behind.
        if (ws.queueSize() > MAX_QUEUED_BYTES) { if (!dropping) { dropping = true; requestKey(c) }; return }
        if (dropping && !key) return
        dropping = false
        val out: ByteString = if (key) (csd ?: ByteArray(0)).plus(frame).toByteString() else frame.toByteString()
        ws.send(out)
    }

    private fun requestKey(c: MediaCodec) {
        try { c.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) } catch (_: Exception) {}
    }

    companion object {
        private const val TAG = "DeskVR-LiveView"
        const val WIDTH = 1280
        const val HEIGHT = 720
        const val FPS = 30
        const val BITRATE = 4_000_000
        const val RETRY_MS = 3000L
        /** Unsent data allowed before pictures are skipped (about a second of video). */
        const val MAX_QUEUED_BYTES = 600_000L
    }
}
