package com.deskvr.net

import android.util.Log
import android.view.KeyEvent
import com.deskvr.core.input.PcInput
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * Mouse and keyboard to one Windows display, or to one shared app window when [window] is set
 * (the PC maps the pointer onto that window and brings it to the front), through the companion's
 * input bridge (a WebSocket). OFF unless "Allow mouse and keyboard" is turned on in the PC app.
 * Shared by the H.264 and MJPEG screen types. Reconnects on demand, never blocks the GL thread.
 */
class PcControl(private val api: PcApi, private val monitor: Int, private val controlPort: Int, private val window: Long? = null) {
    @Volatile private var socket: WebSocket? = null
    @Volatile private var lastAttemptMs = 0L
    val connected get() = socket != null
    /** The PC closed the link with 4003: mouse and keyboard control is turned off in the PC app. */
    @Volatile var refusedOff = false
        private set

    fun open() {
        val now = System.currentTimeMillis()
        // While refused, ask again only every 10 s (the PC applies the tick without a restart).
        if (socket != null || now - lastAttemptMs < (if (refusedOff) 10_000 else 3000)) return
        lastAttemptMs = now
        // Set when this link ends, even if that happens before openControl has returned it.
        val ended = java.util.concurrent.atomic.AtomicBoolean(false)
        try {
            val ws = api.openControl(controlPort, object : WebSocketListener() {
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    ended.set(true)
                    Log.w(TAG, "Control socket failed: ${t.message}"); if (socket === webSocket) socket = null
                }
                override fun onOpen(webSocket: WebSocket, response: Response) { refusedOff = false }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    if (code == 4003) refusedOff = true
                    webSocket.close(1000, null)
                }
                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (code == 4003) refusedOff = true
                    ended.set(true)
                    if (socket === webSocket) socket = null
                }
            })
            socket = ws
            if (ended.get()) socket = null
        } catch (e: Exception) { Log.w(TAG, "Control unavailable: ${e.message}") }
    }

    private fun send(m: Map<String, Any>) {
        // OkHttp queues messages until the link is open, so the first pinch after connecting isn't lost.
        if (socket == null) open()
        socket?.send(PcInput.toJson(m))
    }

    fun move(u: Float, v: Float) = send(PcInput.forWindow(PcInput.move(monitor, u, v), window))
    fun down(u: Float, v: Float, b: PcInput.Button = PcInput.Button.LEFT) = send(PcInput.forWindow(PcInput.down(monitor, u, v, b), window))
    fun up(u: Float, v: Float, b: PcInput.Button = PcInput.Button.LEFT) = send(PcInput.forWindow(PcInput.up(monitor, u, v, b), window))
    fun click(u: Float, v: Float, b: PcInput.Button) { down(u, v, b); up(u, v, b) }
    /** Cursor onto another Windows display (drag and drop across displays); the held button stays down. */
    fun moveOn(otherMonitor: Int, u: Float, v: Float) = send(PcInput.move(otherMonitor, u, v))
    fun upOn(otherMonitor: Int, u: Float, v: Float, b: PcInput.Button = PcInput.Button.LEFT) = send(PcInput.up(otherMonitor, u, v, b))
    fun scroll(u: Float, v: Float, dx: Int, dy: Int) { if (dx != 0 || dy != 0) send(PcInput.forWindow(PcInput.scroll(monitor, u, v, dx, dy), window)) }
    fun text(t: String) { if (t.isNotEmpty()) send(PcInput.text(t)) }
    /** This display's top window to the front on the PC (no-op for a single shared window: input already focuses it). */
    fun focusDisplay() { if (window == null) send(PcInput.focus(monitor)) }

    /** A key from a Bluetooth/USB keyboard on the phone, with Ctrl/Alt/Shift/Win held as pressed. */
    fun key(event: KeyEvent) {
        if (event.action != KeyEvent.ACTION_DOWN) return
        val name = keyName(event.keyCode)
        val ctrl = event.isCtrlPressed; val alt = event.isAltPressed; val win = event.isMetaPressed
        when {
            name != null -> send(PcInput.key(name, ctrl, alt, event.isShiftPressed, win))
            ctrl || alt || win -> {
                // Shortcuts such as Ctrl+C: send the plain letter with the modifiers.
                val c = event.getUnicodeChar(0)
                if (c != 0) send(PcInput.key(String(Character.toChars(c)).lowercase(), ctrl, alt, event.isShiftPressed, win))
            }
            else -> { val c = event.unicodeChar; if (c != 0) text(String(Character.toChars(c))) }
        }
    }

    /** A shortcut tapped on the PC with modifiers held (Wispr Flow's hands-free key). Returns false with no link. */
    fun chord(key: String, ctrl: Boolean, alt: Boolean, shift: Boolean, win: Boolean): Boolean {
        open()
        if (socket == null) return false
        send(PcInput.key(key, ctrl, alt, shift, win))
        return true
    }

    fun close() { socket?.close(1000, "bye"); socket = null }

    companion object {
        private const val TAG = "DeskVR-PcControl"

        fun keyName(code: Int): String? = when (code) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "enter"
            KeyEvent.KEYCODE_DEL -> "backspace"; KeyEvent.KEYCODE_FORWARD_DEL -> "delete"
            KeyEvent.KEYCODE_TAB -> "tab"; KeyEvent.KEYCODE_ESCAPE -> "esc"; KeyEvent.KEYCODE_SPACE -> null
            KeyEvent.KEYCODE_DPAD_LEFT -> "left"; KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
            KeyEvent.KEYCODE_DPAD_UP -> "up"; KeyEvent.KEYCODE_DPAD_DOWN -> "down"
            KeyEvent.KEYCODE_MOVE_HOME -> "home"; KeyEvent.KEYCODE_MOVE_END -> "end"
            KeyEvent.KEYCODE_PAGE_UP -> "pageup"; KeyEvent.KEYCODE_PAGE_DOWN -> "pagedown"
            KeyEvent.KEYCODE_INSERT -> "insert"; KeyEvent.KEYCODE_SYSRQ -> "printscreen"
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> "playpause"
            KeyEvent.KEYCODE_VOLUME_UP -> "volumeup"; KeyEvent.KEYCODE_VOLUME_DOWN -> "volumedown"; KeyEvent.KEYCODE_VOLUME_MUTE -> "volumemute"
            in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> "f${code - KeyEvent.KEYCODE_F1 + 1}"
            else -> null
        }
    }
}
