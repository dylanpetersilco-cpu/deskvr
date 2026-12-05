package com.deskvr.core.input

/** Output of the virtual keyboard. */
sealed class KeyOutput {
    data class Text(val text: String) : KeyOutput()
    object Backspace : KeyOutput()
    object Enter : KeyOutput()
    object None : KeyOutput()
}

enum class KeyType { CHAR, SHIFT, CAPS, BACKSPACE, ENTER, SPACE, CLOSE, MIC }

/** A key in keyboard-local units (1 unit = one standard key width), row 0 at the top. */
data class Key(val label: String, val type: KeyType, val row: Int, val x: Float, val width: Float, val char: Char = ' ')

/** Large-key QWERTY layout with shift/caps, backspace, enter, space, a mic key and a ". / : -" row. Close lives on the suggestion bar. */
object KeyboardLayout {
    const val COLUMNS = 11f
    const val ROWS = 5

    val keys: List<Key> = buildList {
        fun row(r: Int, chars: String, startX: Float) {
            chars.forEachIndexed { i, c -> add(Key(c.toString(), KeyType.CHAR, r, startX + i, 1f, c)) }
        }
        row(0, "1234567890", 0f)
        add(Key("⌫", KeyType.BACKSPACE, 0, 10f, 1f))
        row(1, "qwertyuiop", 0f)
        add(Key("⏎", KeyType.ENTER, 1, 10f, 1f))
        add(Key("Caps", KeyType.CAPS, 2, 0f, 1f))
        row(2, "asdfghjkl", 1f)
        add(Key("⇧", KeyType.SHIFT, 3, 0f, 2f))
        row(3, "zxcvbnm", 2f)
        row(3, ",?", 9f)
        add(Key("Mic", KeyType.MIC, 4, 0f, 1f))
        row(4, "./:-", 1f)
        add(Key("@", KeyType.CHAR, 4, 5f, 1f, '@'))
        add(Key("space", KeyType.SPACE, 4, 6f, 5f))
    }

    /** Hit test in normalised panel coordinates (u right 0..1, v down 0..1). */
    fun hitTest(u: Float, v: Float): Key? {
        if (u < 0f || u > 1f || v < 0f || v > 1f) return null
        val row = (v * ROWS).toInt().coerceIn(0, ROWS - 1)
        val x = u * COLUMNS
        return keys.firstOrNull { it.row == row && x >= it.x && x < it.x + it.width }
    }
}

/** Shift is one-shot; caps is a toggle. */
class KeyboardState {
    var shift = false
        private set
    var caps = false
        private set

    fun press(key: Key): KeyOutput = when (key.type) {
        KeyType.SHIFT -> { shift = !shift; KeyOutput.None }
        KeyType.CAPS -> { caps = !caps; KeyOutput.None }
        KeyType.BACKSPACE -> KeyOutput.Backspace
        KeyType.ENTER -> KeyOutput.Enter
        KeyType.SPACE -> KeyOutput.Text(" ")
        KeyType.CLOSE, KeyType.MIC -> KeyOutput.None
        KeyType.CHAR -> {
            val upper = shift xor caps
            val c = if (upper) shifted(key.char) else key.char
            shift = false
            KeyOutput.Text(c.toString())
        }
    }

    fun label(key: Key): String =
        if (key.type == KeyType.CHAR && (shift xor caps)) shifted(key.char).toString() else key.label

    private fun shifted(c: Char): Char = when (c) {
        '1' -> '!'; '2' -> '@'; '3' -> '#'; '4' -> '$'; '5' -> '%'
        '6' -> '^'; '7' -> '&'; '8' -> '*'; '9' -> '('; '0' -> ')'
        '-' -> '_'; '/' -> '?'; '.' -> '>'; ',' -> '<'; ':' -> ';'
        else -> c.uppercaseChar()
    }
}
