package com.deskvr.core.interact

import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState

/**
 * Keyboard-and-mouse mode (hand tracking off): the screen you look at becomes the active one after a
 * short steady look, so a quick glance across doesn't steal focus (or the mouse pointer).
 */
class GazeFocus(var dwellMs: Long = 450L) {
    private var candidate: Int? = null
    private var since = 0L
    /** The screen last made active by looking. */
    var focused: Int? = null
        private set

    /** Feed the screen under the centre of view (null = none). Returns a screen id when it just became active. */
    fun update(lookedAt: Int?, nowMs: Long): Int? {
        if (lookedAt != candidate) { candidate = lookedAt; since = nowMs }
        val c = candidate ?: return null
        if (c != focused && nowMs - since >= dwellMs) { focused = c; return c }
        return null
    }

    /** Something else (a touch, a new screen) changed focus: keep in step without firing. */
    fun sync(id: Int?) { focused = id; candidate = id }
}

/** PC keyboard shortcuts that act on a screen in the headset (sent by the PC app, see deskvr_headset.py). */
enum class HeadsetCommand(val wire: String) {
    MOVE_LEFT("move_left"), MOVE_RIGHT("move_right"), MOVE_UP("move_up"), MOVE_DOWN("move_down"),
    NEARER("nearer"), FURTHER("further"), BIGGER("bigger"), SMALLER("smaller"),
    SELECT("select"), RECENTER("recenter"), MENU("menu"), TOGGLE_HANDS("toggle_hands"), TOGGLE_GHOST("toggle_ghost");

    companion object {
        fun of(wire: String): HeadsetCommand? = entries.firstOrNull { it.wire == wire }
    }
}

/** Step sizes for moving and resizing a screen from the keyboard. */
object ScreenNudge {
    const val TURN_DEG = 5f
    const val TILT_DEG = 4f
    const val DISTANCE_STEP = 1.15f
    const val SIZE_STEP = 1.1f

    /** The screen after one key press, or null when [cmd] is not a move/resize command. */
    fun apply(s: ScreenState, cmd: HeadsetCommand): ScreenState? {
        val p = s.pose
        val turn = Math.toRadians(TURN_DEG.toDouble()).toFloat()
        val tilt = Math.toRadians(TILT_DEG.toDouble()).toFloat()
        fun pose(np: ScreenPose) = s.copy(pose = np.clamped())
        fun size(k: Float) = s.copy(size = ScreenSize.clamp(ScreenSize(s.size.widthIn * k, s.size.heightIn * k), lockAspect = true))
        return when (cmd) {
            // Positive yaw turns toward the left (ScreenPose.direction x = -sin(yaw)).
            HeadsetCommand.MOVE_LEFT -> pose(p.copy(yaw = p.yaw + turn))
            HeadsetCommand.MOVE_RIGHT -> pose(p.copy(yaw = p.yaw - turn))
            HeadsetCommand.MOVE_UP -> pose(p.copy(pitch = p.pitch + tilt))
            HeadsetCommand.MOVE_DOWN -> pose(p.copy(pitch = p.pitch - tilt))
            HeadsetCommand.NEARER -> pose(p.copy(distance = p.distance / DISTANCE_STEP))
            HeadsetCommand.FURTHER -> pose(p.copy(distance = p.distance * DISTANCE_STEP))
            HeadsetCommand.BIGGER -> size(SIZE_STEP)
            HeadsetCommand.SMALLER -> size(1f / SIZE_STEP)
            else -> null
        }
    }
}
