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
) {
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
