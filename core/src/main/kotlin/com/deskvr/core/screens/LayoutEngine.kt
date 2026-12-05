package com.deskvr.core.screens

import kotlin.math.PI
import kotlin.math.atan

enum class SnapLayout(val label: String) {
    ROW_OF_3("Row of 3"),
    GRID_2X2("2 x 2"),
    CENTER_PLUS_SIDES("Big centre + 2 sides"),
}

/** Arranges screens. All angles are around the head; screens always face the head. */
object LayoutEngine {
    const val GAP_M = 0.06f

    /** Angular width (radians) a screen occupies at a given distance. */
    fun angularWidth(widthM: Float, distance: Float): Float = 2f * atan(widthM / (2f * distance))

    /**
     * Places screens side by side on an arc centred on [centerYaw], all at [distance].
     * Order of the list is left-to-right.
     */
    fun arc(screens: List<ScreenState>, centerYaw: Float, distance: Float, pitch: Float = 0f): List<ScreenState> {
        if (screens.isEmpty()) return screens
        val gapAng = angularWidth(GAP_M, distance)
        val widths = screens.map { angularWidth(it.size.widthM, distance) }
        val total = widths.sum() + gapAng * (screens.size - 1)
        // Left edge has the largest yaw (positive yaw = left).
        var cursor = centerYaw + total / 2f
        return screens.mapIndexed { i, s ->
            val yaw = cursor - widths[i] / 2f
            cursor -= widths[i] + gapAng
            s.copy(pose = ScreenPose(yaw, pitch, distance).clamped())
        }
    }

    /** "Gather screens in front of me": everything on one arc in front of the current gaze. */
    fun gather(screens: List<ScreenState>, headYaw: Float, distance: Float): List<ScreenState> {
        // Keep the current left-to-right order (sorted by yaw relative to gaze, larger = more left).
        val ordered = screens.sortedByDescending { wrapAngle(it.pose.yaw - headYaw) }
        if (ordered.size <= 4) return arc(ordered, headYaw, distance)
        // Two rows when there are many screens.
        val top = ordered.take((ordered.size + 1) / 2)
        val bottom = ordered.drop(top.size)
        val rowPitch = 0.22f
        return arc(top, headYaw, distance, rowPitch) + arc(bottom, headYaw, distance, -rowPitch)
    }

    /**
     * Snap the first screens into a preset layout in front of [headYaw]. Screens beyond the layout's
     * slots are gathered on a row below. Sizes are set by the layout.
     */
    fun snap(screens: List<ScreenState>, layout: SnapLayout, headYaw: Float, distance: Float): List<ScreenState> {
        if (screens.isEmpty()) return screens
        val ordered = screens.sortedByDescending { wrapAngle(it.pose.yaw - headYaw) }
        return when (layout) {
            SnapLayout.ROW_OF_3 -> {
                val slots = ordered.take(3).map { it.resized(ScreenSize.fromDiagonal(27f, 16f / 9f)) }
                arc(slots, headYaw, distance) + overflow(ordered.drop(3), headYaw, distance)
            }
            SnapLayout.GRID_2X2 -> {
                val slots = ordered.take(4).map { it.resized(ScreenSize.fromDiagonal(27f, 16f / 9f)) }
                val top = slots.take(2); val bottom = slots.drop(2)
                val rowPitch = rowPitchFor(slots.first().size.heightM, distance)
                arc(top, headYaw, distance, rowPitch) + arc(bottom, headYaw, distance, -rowPitch) +
                    overflow(ordered.drop(4), headYaw, distance)
            }
            SnapLayout.CENTER_PLUS_SIDES -> {
                val center = ordered.getOrNull(1) ?: ordered[0]
                val sides = ordered.filter { it !== center }.take(2)
                val big = center.resized(ScreenSize.fromDiagonal(40f, 16f / 9f))
                val portrait = sides.map { it.resized(ScreenSize(14f, 25f)) }
                val row = when (portrait.size) {
                    0 -> listOf(big)
                    1 -> listOf(portrait[0], big)
                    else -> listOf(portrait[0], big, portrait[1])
                }
                arc(row, headYaw, distance) + overflow(ordered.filter { it !== center && it !in sides }, headYaw, distance)
            }
        }
    }

    private fun ScreenState.resized(s: ScreenSize) = copy(size = s, resolution = ContentSizing.forSize(s))

    private fun rowPitchFor(heightM: Float, distance: Float): Float =
        atan((heightM / 2f + GAP_M / 2f) / distance)

    private fun overflow(rest: List<ScreenState>, headYaw: Float, distance: Float): List<ScreenState> =
        if (rest.isEmpty()) rest else arc(rest, headYaw, distance + 0.3f, -0.55f)

    /** Position for a newly spawned screen: in front of the gaze at the default distance. */
    fun spawnPose(headYaw: Float, headPitch: Float, distance: Float): ScreenPose =
        ScreenPose(headYaw, headPitch.coerceIn(-0.4f, 0.4f), distance).clamped()

    fun wrapAngle(a: Float): Float {
        var x = a
        val twoPi = (2 * PI).toFloat()
        while (x > PI) x -= twoPi
        while (x < -PI) x += twoPi
        return x
    }

    /** True if no two flat screens on the same row overlap in yaw (used by tests and sanity checks). */
    fun overlaps(a: ScreenState, b: ScreenState): Boolean {
        if (kotlin.math.abs(a.pose.pitch - b.pose.pitch) > 0.05f) return false
        val wa = angularWidth(a.size.widthM, a.pose.distance) / 2f
        val wb = angularWidth(b.size.widthM, b.pose.distance) / 2f
        return kotlin.math.abs(wrapAngle(a.pose.yaw - b.pose.yaw)) < wa + wb - 1e-4f
    }
}
