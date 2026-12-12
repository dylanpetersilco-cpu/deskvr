package com.deskvr.core.screens

/** What a screen shows. */
enum class ScreenKind { BROWSER, CLAUDE, YOUTUBE, PC_MONITOR, TEST_PATTERN }

/** Pure state of one floating screen (no GL or Android objects). */
data class ScreenState(
    val id: Int,
    val kind: ScreenKind,
    val pose: ScreenPose,
    val size: ScreenSize,
    val curved: Boolean = false,
    val resolution: ContentResolution = ContentSizing.forSize(size),
    /** URL for web screens; for PC screens "monitor:N", "window:HWND" or a bare monitor number (old layouts). */
    val source: String = "",
    /** Lean of the panel about its horizontal axis, radians (positive = top away from you). See [ScreenOrientation]. */
    val tilt: Float = 0f,
    /** Turn of the panel about its vertical axis, radians (positive = faces more to your left). */
    val turn: Float = 0f,
    /** Corner resizing keeps the width:height ratio (default). Off = freeform width and height. */
    val aspectLocked: Boolean = true,
    /** Hidden from view; its stream is paused. Brought back by Home (gather) or Show all. */
    val minimized: Boolean = false,
) {
    // Always drawn straight: tilt and turn (from old saved layouts) are ignored (Dylan, 12 Dec: no rotating).
    val rect: WorldRect get() = WorldRect.forScreen(pose, size, curved)
    val isWeb: Boolean get() = kind == ScreenKind.BROWSER || kind == ScreenKind.CLAUDE || kind == ScreenKind.YOUTUBE
}

object ScreenLimits {
    const val MAX_WEB_SCREENS = 4
    const val MAX_PC_SCREENS = 10
    const val CAP_MESSAGE = "You already have 4 web screens open. Close one to open another."

    fun canAdd(existing: List<ScreenState>, kind: ScreenKind): Boolean = when (kind) {
        ScreenKind.BROWSER, ScreenKind.CLAUDE, ScreenKind.YOUTUBE -> existing.count { it.isWeb } < MAX_WEB_SCREENS
        ScreenKind.PC_MONITOR -> existing.count { it.kind == ScreenKind.PC_MONITOR } < MAX_PC_SCREENS
        ScreenKind.TEST_PATTERN -> true
    }
}
