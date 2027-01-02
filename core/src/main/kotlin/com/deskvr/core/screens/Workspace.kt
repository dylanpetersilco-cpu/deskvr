package com.deskvr.core.screens

import kotlin.math.abs
import kotlin.math.min

/**
 * Orientation presets for one screen (the "orient" button cycles them). Screens on the arc already
 * face your head left-right; these add the directions a real monitor arm gives you.
 */
enum class ScreenOrientation(val label: String) {
    UPRIGHT("Upright"),
    /** Tilted so the screen faces your eyes, wherever it is above or below you. */
    FACE_ME("Facing you"),
    /** Top leaned back 20 degrees, like a laptop lid or a low desk monitor. */
    LEAN_BACK("Leaned back"),
    TURN_LEFT("Turned left"),
    TURN_RIGHT("Turned right");

    /** (tilt, turn) in radians for a screen at [pose]. */
    fun angles(pose: ScreenPose): Pair<Float, Float> = when (this) {
        UPRIGHT -> 0f to 0f
        FACE_ME -> -pose.pitch to 0f
        LEAN_BACK -> LEAN_RAD to 0f
        TURN_LEFT -> 0f to TURN_RAD
        TURN_RIGHT -> 0f to -TURN_RAD
    }

    companion object {
        const val LEAN_RAD = 0.349f   // 20 degrees
        const val TURN_RAD = 0.436f   // 25 degrees

        /** Which preset [s] is in now (UPRIGHT if it matches none, e.g. a FACE_ME screen moved since). */
        fun of(s: ScreenState): ScreenOrientation = entries.firstOrNull { o ->
            val (t, r) = o.angles(s.pose)
            o != UPRIGHT && abs(t - s.tilt) < 1e-3f && abs(r - s.turn) < 1e-3f && (t != 0f || r != 0f)
        } ?: UPRIGHT

        /** The next preset after [s]'s current one; FACE_ME is skipped for a screen at eye level (same as upright). */
        fun next(s: ScreenState): ScreenState {
            var o = of(s)
            do { o = entries[(o.ordinal + 1) % entries.size] } while (o == FACE_ME && abs(s.pose.pitch) < 0.05f)
            val (t, r) = o.angles(s.pose)
            return s.copy(tilt = t, turn = r)
        }

        /** After moving a FACE_ME screen, keep it facing you at its new height. */
        fun follow(before: ScreenState, after: ScreenState): ScreenState =
            if (of(before) == FACE_ME) after.copy(tilt = -after.pose.pitch, turn = 0f) else after
    }
}

/** Fits content of one aspect inside a panel of another without stretching (letterbox / pillarbox). */
object ContentFit {
    /** Fraction of the panel's width and height the content fills, each in (0, 1]. */
    fun scale(panelAspect: Float, contentAspect: Float): Pair<Float, Float> {
        if (!(panelAspect > 0f) || !(contentAspect > 0f) || !panelAspect.isFinite() || !contentAspect.isFinite()) return 1f to 1f
        return if (contentAspect >= panelAspect) 1f to (panelAspect / contentAspect)
        else (contentAspect / panelAspect) to 1f
    }

    /** Panel uv (0..1, v down) -> content uv, or null when the point is on the bars. */
    fun toContent(u: Float, v: Float, panelAspect: Float, contentAspect: Float): Pair<Float, Float>? {
        val (sx, sy) = scale(panelAspect, contentAspect)
        val cu = (u - 0.5f) / sx + 0.5f
        val cv = (v - 0.5f) / sy + 0.5f
        if (cu < -1e-4f || cu > 1.0001f || cv < -1e-4f || cv > 1.0001f) return null
        return cu.coerceIn(0f, 1f) to cv.coerceIn(0f, 1f)
    }
}

/** Maximize, minimize and restore for one screen. */
object WindowOps {
    /** Size a maximized screen gets: a 45-inch-class screen 1.1 m away, keeping its aspect. */
    const val MAX_DIAGONAL_IN = 45f
    const val MAX_DISTANCE_M = 1.1f

    /** Straight in front of the gaze, 45 in diagonal (or as big as the limits allow for its aspect), upright. */
    fun maximized(s: ScreenState, headYaw: Float, headPitch: Float): ScreenState {
        val size = ScreenSize.fromDiagonal(MAX_DIAGONAL_IN, s.size.aspect)
        return s.copy(
            pose = ScreenPose(headYaw, headPitch.coerceIn(-0.3f, 0.3f), MAX_DISTANCE_M).clamped(),
            size = size, resolution = ContentSizing.forSize(size), tilt = 0f, turn = 0f, minimized = false,
        )
    }

    /** True when [s] looks like the result of [maximized] (so the button restores instead). */
    fun isMaximized(s: ScreenState): Boolean =
        abs(s.size.diagonalIn - min(MAX_DIAGONAL_IN, ScreenSize.fromDiagonal(MAX_DIAGONAL_IN, s.size.aspect).diagonalIn)) < 0.5f &&
            abs(s.pose.distance - MAX_DISTANCE_M) < 0.02f

    /** Brings every minimized screen back. */
    fun showAll(screens: List<ScreenState>): List<ScreenState> = screens.map { if (it.minimized) it.copy(minimized = false) else it }
}

/**
 * Named workspaces: a few save slots, each a whole arrangement (which screens, where, how big, how
 * turned). Stored with [LayoutCodec], so a workspace is exactly what auto-save keeps for the last session.
 */
object Workspaces {
    /** The save slots are the scene slots (see [Scenes]). */
    const val SLOTS = Scenes.SLOTS

    fun slotName(i: Int) = Scenes.defaultName(i)

    /** Short summary for the slot button: "3 PC + 1 web", or "Empty". Reads scene text and older bare layouts. */
    fun summary(encoded: String): String = summaryOf(SceneCodec.decode(encoded, 0).screens)

    fun summaryOf(list: List<ScreenState>): String {
        if (list.isEmpty()) return "Empty"
        val pc = list.count { it.kind == ScreenKind.PC_MONITOR }
        val web = list.count { it.isWeb }
        val jarvis = list.count { it.kind == ScreenKind.JARVIS }
        val other = list.size - pc - web - jarvis
        return listOfNotNull(pc.takeIf { it > 0 }?.let { "$it PC" }, web.takeIf { it > 0 }?.let { "$it web" },
            jarvis.takeIf { it > 0 }?.let { "Jarvis" }, other.takeIf { it > 0 }?.let { "$it other" }).joinToString(" + ")
    }
}
