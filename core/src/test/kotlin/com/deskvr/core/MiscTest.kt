package com.deskvr.core

import com.deskvr.core.input.KeyOutput
import com.deskvr.core.input.KeyType
import com.deskvr.core.input.KeyboardLayout
import com.deskvr.core.input.KeyboardState
import com.deskvr.core.net.MjpegParser
import com.deskvr.core.perf.ThermalAction
import com.deskvr.core.perf.ThermalPolicy
import com.deskvr.core.perf.UpdateThrottle
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiscTest {
    private fun jpeg(n: Int, fill: Byte): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + ByteArray(n) { fill } + byteArrayOf(0xFF.toByte(), 0xD9.toByte())

    @Test fun mjpegWithContentLength() {
        val f1 = jpeg(100, 1); val f2 = jpeg(50, 2)
        val stream = ("--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${f1.size}\r\n\r\n").toByteArray() + f1 +
            ("\r\n--frame\r\nContent-Type: image/jpeg\r\nContent-Length: ${f2.size}\r\n\r\n").toByteArray() + f2 + "\r\n".toByteArray()
        val p = MjpegParser()
        val out = ArrayList<ByteArray>()
        // Feed in awkward 7-byte chunks.
        var i = 0
        while (i < stream.size) { val n = minOf(7, stream.size - i); out += p.feed(stream, i, n); i += n }
        assertEquals(2, out.size)
        assertArrayEquals(f1, out[0]); assertArrayEquals(f2, out[1])
    }

    @Test fun mjpegWithoutContentLengthUsesMarkers() {
        val f = jpeg(30, 5)
        val p = MjpegParser()
        val out = p.feed(("--x\r\n\r\n").toByteArray() + f + ("--x\r\n\r\n").toByteArray() + f)
        assertEquals(2, out.size)
    }

    @Test fun keyboardShiftCapsAndSpecialKeys() {
        val st = KeyboardState()
        val q = KeyboardLayout.keys.first { it.char == 'q' }
        val shift = KeyboardLayout.keys.first { it.type == KeyType.SHIFT }
        val caps = KeyboardLayout.keys.first { it.type == KeyType.CAPS }
        assertEquals(KeyOutput.Text("q"), st.press(q))
        st.press(shift)
        assertEquals(KeyOutput.Text("Q"), st.press(q))
        assertEquals(KeyOutput.Text("q"), st.press(q)) // shift is one-shot
        st.press(caps)
        assertEquals(KeyOutput.Text("Q"), st.press(q))
        assertEquals(KeyOutput.Text("Q"), st.press(q))
        for (c in listOf('.', '/', ':', '-')) assertTrue(KeyboardLayout.keys.any { it.char == c })
        assertEquals(KeyOutput.Backspace, st.press(KeyboardLayout.keys.first { it.type == KeyType.BACKSPACE }))
        assertEquals(KeyOutput.Enter, st.press(KeyboardLayout.keys.first { it.type == KeyType.ENTER }))
        assertEquals(KeyOutput.Text(" "), st.press(KeyboardLayout.keys.first { it.type == KeyType.SPACE }))
    }

    @Test fun keyboardHitTest() {
        val k = KeyboardLayout.hitTest(0.5f / KeyboardLayout.COLUMNS, 1.5f / KeyboardLayout.ROWS)
        assertEquals('q', k!!.char)
        assertEquals(KeyType.SPACE, KeyboardLayout.hitTest(0.7f, 0.95f)!!.type)
        // No key overlaps another in the same row.
        for (r in 0 until KeyboardLayout.ROWS) {
            val row = KeyboardLayout.keys.filter { it.row == r }.sortedBy { it.x }
            for (i in 1 until row.size) assertTrue(row[i].x >= row[i - 1].x + row[i - 1].width - 1e-4f)
            assertTrue(row.last().x + row.last().width <= KeyboardLayout.COLUMNS + 1e-4f)
        }
    }

    @Test fun thermalPolicyAndThrottle() {
        assertEquals(ThermalAction.NONE, ThermalPolicy.actionFor(0, false))
        assertEquals(ThermalAction.OFFER_LOW_POWER, ThermalPolicy.actionFor(3, false))
        assertEquals(ThermalAction.SHOW_WARNING, ThermalPolicy.actionFor(3, true))
        assertEquals(ThermalAction.FORCE_LOW_POWER, ThermalPolicy.actionFor(4, false))
        val t = UpdateThrottle(100)
        assertTrue(t.shouldUpdate(false, 0))
        assertFalse(t.shouldUpdate(false, 50))
        assertTrue(t.shouldUpdate(true, 60))
        assertTrue(t.shouldUpdate(false, 170))
    }
}
