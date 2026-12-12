package com.deskvr.core.screens

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class AspectPreset(val label: String, val ratio: Float?) {
    R16_9("16:9", 16f / 9f),
    R21_9("21:9", 21f / 9f),
    R4_3("4:3", 4f / 3f),
    R9_16("9:16", 9f / 16f),
    FREE("free", null);
}

enum class ResizeMode { REFLOW, ZOOM }

/**
 * Physical screen size in inches: a real-world size in the 3D scene (1 in = 2.54 cm at its distance),
 * NOT a resolution. A bigger virtual screen is the same source pixels spread wider; see [ContentSizing].
 *
 * Limits: from a phone (about 5 in diagonal) to about a 50 in TV, each side 2..50 in. Within that a
 * 6 in phone, 11 in tablet, 14 in laptop, 24/27/32 in monitor and 45 in ultrawide are all reachable.
 */
data class ScreenSize(val widthIn: Float, val heightIn: Float) {
    val diagonalIn: Float get() = sqrt(widthIn * widthIn + heightIn * heightIn)
    val aspect: Float get() = widthIn / heightIn
    val widthM: Float get() = widthIn * INCH
    val heightM: Float get() = heightIn * INCH
    val isPortrait: Boolean get() = heightIn > widthIn

    /** Landscape <-> portrait. */
    fun rotated() = ScreenSize(heightIn, widthIn)

    companion object {
        const val INCH = 0.0254f
        const val MIN_SIDE_IN = 2f
        const val MAX_SIDE_IN = 100f // doubled (Dylan, 12 Dec): max size twice what it was; min unchanged
        const val MIN_DIAGONAL_IN = 5f
        const val MAX_DIAGONAL_IN = 110f
        /** Phone, tablet, laptop, desktop, large desktop, 32 in, 45 in ultrawide-class, 50 in. */
        val DIAGONAL_PRESETS = floatArrayOf(6f, 11f, 14f, 24f, 27f, 32f, 45f, 50f, 70f, 90f)

        /** Size from a diagonal and aspect (width/height), then clamped keeping the aspect when possible. */
        fun fromDiagonal(diagonalIn: Float, aspect: Float): ScreenSize {
            val h = diagonalIn / sqrt(aspect * aspect + 1f)
            return clamp(ScreenSize(h * aspect, h), lockAspect = true)
        }

        /**
         * Keeps each side in 2..50 in and the diagonal in 5..55 in. With [lockAspect], scales uniformly
         * when that can satisfy every limit; otherwise (an impossible aspect such as 60x2) each side
         * is clamped independently, then the diagonal.
         */
        fun clamp(s: ScreenSize, lockAspect: Boolean): ScreenSize {
            val w = max(s.widthIn, 1e-3f); val h = max(s.heightIn, 1e-3f)
            if (lockAspect) {
                val d = sqrt(w * w + h * h)
                val sMin = maxOf(MIN_SIDE_IN / w, MIN_SIDE_IN / h, MIN_DIAGONAL_IN / d)
                val sMax = minOf(MAX_SIDE_IN / w, MAX_SIDE_IN / h, MAX_DIAGONAL_IN / d)
                if (sMin <= sMax) {
                    val k = 1f.coerceIn(sMin, sMax)
                    return ScreenSize(w * k, h * k)
                }
            }
            var cw = w.coerceIn(MIN_SIDE_IN, MAX_SIDE_IN)
            var ch = h.coerceIn(MIN_SIDE_IN, MAX_SIDE_IN)
            val d = sqrt(cw * cw + ch * ch)
            if (d < MIN_DIAGONAL_IN || d > MAX_DIAGONAL_IN) {
                val k = d.coerceIn(MIN_DIAGONAL_IN, MAX_DIAGONAL_IN) / d
                cw = (cw * k).coerceIn(MIN_SIDE_IN, MAX_SIDE_IN); ch = (ch * k).coerceIn(MIN_SIDE_IN, MAX_SIDE_IN)
            }
            return ScreenSize(cw, ch)
        }

        fun fromMeters(wM: Float, hM: Float) = ScreenSize(wM / INCH, hM / INCH)
    }
}

/** Pixel resolution of a screen's content. */
data class ContentResolution(val width: Int, val height: Int)

object ContentSizing {
    /** Density so that a 32 in 16:9 screen (27.9 in wide) is ~1920 px wide. */
    val PX_PER_INCH: Float = 1920f / (32f * 16f / sqrt(16f * 16f + 9f * 9f))
    const val MAX_LONG = 2560
    const val MAX_SHORT = 1440
    /** Small (phone/tablet-sized) screens still get a usable page: at least this many pixels on the short side. */
    const val MIN_SHORT = 720

    fun forSize(size: ScreenSize, scale: Float = 1f): ContentResolution {
        var w = size.widthIn * PX_PER_INCH * scale
        var h = size.heightIn * PX_PER_INCH * scale
        val long = max(w, h); val short = min(w, h)
        val k = min(1f, min(MAX_LONG / long, MAX_SHORT / short))
        w *= k; h *= k
        val up = min(MIN_SHORT / min(w, h), MAX_LONG / max(w, h))
        if (up > 1f) { w *= up; h *= up }
        return ContentResolution(even(w), even(h))
    }

    /** REFLOW recomputes the resolution (more content); ZOOM keeps it (content scales). */
    fun onResize(mode: ResizeMode, newSize: ScreenSize, current: ContentResolution, scale: Float = 1f): ContentResolution =
        when (mode) {
            ResizeMode.REFLOW -> forSize(newSize, scale)
            ResizeMode.ZOOM -> {
                // Keep pixel count but follow a rotation so text isn't stretched.
                val portraitNow = newSize.isPortrait
                val portraitRes = current.height > current.width
                if (portraitNow != portraitRes) ContentResolution(current.height, current.width) else current
            }
        }

    private fun even(v: Float): Int = max(2, (v / 2f).roundToInt() * 2)
}

/** Cycles through diagonal presets keeping the current aspect. */
object SizePresets {
    fun next(current: ScreenSize): ScreenSize {
        val d = current.diagonalIn
        val nextDiag = ScreenSize.DIAGONAL_PRESETS.firstOrNull { it > d + 0.5f } ?: ScreenSize.DIAGONAL_PRESETS.first()
        return ScreenSize.fromDiagonal(nextDiag, current.aspect)
    }

    fun withAspect(current: ScreenSize, preset: AspectPreset): ScreenSize {
        val r = preset.ratio ?: return current
        return ScreenSize.fromDiagonal(current.diagonalIn, r)
    }
}
