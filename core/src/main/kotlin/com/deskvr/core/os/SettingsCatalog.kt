package com.deskvr.core.os

import com.deskvr.core.config.CameraLens
import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.config.GestureConfig
import com.deskvr.core.config.HandCompute
import com.deskvr.core.config.HandLook
import com.deskvr.core.config.PcConnection
import com.deskvr.core.config.PcVideoMode
import com.deskvr.core.dex.DexDesktopSize
import com.deskvr.core.jarvis.GeminiTts
import com.deskvr.core.screens.AspectPreset
import com.deskvr.core.screens.ResizeMode
import java.util.Locale

private typealias S = DeskVrSettings

/** The groups of settings, in order, on the phone's settings page and in Home > Settings alike. */
enum class SettingsSection(val label: String, val icon: String) {
    LENSES("Lenses and display", "lens"), CAMERA("Passthrough camera", "passthrough"), SCROLL("Two-finger scroll", "motion"),
    JARVIS("Jarvis and scenes", "mic"), SCREENS("Screens", "window"), PHONE_APPS("Phone apps", "phone"), PC("Windows PC", "pc"),
    HANDS("Hands", "hand"), TRACKING("Hand tracking (advanced)", "settings"), COMFORT("Comfort and accessibility", "brightness"),
    PERFORMANCE("Performance", "lowPower"),
}

/** One row of settings. [shown] hides rows that don't apply now (the ghost hand's fill while hands are animated). */
sealed class SettingItem {
    abstract val section: SettingsSection
    abstract val label: String
    abstract val shown: (S) -> Boolean
    /** Changing it only takes effect the next time VR starts (camera and hand-model choices). */
    abstract val nextStart: Boolean

    /** [get] and [set] work in the units shown; [text] writes the value out. */
    class Slider(override val section: SettingsSection, override val label: String, val min: Float, val max: Float, val format: String,
        val get: (S) -> Float, val set: (S, Float) -> S, override val shown: (S) -> Boolean = { true }, override val nextStart: Boolean = false,
        /** Too heavy to follow a finger (new picture buffers): applied when you let go. */
        val onRelease: Boolean = false) : SettingItem() {
        fun text(s: S): String = String.format(Locale.US, format, get(s))
    }
    class Switch(override val section: SettingsSection, override val label: String, val get: (S) -> Boolean, val set: (S, Boolean) -> S,
        override val shown: (S) -> Boolean = { true }, override val nextStart: Boolean = false) : SettingItem()
    class Choice(override val section: SettingsSection, override val label: String, val options: List<String>, val get: (S) -> Int, val set: (S, Int) -> S,
        override val shown: (S) -> Boolean = { true }, override val nextStart: Boolean = false) : SettingItem()
    class Text(override val section: SettingsSection, override val label: String, val number: Boolean, val get: (S) -> String, val set: (S, String) -> S,
        override val shown: (S) -> Boolean = { true }, override val nextStart: Boolean = false) : SettingItem()
}

/** Every setting, described once, so the headset and the phone can never offer different ones (OS7). Tested in SettingsCatalogTest. */
object SettingsCatalog {
    private val out = ArrayList<SettingItem>()
    private var sec = SettingsSection.LENSES

