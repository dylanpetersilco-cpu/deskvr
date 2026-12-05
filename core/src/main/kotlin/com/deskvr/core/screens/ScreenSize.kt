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

/** Physical screen size in inches. Rectangles only; each side is kept within 10..50 in. */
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
        const val MIN_SIDE_IN = 10f
        const val MAX_SIDE_IN = 50f
        val DIAGONAL_PRESETS = floatArrayOf(10f, 15f, 24f, 32f, 43f, 50f)

        /** Size from a diagonal and aspect (width/height), then clamped keeping the aspect when possible. */
        fun fromDiagonal(diagonalIn: Float, aspect: Float): ScreenSize {
            val h = diagonalIn / sqrt(aspect * aspect + 1f)
            return clamp(ScreenSize(h * aspect, h), lockAspect = true)
        }

        /**
         * Clamps each side to 10..50 in. With [lockAspect], scales uniformly when that can satisfy
         * both limits; otherwise (impossible aspect, e.g. 10x60) each side is clamped independently.
         */
        fun clamp(s: ScreenSize, lockAspect: Boolean): ScreenSize {
            if (!lockAspect) return ScreenSize(
                s.widthIn.coerceIn(MIN_SIDE_IN, MAX_SIDE_IN), s.heightIn.coerceIn(MIN_SIDE_IN, MAX_SIDE_IN))
            val w = max(s.widthIn, 1e-3f); val h = max(s.heightIn, 1e-3f)
            val sMin = max(MIN_SIDE_IN / w, MIN_SIDE_IN / h)
            val sMax = min(MAX_SIDE_IN / w, MAX_SIDE_IN / h)
            return if (sMin <= sMax) {
                val k = 1f.coerceIn(sMin, sMax)
                ScreenSize(w * k, h * k)
            } else clamp(s, lockAspect = false)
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

    fun forSize(size: ScreenSize, scale: Float = 1f): ContentResolution {
        var w = size.widthIn * PX_PER_INCH * scale
        var h = size.heightIn * PX_PER_INCH * scale
        val long = max(w, h); val short = min(w, h)
        val k = min(1f, min(MAX_LONG / long, MAX_SHORT / short))
        w *= k; h *= k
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
