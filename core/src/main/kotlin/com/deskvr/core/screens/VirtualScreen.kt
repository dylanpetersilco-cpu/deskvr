package com.deskvr.core.screens

/** What a screen shows. */
/**
 * DEX_DESKTOP / DEX_APP: phone-only DeX mode, a phone virtual display with Android apps on it.
 * JARVIS = the voice assistant's own screen (18 Dec): what it heard, what it did, what you can say.
 * PHONE: "your phone" as a phone-shaped screen (portrait, the phone's own size and density) in either
 * mode: its home screen and apps, touched with a pinch.
 * MEDIA: a photo or video of the phone's, opened from Home > Files. New kinds go at the end (saved layouts use the names).
 */
enum class ScreenKind { BROWSER, CLAUDE, YOUTUBE, PC_MONITOR, TEST_PATTERN, DEX_DESKTOP, DEX_APP, JARVIS, PHONE, MEDIA }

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
    /** Pinned to a real place in the room (a wall, above the desk): stays there when you walk or take the goggles off. */
    val pinned: Boolean = false,
    /** Where a pinned screen is in the saved room frame (see core.room.RoomFrame), or null if the room isn't known. */
    val roomPos: com.deskvr.core.math.Vec3? = null,
) {
    // Always drawn straight: tilt and turn (from old saved layouts) are ignored (Dylan, 12 Dec: no rotating).
    val rect: WorldRect get() = WorldRect.forScreen(pose, size, curved)
    val isWeb: Boolean get() = kind == ScreenKind.BROWSER || kind == ScreenKind.CLAUDE || kind == ScreenKind.YOUTUBE
    /** Shows one of the phone's own virtual displays (DeX desktop, DeX app window or the phone screen). */
    val isDex: Boolean get() = kind == ScreenKind.DEX_DESKTOP || kind == ScreenKind.DEX_APP || kind == ScreenKind.PHONE
}

object ScreenLimits {
    const val MAX_WEB_SCREENS = 4
    const val MAX_PC_SCREENS = 10
    /** Each one may hold a video decoder. */
    const val MAX_MEDIA_SCREENS = 3
    const val CAP_MESSAGE = "You already have 4 web screens open. Close one to open another."

    fun canAdd(existing: List<ScreenState>, kind: ScreenKind): Boolean = when (kind) {
        ScreenKind.BROWSER, ScreenKind.CLAUDE, ScreenKind.YOUTUBE -> existing.count { it.isWeb } < MAX_WEB_SCREENS
        ScreenKind.PC_MONITOR -> existing.count { it.kind == ScreenKind.PC_MONITOR } < MAX_PC_SCREENS
        ScreenKind.TEST_PATTERN -> true
        ScreenKind.MEDIA -> existing.count { it.kind == ScreenKind.MEDIA } < MAX_MEDIA_SCREENS
        // One Jarvis screen: asking for it again brings the open one forward.
        ScreenKind.JARVIS -> existing.none { it.kind == ScreenKind.JARVIS }
        // One DeX desktop; the rest of the phone's virtual displays are single-app windows.
        ScreenKind.DEX_DESKTOP -> existing.none { it.kind == ScreenKind.DEX_DESKTOP } && existing.count { it.isDex } < com.deskvr.core.dex.Dex.MAX_DISPLAYS
        ScreenKind.DEX_APP -> existing.count { it.isDex } < com.deskvr.core.dex.Dex.MAX_DISPLAYS
        // One phone screen (it is "the" phone); it shares the phone's display budget with DeX mode.
        ScreenKind.PHONE -> existing.none { it.kind == ScreenKind.PHONE } && existing.count { it.isDex } < com.deskvr.core.dex.Dex.MAX_DISPLAYS
    }
}
