package com.deskvr.core

import com.deskvr.core.hand.HandMaskBuilder
import org.junit.Test
import java.io.File

/** Writes a picture of the ghost hands (open hand and fist) when DESKVR_GHOST_PREVIEW names a file. Not a check. */
class GhostPreviewTest {
    @Test fun writePreview() {
        val out = System.getenv("DESKVR_GHOST_PREVIEW") ?: return
        val aspect = HandFixtures.W.toFloat() / HandFixtures.H
        val hands = listOf(HandFixtures.openPalm(), HandFixtures.build(false, false, false, false, false),
            HandFixtures.build(true, false, false, false, true, pinch = true))
        val w = HandFixtures.W; val h = HandFixtures.H
        val sb = StringBuilder("P6\n${w * hands.size} $h\n255\n")
        val bytes = java.io.ByteArrayOutputStream()
        bytes.write(sb.toString().toByteArray())
        val masks = hands.map { HandMaskBuilder.build(it, aspect, size = HandMaskBuilder.GHOST_SIZE, softness = HandMaskBuilder.GHOST_SOFTNESS) }
        for (y in 0 until h) for (k in hands.indices) for (x in 0 until w) {
            val a = masks[k].ghostAlpha(x.toFloat() / w * aspect, 1f - y.toFloat() / h, 0.30f)
            // Backdrop: a dark "screen" stripe so see-through is visible.
            val bg = if ((x / 40 + y / 40) % 2 == 0) floatArrayOf(40f, 60f, 110f) else floatArrayOf(25f, 28f, 35f)
            val fg = floatArrayOf(235f, 242f, 255f)
            for (c in 0..2) bytes.write((bg[c] * (1 - a) + fg[c] * a).toInt().coerceIn(0, 255))
        }
        File(out).writeBytes(bytes.toByteArray())
    }
}
