package com.deskvr.hand

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.deskvr.net.PcApi
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Hand tracking on the PC (the phone stays a thin client): each camera picture (at most [MAX_SIDE] px)
 * is sent as a JPEG over the encrypted link, and the PC answers with the 21 points of each
 * hand in that picture's own 0..1 coordinates. The phone then treats them exactly like its own results.
 *
 * Never blocks the camera thread: at most [MAX_IN_FLIGHT] pictures are on their way; newer ones are
 * dropped meanwhile. [usable] says whether to rely on the PC right now; [HandTracker] falls back to the
 * phone's own model when it is false.
 */
class RemoteHands(private val api: PcApi, private val controlPort: () -> Int) {
    enum class State { OFF, CONNECTING, READY, UNAVAILABLE }

    /** One hand as the PC found it (raw, unrotated picture coordinates). */
    class Det(val xyz: FloatArray, val label: String, val score: Float)

    @Volatile var state = State.OFF
        private set
    @Volatile var reason = ""
        private set
    /** Called on OkHttp's thread with the frame id, inference ms and hands. */
    @Volatile var onResult: ((Long, Long, List<Det>) -> Unit)? = null

    @Volatile private var socket: WebSocket? = null
    @Volatile private var lastAttemptMs = 0L
    @Volatile private var connectStartMs = 0L
    @Volatile private var graceUsed = false
    @Volatile private var lastSentMs = 0L
    @Volatile private var lastAnswerMs = 0L
    private val inFlight = AtomicInteger(0)
    private val sentAt = ConcurrentHashMap<Long, Long>()

    /**
     * True when pictures should go to the PC now. While first connecting, the phone waits up to
     * [CONNECT_GRACE_MS] (so it doesn't load its own model for nothing); a PC that stops answering for
     * [STALL_MS] counts as gone until it answers again.
     */
    fun usable(nowMs: Long): Boolean = when (state) {
        State.READY -> !(lastSentMs - lastAnswerMs > STALL_MS && inFlight.get() > 0)
        State.CONNECTING -> nowMs - connectStartMs < CONNECT_GRACE_MS
        else -> false
    }

    /** True while still deciding (connecting, within the grace time): send nothing, use nothing. */
    fun waiting(nowMs: Long): Boolean = state == State.CONNECTING && nowMs - connectStartMs < CONNECT_GRACE_MS