    private fun slider(label: String, min: Float, max: Float, format: String, get: (S) -> Float, shown: (S) -> Boolean = { true }, nextStart: Boolean = false,
        onRelease: Boolean = false, set: S.(Float) -> S) {
        out += SettingItem.Slider(sec, label, min, max, format, get, { s, v -> s.set(v) }, shown, nextStart, onRelease)
    }
    /** A slider on one of the gesture numbers. */
    private fun gesture(label: String, min: Float, max: Float, format: String, get: (GestureConfig) -> Float, set: GestureConfig.(Float) -> GestureConfig) =
        slider(label, min, max, format, { get(it.gestures) }) { v -> copy(gestures = gestures.set(v)) }
    private fun switch(label: String, get: (S) -> Boolean, shown: (S) -> Boolean = { true }, nextStart: Boolean = false, set: S.(Boolean) -> S) {
        out += SettingItem.Switch(sec, label, get, { s, v -> s.set(v) }, shown, nextStart)
    }
    private fun <T> choice(label: String, options: List<Pair<String, T>>, get: (S) -> T, shown: (S) -> Boolean = { true }, nextStart: Boolean = false, set: S.(T) -> S) {
        out += SettingItem.Choice(sec, label, options.map { it.first }, { s -> options.indexOfFirst { it.second == get(s) } },
            { s, i -> options.getOrNull(i)?.let { s.set(it.second) } ?: s }, shown, nextStart)
    }
    private fun text(label: String, get: (S) -> String, number: Boolean = false, shown: (S) -> Boolean = { true }, set: S.(String) -> S) {
        out += SettingItem.Text(sec, label, number, get, { s, v -> s.set(v) }, shown)
    }

