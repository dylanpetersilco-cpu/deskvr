package com.deskvr.core.input

/**
 * A keyboard shortcut written the way apps show it ("ctrl+win+space", "Ctrl + Alt + D"), parsed into the
 * PC link's key message: one key plus held modifiers. Used for Wispr Flow's hands-free shortcut.
 */
data class Hotkey(val key: String, val ctrl: Boolean = false, val alt: Boolean = false, val shift: Boolean = false, val win: Boolean = false) {
    companion object {
        /** Wispr Flow's Windows default for hands-free dictation (press once to start, again to stop). */
        const val WISPR_DEFAULT = "ctrl+win+space"

        private val KEYS = setOf("space", "enter", "tab", "esc", "backspace", "delete", "insert", "home", "end",
            "pageup", "pagedown", "left", "right", "up", "down", "capslock") + (1..12).map { "f$it" }

        /** Null when [text] isn't one key with modifiers (then the shortcut can't be sent). */
        fun parse(text: String): Hotkey? {
            val parts = text.lowercase().split('+', ' ', '-').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.isEmpty()) return null
            var ctrl = false; var alt = false; var shift = false; var win = false
            val keys = ArrayList<String>()
            for (p in parts) when (p) {
                "ctrl", "control", "ctl" -> ctrl = true
                "alt", "option" -> alt = true
                "shift" -> shift = true
                "win", "windows", "meta", "super", "cmd", "command" -> win = true
                "spacebar" -> keys += "space"
                "escape" -> keys += "esc"
                "return" -> keys += "enter"
                else -> keys += p
            }
            // A modifiers-only shortcut (e.g. Wispr's push-to-talk "ctrl+win") can't be tapped: it must be held.
            val key = keys.singleOrNull() ?: return null
            if (key !in KEYS && !(key.length == 1 && key[0].isLetterOrDigit())) return null
            if (!ctrl && !alt && !win && key.length == 1) return null // a bare letter would just type it
            return Hotkey(key, ctrl, alt, shift, win)
        }
    }
}