    /** Connects if not connected (at most every [RETRY_MS]). Safe to call every frame. */
    fun ensureConnected() {
        val now = SystemClock.uptimeMillis()
        if (socket != null && state == State.READY && inFlight.get() > 0 && now - lastAnswerMs > RECONNECT_AFTER_STALL_MS) {
            // The PC stopped answering (asleep, app closed): drop the link and try again later.
            socket?.cancel(); lost("PC stopped answering")
        }
        if (socket != null || now - lastAttemptMs < RETRY_MS || !api.configured) return
        lastAttemptMs = now
        // Only the very first connection gets the wait: on later retries (PC asleep, no model on the PC)
        // the phone's own tracking, already running, keeps going instead of pausing for the grace time.
        connectStartMs = if (graceUsed) now - CONNECT_GRACE_MS else now
        graceUsed = true
        state = State.CONNECTING
        val ended = java.util.concurrent.atomic.AtomicBoolean(false)
        try {
            val ws = api.openHands(controlPort(), object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) { if (socket == null || webSocket === socket) handle(text) }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Log.w(TAG, "PC hand tracking link failed: ${t.message}")
                    ended.set(true)
                    // A link already dropped (cancelled after a stall) must not end a newer one.
                    if (webSocket === socket) lost(t.message ?: "link failed")
                }
                // The PC app closing says goodbye first; without answering, OkHttp never reports the link as closed
                // and the phone would never connect again.
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    ended.set(true)
                    if (webSocket === socket) lost(reason.ifBlank { "closed ($code)" })
                }
            })
            socket = ws
            // The link may already have failed before openHands returned it.
            if (ended.get()) lost("link failed")
        } catch (e: Exception) {
            lost(e.message ?: "unavailable")
        }
    }

    /** Links that failed or closed in a row without ever answering (reset by any answer). */
    @Volatile var failuresInARow = 0
        private set

    private fun lost(why: String) {
        socket = null
        failuresInARow++
        if (state != State.UNAVAILABLE) { state = State.OFF; reason = why }
        inFlight.set(0); sentAt.clear()
    }

    fun close() {
        socket?.close(1000, "bye"); socket = null; state = State.OFF
        inFlight.set(0); sentAt.clear()
    }

    private fun handle(text: String) {
        try {
            val o = JSONObject(text)
            when (o.optString("type")) {
                "ready" -> { state = State.READY; reason = ""; lastAnswerMs = SystemClock.uptimeMillis(); failuresInARow = 0 }
                "unavailable" -> { state = State.UNAVAILABLE; reason = o.optString("reason") }
                "hands" -> {
                    val id = o.getLong("id")
                    lastAnswerMs = SystemClock.uptimeMillis()
                    // The PC answers only the newest picture it has: older ones it skipped never get an
                    // answer. Count them as done too, or they would fill MAX_IN_FLIGHT for good and stall
                    // tracking every few seconds on a slower PC.
                    sentAt.keys.removeAll { it <= id }
                    inFlight.set(sentAt.size)
                    onResult?.invoke(id, o.optDouble("ms", 0.0).toLong(), parseHands(o))
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "bad hand result: ${e.message}")
        }
    }

    /** Sends one camera picture. Returns false (nothing sent) when the PC isn't ready or is still busy. */
    fun submit(id: Long, bitmap: Bitmap): Boolean {
        val ws = socket ?: return false
        if (state != State.READY || inFlight.get() >= MAX_IN_FLIGHT) return false
        val scale = MAX_SIDE.toFloat() / maxOf(bitmap.width, bitmap.height)
        val small = if (scale < 1f) Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true) else bitmap
        val out = ByteArrayOutputStream(32 * 1024)
        out.write(ByteBuffer.allocate(8).putLong(id).array())
        small.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        if (small !== bitmap) small.recycle()
        val bytes: ByteString = out.toByteArray().toByteString()
        if (!ws.send(bytes)) return false
        val now = SystemClock.uptimeMillis()
        sentAt[id] = now
        inFlight.set(sentAt.size)
        if (inFlight.get() == 1) lastAnswerMs = maxOf(lastAnswerMs, now - 1) // a stall is measured from the first unanswered picture
        lastSentMs = now
        return true
    }

    companion object {
        private const val TAG = "DeskVR-PcHands"
        /**
         * Longest side of the picture sent to the PC: the camera's own 640 x 480, not shrunk, so the
         * PC's 224 px hand crop is as sharp as on the phone (about 35 KB a picture, ~1 MB/s at 30 fps).
         */
        const val MAX_SIDE = 640
        const val JPEG_QUALITY = 80
        const val MAX_IN_FLIGHT = 2
        const val CONNECT_GRACE_MS = 3000L
        const val STALL_MS = 1000L
        const val RETRY_MS = 8000L
        const val RECONNECT_AFTER_STALL_MS = 5000L

        fun parseHands(o: JSONObject): List<Det> {
            val arr = o.optJSONArray("hands") ?: return emptyList()
            val out = ArrayList<Det>(arr.length())
            for (i in 0 until arr.length()) {
                val h = arr.getJSONObject(i)
                val lm = h.getJSONArray("lm")
                if (lm.length() < 63) continue
                out += Det(FloatArray(63) { lm.getDouble(it).toFloat() }, h.optString("label", "Right"), h.optDouble("score", 1.0).toFloat())
            }
            return out
        }
    }
}