    val ITEMS: List<SettingItem> = run {
        sec = SettingsSection.LENSES
        slider("View size (how much of each lens the picture fills)", 50f, 100f, "%.0f%%", { it.viewSize * 100f }) { copy(viewSize = it / 100f) }
        slider("Eye distance (IPD)", 50f, 80f, "%.1f mm", { it.ipdMm }) { copy(ipdMm = it) }
        slider("Field of view per eye", 60f, 120f, "%.0f°", { it.fovDeg }) { copy(fovDeg = it) }
        slider("Lens distortion k1", -0.5f, 1.5f, "%.3f", { it.k1 }) { copy(k1 = it) }
        slider("Lens distortion k2", -0.5f, 1.5f, "%.3f", { it.k2 }) { copy(k2 = it) }
        slider("Sharpness (lowered by itself if the phone slows or heats up)", 0.6f, 2f, "%.2f", { it.renderScale }, onRelease = true) { copy(renderScale = it) }
        switch("Sharp camera view (1920 x 1440 instead of 1280 x 960)", { it.passthroughHighRes }, nextStart = true) { copy(passthroughHighRes = it) }
        choice("Refresh rate", listOf("120 Hz" to 120, "60 Hz" to 60), { it.refreshHz }) { copy(refreshHz = it) }

        sec = SettingsSection.CAMERA
        switch("Show your room through the camera (off: dark void)", { it.passthroughEnabled }) { copy(passthroughEnabled = it) }
        slider("Zoom", 0.5f, 3f, "%.2fx", { it.passthroughZoom }) { copy(passthroughZoom = it) }
        // Only for an odd case: the phone's gravity sensor normally keeps the picture upright.
        choice("Turn the camera picture (only if it looks turned)", listOf(0, 90, 180, 270).map { "$it°" to it }, { it.cameraTurnDeg }, nextStart = true) { copy(cameraTurnDeg = it) }
        switch("Mirror the camera picture (left-right)", { it.cameraMirror }, nextStart = true) { copy(cameraMirror = it) }
        slider("Offset X", -0.5f, 0.5f, "%.2f", { it.passthroughOffsetX }) { copy(passthroughOffsetX = it) }
        slider("Offset Y", -0.5f, 0.5f, "%.2f", { it.passthroughOffsetY }) { copy(passthroughOffsetY = it) }
        slider("Opacity", 0f, 1f, "%.2f", { it.passthroughOpacity }) { copy(passthroughOpacity = it) }
        choice("Camera", listOf("Main wide" to CameraLens.MAIN_WIDE, "Ultrawide" to CameraLens.ULTRAWIDE), { it.cameraLens }, nextStart = true) { copy(cameraLens = it) }
        // ARCore then owns the camera: passthrough and hands use its picture, and it always uses the main camera.
        switch("Position tracking (lean and move, uses ARCore; main camera only)", { it.positionTracking }, nextStart = true) { copy(positionTracking = it) }
        switch("Double-tap the goggles to see your room (in a place or Home)", { it.doubleTapRoom }) { copy(doubleTapRoom = it) }
        switch("My real room as a glowing outline in places (needs position tracking)", { it.roomOutline }) { copy(roomOutline = it) }

        sec = SettingsSection.SCROLL
        switch("Scroll with two fingers held together (index + middle)", { it.twoFingerScroll }) { copy(twoFingerScroll = it) }
        switch("Reverse direction (off: fingers up scrolls the page down)", { it.twoFingerScrollReversed }) { copy(twoFingerScrollReversed = it) }

        sec = SettingsSection.JARVIS
        switch("Jarvis voice assistant (say \"Jarvis, ...\")", { it.jarvisEnabled }) { copy(jarvisEnabled = it) }
        switch("Jarvis answers out loud", { it.jarvisSpeaks }) { copy(jarvisSpeaks = it) }
        switch("Gemini voice for Jarvis (needs a Gemini API key and internet; phone voice otherwise)", { it.jarvisGeminiVoice }) { copy(jarvisGeminiVoice = it) }
        choice("Jarvis's Gemini voice", GeminiTts.VOICES.map { (n, d) -> "$n ($d)" to n }, { it.jarvisVoiceName }, { it.jarvisGeminiVoice }) { copy(jarvisVoiceName = it) }
        text("Gemini speech model", { it.jarvisGeminiModel }, shown = { it.jarvisGeminiVoice }) { copy(jarvisGeminiModel = it) }
        switch("Swipe an open palm sideways to change scene", { it.sceneSwipe }) { copy(sceneSwipe = it) }
        // Dictate on PC screens with Wispr Flow (your own copy, on the PC). Off: Jarvis types what you say.
        switch("Dictate with Wispr Flow on the PC", { it.wisprFlow }) { copy(wisprFlow = it) }
        text("Wispr Flow hands-free shortcut", { it.wisprHotkey }, shown = { it.wisprFlow }) { copy(wisprHotkey = it) }

        sec = SettingsSection.SCREENS
        slider("Default size (diagonal)", 5f, 55f, "%.0f in", { it.defaultDiagonalIn }) { copy(defaultDiagonalIn = it) }
        choice("Default shape", AspectPreset.entries.filter { it.ratio != null }.map { it.label to it }, { it.defaultAspect }) { copy(defaultAspect = it) }
        slider("Default distance", 0.5f, 4f, "%.2f m", { it.defaultDistanceM }) { copy(defaultDistanceM = it) }
        choice("When resizing", listOf("Reflow (more content)" to ResizeMode.REFLOW, "Zoom" to ResizeMode.ZOOM), { it.resizeMode }) { copy(resizeMode = it) }

        sec = SettingsSection.PHONE_APPS
        choice("Text size in phone apps and desktop", DexDesktopSize.entries.map { it.label to it }, { it.dexDesktop }) { copy(dexDesktop = it) }

        sec = SettingsSection.PC
        choice("Connection", listOf("USB-C cable" to PcConnection.USB, "Wi-Fi" to PcConnection.WIFI), { it.pcConnection }) { copy(pcConnection = it) }
        switch("Websites open in the PC's own browser (off: on the phone)", { it.appsOnPc }) { copy(appsOnPc = it) }
        choice("Video", listOf("Automatic" to PcVideoMode.AUTO, "H.264" to PcVideoMode.H264, "MJPEG" to PcVideoMode.MJPEG), { it.pcVideo }) { copy(pcVideo = it) }
        slider("Frames per second", 15f, 60f, "%.0f fps", { it.pcFps.toFloat() }) { copy(pcFps = it.toInt()) }
        slider("Video quality limit (0 = automatic)", 0f, 40f, "%.0f Mbit/s", { it.pcBitrateKbps / 1000f }) { copy(pcBitrateKbps = Math.round(it) * 1000) }
        text("PC address (Wi-Fi)", { it.pcHost }, shown = { it.pcConnection == PcConnection.WIFI }) { copy(pcHost = it.trim()) }
        text("Port", { it.pcPort.toString() }, number = true) { copy(pcPort = it.toIntOrNull()?.coerceIn(1, 65535) ?: pcPort) }

        sec = SettingsSection.HANDS
        switch("Hand tracking (off = keyboard and mouse only)", { it.handTrackingEnabled }) { copy(handTrackingEnabled = it) }
        switch("Mouse pointer jumps to the screen you look at", { it.mouseFollowsGaze }, { !it.handTrackingEnabled }) { copy(mouseFollowsGaze = it) }
        choice("Hand look", listOf("Animated" to HandLook.ANIMATED, "Ghost" to HandLook.GHOST, "Real" to HandLook.REAL, "Skeleton" to HandLook.VIRTUAL,
            "Both" to HandLook.BOTH, "Hidden" to HandLook.OFF), { it.handLook }) { copy(handLook = it) }
        slider("Ghost hand fill (0 = outline only)", 0f, 0.8f, "%.2f", { it.ghostHandOpacity }, { it.handLook == HandLook.GHOST }) { copy(ghostHandOpacity = it) }
        choice("Hand tracking runs on", listOf("PC" to HandCompute.PC, "Phone" to HandCompute.PHONE), { it.handCompute }, nextStart = true) { copy(handCompute = it) }
        switch("Phone's hand model on the graphics chip (off = main processor, cooler)", { it.handModelGpu }, nextStart = true) { copy(handModelGpu = it) }
        gesture("Grab sensitivity (higher = a looser fist grabs)", 0.45f, 0.80f, "%.2f", { it.fistCurlBelow }) { copy(fistCurlBelow = it, fistReleaseAbove = it + 0.25f) }
        gesture("Pinch sensitivity (higher = fingers can be further apart)", 0.15f, 0.4f, "%.2f", { it.pinchCloseRatio }) { copy(pinchCloseRatio = it, pinchOpenRatio = maxOf(pinchOpenRatio, it + 0.12f)) }
        gesture("Click time limit", 150f, 600f, "%.0f ms", { it.clickMaxMs.toFloat() }) { copy(clickMaxMs = it.toLong(), longPressMs = maxOf(longPressMs, it.toLong() + 150)) }
        switch("Glow and lift windows when your hand is over them", { it.hoverGlow }) { copy(hoverGlow = it) }
        switch("Vibrate on grab, release and clicks", { it.haptics }) { copy(haptics = it) }
        val real: (S) -> Boolean = { it.handLook == HandLook.REAL || it.handLook == HandLook.BOTH || it.handLook == HandLook.GHOST }
        slider("Real-hand edge softness", 0f, 1f, "%.2f", { it.handMaskSoftness }, real) { copy(handMaskSoftness = it) }
        slider("Real-hand outline size", 0.6f, 1.6f, "%.2fx", { it.handMaskSize }, real) { copy(handMaskSize = it) }
        gesture("Reach: hand at your chest", 12f, 45f, "%.0f cm", { it.reachNearM * 100f }) { copy(reachNearM = it / 100f) }
        gesture("Reach: arm stretched", 35f, 90f, "%.0f cm", { it.reachFarM * 100f }) { copy(reachFarM = it / 100f) }
        gesture("Depth smoothing (lower = steadier push/pull)", 0.1f, 3f, "%.2f Hz", { it.depthMinCutoff }) { copy(depthMinCutoff = it) }
        gesture("Held-window smoothing", 0f, 1f, "%.2f", { it.grabSmoothing }) { copy(grabSmoothing = it) }
        switch("Advanced: show pointer (debug dot where touches land)", { it.debugShowPointer }) { copy(debugShowPointer = it) }

        sec = SettingsSection.TRACKING
        slider("Hand tracking rate", 10f, 60f, "%.0f fps", { it.handTrackingFps.toFloat() }) { copy(handTrackingFps = it.toInt()) }
        gesture("Pinch open above", 0.3f, 1.4f, "%.2f", { it.pinchOpenRatio }) { copy(pinchOpenRatio = it) }
        gesture("Finger extended ratio", 1f, 1.4f, "%.2f", { it.fingerExtendRatio }) { copy(fingerExtendRatio = it) }
        gesture("Thumb extended (x palm width)", 0.3f, 1f, "%.2f", { it.thumbExtendPalmRatio }) { copy(thumbExtendPalmRatio = it) }
        gesture("Home pose hold (thumb, index and little finger)", 100f, 800f, "%.0f ms", { it.webPoseHoldMs.toFloat() }) { copy(webPoseHoldMs = it.toLong()) }
        gesture("Home pose drop", 50f, 500f, "%.0f ms", { it.webPoseDropMs.toFloat() }) { copy(webPoseDropMs = it.toLong()) }
        gesture("Home pose re-arm", 100f, 1500f, "%.0f ms", { it.webPoseRearmMs.toFloat() }) { copy(webPoseRearmMs = it.toLong()) }
        gesture("Hand smoothing when still (lower = steadier)", 0.2f, 3f, "%.2f Hz", { it.oneEuroMinCutoff }) { copy(oneEuroMinCutoff = it) }
        gesture("Hand follow speed when moving (higher = less lag)", 0f, 10f, "%.1f", { it.oneEuroBeta }) { copy(oneEuroBeta = it) }
        gesture("Your palm width", 6f, 11f, "%.1f cm", { it.palmWidthMeters * 100f }) { copy(palmWidthMeters = it / 100f) }
        slider("Camera position offset (sideways)", -0.08f, 0.08f, "%.3f m", { it.cameraOffsetX }, nextStart = true) { copy(cameraOffsetX = it) }
        slider("Camera position offset (up)", -0.08f, 0.08f, "%.3f m", { it.cameraOffsetY }, nextStart = true) { copy(cameraOffsetY = it) }

        sec = SettingsSection.COMFORT
        slider("Menu size", 80f, 140f, "%.0f%%", { it.uiScale * 100f }) { copy(uiScale = it / 100f) }
        switch("Reduce motion (fades instead of zooms and bounces)", { it.reduceMotion }) { copy(reduceMotion = it) }
        switch("High contrast (more solid panels, outlines, brighter text)", { it.highContrast }) { copy(highContrast = it) }
        switch("Frosted glass blur (turns off by itself in low-power mode)", { it.glassBlur }) { copy(glassBlur = it) }
        slider("Menu sound volume", 0f, 100f, "%.0f%%", { it.uiSoundVolume * 100f }) { copy(uiSoundVolume = it / 100f) }

        sec = SettingsSection.PERFORMANCE
        switch("Show performance numbers", { it.perfHud }) { copy(perfHud = it) }
        switch("Low-power mode (slower hands, less sharp, 60 Hz)", { it.lowPowerMode }) { copy(lowPowerMode = it) }
        out.toList()
    }

    fun rows(section: SettingsSection, s: DeskVrSettings): List<SettingItem> = ITEMS.filter { it.section == section && it.shown(s) }

    /** Everything back to its default, except pairing, set-up, favourites and what was opened last: those aren't preferences. */
    fun reset(cur: DeskVrSettings): DeskVrSettings = DeskVrSettings().copy(pcHost = cur.pcHost, pcPort = cur.pcPort, pcToken = cur.pcToken,
        pcConnection = cur.pcConnection, pcControlPort = cur.pcControlPort, pcCertPin = cur.pcCertPin, firstRunDone = cur.firstRunDone,
        favorites = cur.favorites, dexRecents = cur.dexRecents)
}
