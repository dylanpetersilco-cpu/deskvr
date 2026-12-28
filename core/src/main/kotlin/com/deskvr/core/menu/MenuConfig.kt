package com.deskvr.core.menu

import com.deskvr.core.screens.ScreenKind

/**
 * Something Home, the dock or Jarvis can open. [kind] null = not a screen: an action (Recenter). [icon] is one of
 * DeskVR's own glyphs (no trademarked logos). [androidPackage]: the phone's own app for a website.
 */
data class MenuItem(val label: String, val kind: ScreenKind?, val url: String, val icon: String, val androidPackage: String = "")

/** The nine first favourites of Home (the buttons of the hand menu that Home replaced on 22 Dec). */
object MenuConfig {
    // Disney+ and Instagram (Dylan, 13 Dec): web pages on a browser screen (on the PC's own browser when
    // paired, so Disney+'s copy protection works). Original glyphs, no logos.
    val DISNEY_PLUS = MenuItem("Disney+", ScreenKind.BROWSER, "https://www.disneyplus.com/", "tv", "com.disney.disneyplus")
    val INSTAGRAM = MenuItem("Instagram", ScreenKind.BROWSER, "https://www.instagram.com/", "camera", "com.instagram.android")
    /** Jarvis's own screen (18 Dec). */
    val JARVIS = MenuItem("Jarvis", ScreenKind.JARVIS, "", "mic")
    /** Your phone (Dylan, 18 Dec: "mirror my phone into the VR headset"): its home screen and apps on a phone-shaped screen. */
    val PHONE = MenuItem("Phone", ScreenKind.PHONE, "", "phone")

    val DEFAULT_ITEMS = listOf(
        MenuItem("Browser", ScreenKind.BROWSER, "https://www.google.com/", "browser"),
        MenuItem("Claude", ScreenKind.CLAUDE, "https://claude.ai/", "assistant"),
        MenuItem("YouTube", ScreenKind.YOUTUBE, "https://m.youtube.com/", "video"),
        DISNEY_PLUS,
        INSTAGRAM,
        MenuItem("PC Screen", ScreenKind.PC_MONITOR, "", "pc"),
        JARVIS,
        PHONE,
        // Like a headset's quick menu: a button that always recenters, for when the palm hold doesn't read.
        MenuItem("Recenter", null, "", "recenter"),
    )
}
