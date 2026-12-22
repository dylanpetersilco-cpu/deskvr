package com.deskvr.core.jarvis

import com.deskvr.core.env.Environment
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.SnapLayout

/**
 * Apps and sites Jarvis can open by name. [spoken] are the words the speech model knows for it (every
 * word must be in the offline model's vocabulary; JarvisCatalogTest checks the list against a copy).
 * [kind] is the screen it opens on; [androidPackage] opens the phone app instead in DeX mode.
 */
enum class JarvisApp(val label: String, val spoken: List<String>, val kind: ScreenKind, val url: String, val androidPackage: String = "") {
    BROWSER("Browser", listOf("browser", "the browser", "a browser", "the internet", "google"), ScreenKind.BROWSER, "https://www.google.com/"),
    CLAUDE("Claude", listOf("claude"), ScreenKind.CLAUDE, "https://claude.ai/"),
    YOUTUBE("YouTube", listOf("youtube"), ScreenKind.YOUTUBE, "https://m.youtube.com/", "com.google.android.youtube"),
    INSTAGRAM("Instagram", listOf("instagram"), ScreenKind.BROWSER, "https://www.instagram.com/", "com.instagram.android"),
    DISNEY("Disney+", listOf("disney plus", "disney"), ScreenKind.BROWSER, "https://www.disneyplus.com/", "com.disney.disneyplus"),
    NETFLIX("Netflix", listOf("netflix"), ScreenKind.BROWSER, "https://www.netflix.com/", "com.netflix.mediaclient"),
    SPOTIFY("Spotify", listOf("spotify"), ScreenKind.BROWSER, "https://open.spotify.com/", "com.spotify.music"),
    TWITCH("Twitch", listOf("twitch"), ScreenKind.BROWSER, "https://www.twitch.tv/", "tv.twitch.android.app"),
    REDDIT("Reddit", listOf("reddit"), ScreenKind.BROWSER, "https://www.reddit.com/", "com.reddit.frontpage"),
    GMAIL("Gmail", listOf("gmail", "my email", "email"), ScreenKind.BROWSER, "https://mail.google.com/", "com.google.android.gm"),
    WIKIPEDIA("Wikipedia", listOf("wikipedia"), ScreenKind.BROWSER, "https://en.m.wikipedia.org/"),
    AMAZON("Amazon", listOf("amazon"), ScreenKind.BROWSER, "https://www.amazon.com/", "com.amazon.mShop.android.shopping"),
    MAPS("Maps", listOf("maps", "google maps"), ScreenKind.BROWSER, "https://www.google.com/maps", "com.google.android.apps.maps");

    /** True when [source] (a screen's address) is this app's site. */
    fun matches(source: String): Boolean {
        val site = com.deskvr.core.screens.SceneTransition.site(source)
        val mine = com.deskvr.core.screens.SceneTransition.site(url)
        return site.isNotEmpty() && (site == mine || site.endsWith(".$mine") || (this == MAPS && source.contains("/maps")))
    }
}

enum class Direction { LEFT, RIGHT, UP, DOWN }

/** How far a voice scroll goes. */
enum class ScrollAmount { LITTLE, NORMAL, PAGE, END }

/**
 * Which screen a command is for. FOCUSED is the one you are looking at (else the last one you used),
 * like a headset acting on the window under your gaze.
 */
sealed interface JarvisTarget {
    data object Focused : JarvisTarget
    data class App(val app: JarvisApp) : JarvisTarget
    data object Jarvis : JarvisTarget
    data object PcScreen : JarvisTarget
    /** The phone-shaped screen of the phone's own apps (menu > Phone). */
    data object Phone : JarvisTarget
}

/**
 * Everything Jarvis can do. A command is pure data; DeskVR's scene carries it out (VrScene.runJarvis),
 * so the same command works from your voice, from a typed line and from another program on the PC.
 */
sealed interface JarvisCommand {
    // Opening things
    data class OpenApp(val app: JarvisApp) : JarvisCommand
    data object OpenPcScreen : JarvisCommand
    data object OpenAllMonitors : JarvisCommand
    data object OpenJarvis : JarvisCommand
    /** The phone's own screen in VR, as the hand menu's Phone button ("show my phone"). */
    data object OpenPhoneScreen : JarvisCommand
    /** Home, the wall of everything you can open: shown, or put away. */
    data class Home(val open: Boolean) : JarvisCommand
    data class Search(val query: String, val onYouTube: Boolean = false) : JarvisCommand
    data class GoTo(val address: String) : JarvisCommand
    /**
     * "Open <name>" for a name that isn't on the hand menu ("open up google slides"): a PC program or
     * phone app by that name, else a website Jarvis knows, else the web's top result (see [OpenTargets]).
     */
    data class OpenAnything(val name: String) : JarvisCommand

