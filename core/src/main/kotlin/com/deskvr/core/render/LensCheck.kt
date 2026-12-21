package com.deskvr.core.render

/**
 * Lens check (DECISIONS 141): a head-locked grid of straight lines and ONE "Lens shape" control, so the lens
 * correction can be matched to whatever goggles the phone sits in. A wrong correction makes straight things
 * bow, most of all near the edges, and makes the world swim as the head turns.
 *
 * The control sets k1; k2 follows at the generic preset's ratio (0.34 / 0.55), so one slider moves the whole
 * correction along a shape that already fits most phone goggles.
 */
object LensCheck {
    const val MIN = -0.2f
    const val MAX = 1.2f
    /** k2 / k1 of the generic preset (k1 0.34, k2 0.55). */
    const val K2_RATIO = 0.55f / 0.34f

    /** The grid's distance in front of the eyes (metres), line spacing and how far it reaches each way. */
    const val DISTANCE_M = 1.5f
    const val SPACING_M = 0.15f
    const val EXTENT_M = 3.0f
    const val LINE_HALF_M = 0.003f
    /** Every Nth line is brighter, and the centre lines brightest. */
    const val MAJOR_EVERY = 4

    data class Corrections(val k1: Float, val k2: Float)

    fun corrections(shape: Float): Corrections {
        val s = shape.coerceIn(MIN, MAX)
        return Corrections(s, s * K2_RATIO)
    }

    /** The slider's position for a saved correction (k1 is the shape). */
    fun shapeOf(k1: Float): Float = k1.coerceIn(MIN, MAX)

    /** One grid line: offset from the centre (metres), vertical or not, and how bright (0 minor, 1 major, 2 centre). */
    data class Line(val offset: Float, val vertical: Boolean, val weight: Int)

    fun lines(): List<Line> {
        val n = (EXTENT_M / SPACING_M).toInt()
        val out = ArrayList<Line>()
        for (vertical in listOf(true, false)) for (i in -n..n) {
            val w = when { i == 0 -> 2; i % MAJOR_EVERY == 0 -> 1; else -> 0 }
            out += Line(i * SPACING_M, vertical, w)
        }
        return out
    }
}
