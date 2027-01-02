package com.deskvr.core

import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandLandmarks
import com.deskvr.core.hand.HandMaskBuilder
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Not a check: writes pictures of the ghost hands when DESKVR_GHOST_LMS names a file of real hand
 * landmarks ("image w h x0 y0 z0 ... x20 y20 z20" per line, from MediaPipe) and DESKVR_GHOST_OUT a folder.
 * Each picture: the photo with ghost hands on top (as over passthrough), and the same hands over a dark screen.
 */
class GhostPreviewTest {
    @Test fun writePreview() {
        val lms = System.getenv("DESKVR_GHOST_LMS") ?: return
        val outDir = File(System.getenv("DESKVR_GHOST_OUT") ?: return).apply { mkdirs() }
        val fill = (System.getenv("DESKVR_GHOST_FILL") ?: "0.28").toFloat()
        val byImage = File(lms).readLines().filter { it.isNotBlank() }.groupBy { it.split(" ")[0] }
        for ((img, lines) in byImage) {
            val photo = ImageIO.read(File(img))
            val w = photo.width; val h = photo.height; val aspect = w.toFloat() / h
            val masks = lines.map { line ->
                val p = line.split(" ")
                val xyz = FloatArray(63) { p[3 + it].toFloat() }
                HandMaskBuilder.build(HandLandmarks(xyz, Hand.RIGHT, w, h), aspect, HandMaskBuilder.GHOST_SIZE, HandMaskBuilder.GHOST_SOFTNESS)
            }
            val out = BufferedImage(w * 2, h, BufferedImage.TYPE_INT_RGB)
            val ghost = intArrayOf(230, 236, 245)
            for (y in 0 until h) for (x in 0 until w) {
                val ax = x.toFloat() / w * aspect; val ay = 1f - y.toFloat() / h
                var a = 0f
                for (m in masks) a = maxOf(a, m.ghostAlpha(ax, ay, fill))
                val rgb = photo.getRGB(x, y)
                val bgA = intArrayOf((rgb shr 16) and 255, (rgb shr 8) and 255, rgb and 255)
                val bgB = if (((x / 24) + (y / 24)) % 2 == 0) intArrayOf(32, 44, 72) else intArrayOf(22, 24, 30)
                fun mix(bg: IntArray): Int {
                    val c = IntArray(3) { (bg[it] * (1 - a) + ghost[it] * a).toInt().coerceIn(0, 255) }
                    return (c[0] shl 16) or (c[1] shl 8) or c[2]
                }
                out.setRGB(x, y, mix(bgA)); out.setRGB(x + w, y, mix(bgB))
            }
            ImageIO.write(out, "png", File(outDir, File(img).nameWithoutExtension + "-ghost.png"))
        }
    }
}
