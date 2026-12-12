package com.deskvr.core.input

/**
 * Messages the headset sends to the PC companion's input bridge (JSON over a WebSocket).
 * Built here, as plain maps, so the mapping is testable without Android or a network.
 *
 * Coordinates are 0..1 across the Windows display that the virtual screen shows (x right, y down),
 * so a pointer on virtual monitor 2 lands on Windows display 2, whatever its resolution or position.
 */
object PcInput {
    enum class Button(val wire: String) { LEFT("left"), RIGHT("right"), MIDDLE("middle") }

    fun move(monitor: Int, u: Float, v: Float) = mapOf("type" to "move", "monitor" to monitor, "x" to clamp01(u), "y" to clamp01(v))
    fun down(monitor: Int, u: Float, v: Float, button: Button = Button.LEFT) =
        mapOf("type" to "down", "monitor" to monitor, "x" to clamp01(u), "y" to clamp01(v), "button" to button.wire)
    fun up(monitor: Int, u: Float, v: Float, button: Button = Button.LEFT) =
        mapOf("type" to "up", "monitor" to monitor, "x" to clamp01(u), "y" to clamp01(v), "button" to button.wire)
    /** Wheel notches: positive dy scrolls up (Windows convention), positive dx scrolls right. */
    fun scroll(monitor: Int, u: Float, v: Float, dx: Int, dy: Int) =
        mapOf("type" to "scroll", "monitor" to monitor, "x" to clamp01(u), "y" to clamp01(v), "dx" to dx, "dy" to dy)
    /**
     * Aims a pointer message at one shared app window instead of a display: the PC maps x/y onto that
     * window's current rectangle and brings it to the front on press. [window] is the HWND from "window:HWND".
     */
    fun forWindow(msg: Map<String, Any>, window: Long?): Map<String, Any> =
        if (window == null) msg else msg + ("window" to window)
    fun text(text: String) = mapOf("type" to "text", "text" to text.take(500))
    /** Bring the top window of a Windows display to the front (keyboard focus follows the headset's focus). */
    fun focus(monitor: Int) = mapOf("type" to "focus", "monitor" to monitor)
    /** A key with modifiers, e.g. combo("c", ctrl = true). Names follow pc-server's KEY_NAMES. */
    fun key(name: String, ctrl: Boolean = false, alt: Boolean = false, shift: Boolean = false, win: Boolean = false) =
        mapOf("type" to "key", "key" to name, "ctrl" to ctrl, "alt" to alt, "shift" to shift, "win" to win)

    /**
     * Turns a pinch-drag on page content into wheel notches: [notchFraction] of the screen's height
     * per notch. Dragging the content UP (v decreasing) scrolls DOWN the page, like a touchscreen.
     */
    class ScrollAccumulator(private val notchFraction: Float = 0.03f) {
        private var accX = 0f; private var accY = 0f
        fun reset() { accX = 0f; accY = 0f }
        /** Returns (dx, dy) notches to send for a drag of (du, dv) and keeps the remainder. */
        fun add(du: Float, dv: Float): Pair<Int, Int> {
            accX += du / notchFraction; accY += dv / notchFraction
            val nx = accX.toInt(); val ny = accY.toInt()
            accX -= nx; accY -= ny
            return Pair(-nx, ny)
        }
    }

    /** Escapes a map of primitives to JSON (no dependency on org.json in core). */
    fun toJson(m: Map<String, Any>): String = m.entries.joinToString(",", "{", "}") { (k, v) ->
        "\"$k\":" + when (v) {
            is String -> "\"" + v.flatMap { escape(it) }.joinToString("") + "\""
            is Float -> if (v.isFinite()) v.toString() else "0"
            else -> v.toString()
        }
    }

    private fun escape(c: Char): List<Char> = when (c) {
        '"' -> listOf('\\', '"'); '\\' -> listOf('\\', '\\')
        '\n' -> listOf('\\', 'n'); '\r' -> listOf('\\', 'r'); '\t' -> listOf('\\', 't')
        else -> if (c < ' ') "\\u%04x".format(c.code).toList() else listOf(c)
    }

    private fun clamp01(f: Float) = if (f.isNaN()) 0.5f else f.coerceIn(0f, 1f)
}