    // One screen (the one you look at, or one named)
    data class Bigger(val target: JarvisTarget = JarvisTarget.Focused) : JarvisCommand
    data class Smaller(val target: JarvisTarget = JarvisTarget.Focused) : JarvisCommand
    data class SetSize(val diagonalIn: Int, val target: JarvisTarget = JarvisTarget.Focused) : JarvisCommand
    data class Move(val direction: Direction, val target: JarvisTarget = JarvisTarget.Focused) : JarvisCommand
    data class Nearer(val target: JarvisTarget = JarvisTarget.Focused) : JarvisCommand
    data class Further(val target: JarvisTarget = JarvisTarget.Focused) : JarvisCommand
    data class BringHere(val target: JarvisTarget = JarvisTarget.Focused) : JarvisCommand
    data class Maximize(val target: JarvisTarget = JarvisTarget.Focused) : JarvisCommand
    data class Minimize(val target: JarvisTarget = JarvisTarget.Focused) : JarvisCommand
    data class Close(val target: JarvisTarget = JarvisTarget.Focused) : JarvisCommand
    data class Focus(val target: JarvisTarget) : JarvisCommand
    data class Curve(val target: JarvisTarget = JarvisTarget.Focused) : JarvisCommand
    data class Pin(val on: Boolean, val target: JarvisTarget = JarvisTarget.Focused) : JarvisCommand
    data class Cinema(val on: Boolean) : JarvisCommand
    data object NextScreen : JarvisCommand
    data object WhereIs : JarvisCommand

    // On the page you look at
    data class Scroll(val direction: Direction, val amount: ScrollAmount = ScrollAmount.NORMAL) : JarvisCommand
    data class AutoScroll(val on: Boolean) : JarvisCommand
    data object Click : JarvisCommand
    data object Back : JarvisCommand
    data object Forward : JarvisCommand
    data object Reload : JarvisCommand
    data object PlayPause : JarvisCommand
    data object FullScreen : JarvisCommand
    data class Type(val text: String) : JarvisCommand
    /** Start (true) or stop dictation: Wispr Flow on the PC, or Jarvis's own one-sentence typing. */
    data class Dictate(val on: Boolean) : JarvisCommand
    data object Enter : JarvisCommand
    data object DeleteWord : JarvisCommand

    // Every screen
    data object CloseAll : JarvisCommand
    data object ShowAll : JarvisCommand
    data object Gather : JarvisCommand
    data class Layout(val layout: SnapLayout) : JarvisCommand
    data object Recenter : JarvisCommand
    data object Tidy : JarvisCommand
    /** Pin every open screen to its spot in the room (true), or release every pinned one, as the dock's Pin button. */
    data class PinAll(val on: Boolean) : JarvisCommand

    // Scenes
    data class SwitchScene(val name: String) : JarvisCommand
    data class SaveScene(val name: String?) : JarvisCommand
    data object NextScene : JarvisCommand
    data object PreviousScene : JarvisCommand
    data object ListScenes : JarvisCommand

    // The world around you
    data class SetEnvironment(val environment: Environment) : JarvisCommand
    data class PeekRoom(val on: Boolean) : JarvisCommand
    data class Passthrough(val on: Boolean) : JarvisCommand
    data class Tabletop(val on: Boolean) : JarvisCommand
    data class Keyboard(val on: Boolean) : JarvisCommand
    data class Hands(val shown: Boolean) : JarvisCommand
    data class LowPower(val on: Boolean) : JarvisCommand

    // Recording and the laptop view
    data class Record(val on: Boolean) : JarvisCommand
    data class ThirdPersonCamera(val on: Boolean) : JarvisCommand
    data class ShowVrView(val on: Boolean) : JarvisCommand

    // Sound and status
    data class Volume(val change: VolumeChange) : JarvisCommand
    data object Time : JarvisCommand
    data object Battery : JarvisCommand
    data object Status : JarvisCommand
    data class Timer(val minutes: Int) : JarvisCommand
    data object CancelTimer : JarvisCommand

    // Jarvis itself
    data object Help : JarvisCommand
    data object Hello : JarvisCommand
    data object Thanks : JarvisCommand
    data object Cancel : JarvisCommand
    data object Sleep : JarvisCommand
    data object Wake : JarvisCommand
    data object Repeat : JarvisCommand
    data object ExitVr : JarvisCommand
}

enum class VolumeChange { UP, DOWN, MUTE, UNMUTE, MAX }

/**
 * Commands whose last part is free text the fixed command list can't know (a search, an address, a
 * name). Jarvis asks for it ("Search for what?") and listens to the next sentence in free-form mode.
 */
enum class TextSlot(val question: String) {
    SEARCH("Search for what?"),
    SEARCH_YOUTUBE("What should I look for on YouTube?"),
    GO_TO("Which website?"),
    OPEN("Open what?"),
    TYPE("Go ahead, I'm typing."),
    SAVE_SCENE_AS("What should I call this scene?");

    fun complete(text: String): JarvisCommand? {
        val t = text.trim()
        if (t.isEmpty()) return null
        return when (this) {
            SEARCH -> JarvisCommand.Search(t)
            SEARCH_YOUTUBE -> JarvisCommand.Search(t, onYouTube = true)
            GO_TO -> if (OpenTargets.isAddress(t)) JarvisCommand.GoTo(t) else OPEN.complete(t)
            OPEN -> openCommand(t)
            TYPE -> JarvisCommand.Type(t)
            SAVE_SCENE_AS -> JarvisCommand.SaveScene(t)
        }
    }

    companion object {
        /** "open <name>": a hand-menu app, a web address, or anything else by name. Null when no name is left. */
        fun openCommand(name: String): JarvisCommand? {
            val clean = OpenTargets.cleanName(name)
            if (clean.isEmpty()) return null
            OpenTargets.app(clean)?.let { return JarvisCommand.OpenApp(it) }
            if (OpenTargets.isAddress(name)) return JarvisCommand.GoTo(name.trim())
            return JarvisCommand.OpenAnything(clean)
        }
    }
}
