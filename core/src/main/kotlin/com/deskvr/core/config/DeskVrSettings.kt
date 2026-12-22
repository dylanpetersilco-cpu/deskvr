package com.deskvr.core.config

import com.deskvr.core.screens.AspectPreset
import com.deskvr.core.screens.ResizeMode

enum class CameraLens { MAIN_WIDE, ULTRAWIDE }

/**
 * How your hands look in VR.
 * GHOST: white, see-through hand silhouettes with a brighter outline, shaped from the tracked hand
 * (the look of headset "passthrough hands"; default). Needs no camera picture, so it also works with
 * passthrough off.
 * REAL: your real hands from the camera, cut out and drawn in front of the screens.
 * VIRTUAL: translucent glow skeleton. BOTH: real hands with a soft glow outline. OFF: nothing drawn.
 */
/**
 * How your hands are drawn. ANIMATED = a rendered 3D hand moved by the tracked joints, no camera pixels at
 * all (DECISIONS 123, the default). GHOST and REAL use the camera picture of your hand; VIRTUAL is the
 * skeleton. In a virtual environment the camera looks are swapped for ANIMATED (see RenderPlan).
 */
enum class HandLook { GHOST, REAL, VIRTUAL, BOTH, OFF, ANIMATED }

/**
 * How the headset reaches the Windows PC. USB (default) uses `adb reverse`, so the PC is 127.0.0.1:
 * it works on networks that stop devices talking to each other (school and work Wi-Fi).
 */
enum class PcConnection { WIFI, USB }

/** Where the hand-tracking model runs. PC: the phone sends small camera pictures, the PC finds the hands. */
enum class HandCompute { PC, PHONE }

/** Video format for PC screens. AUTO = H.264 when the companion offers it, else MJPEG. */
enum class PcVideoMode { AUTO, H264, MJPEG }

/** What DeskVR runs on: the Windows PC/laptop (the brief's main mode) or the phone alone (DeX mode). */
enum class StartMode { PC, DEX }

/** All user settings. Pure data so it can be unit tested and shared by UI and renderer. */
data class DeskVrSettings(
    // Optics
    val ipdMm: Float = 63f,
    val fovDeg: Float = 90f,
    val k1: Float = 0.34f,
    val k2: Float = 0.55f,
    /**
     * Eye-buffer resolution relative to half the phone screen. Above 1 is supersampling: the lens
     * pre-distortion stretches the middle of each eye picture (about 1.9x with the default k1/k2), so a
     * 1.0 buffer is upscaled exactly where you read. 1.5 is the most the phone is asked for; the
     * dynamic resolution controller lowers it (never below 1.0) when frames slow or the phone heats up.
     */
    val renderScale: Float = DEFAULT_RENDER_SCALE,
    /** Camera passthrough at 1920 x 1440 (true) or the older 1280 x 960 (false). */
    val passthroughHighRes: Boolean = true,
    val refreshHz: Int = 120,
    /** How much of each eye's half of the screen the picture fills (1 = as large as the lens allows). */
    val viewSize: Float = 1.0f,
    /** Phone sits in the headset with the power/volume buttons facing DOWN (default: up). */
    val buttonsDown: Boolean = false,
    // Passthrough
    val passthroughEnabled: Boolean = true,
    val passthroughZoom: Float = 1.0f,
    val passthroughOffsetX: Float = 0f,
    val passthroughOffsetY: Float = 0f,
    val passthroughOpacity: Float = 0.85f,
    val cameraLens: CameraLens = CameraLens.MAIN_WIDE,
    /** Position tracking (6DoF) with ARCore: leaning and shifting move the view. Off = rotation only (3DoF). On by default since Dylan chose it (10 Dec 2026): without it screens slid whenever the phone moved. */
    val positionTracking: Boolean = true,
    /** Virtual place shown instead of your room (core.env.Environment name). "ROOM" = the real room (default). */
    val environment: String = "ROOM",
    /** Double-tap the goggles to fade the real room in and out while an environment is chosen. */
    val doubleTapRoom: Boolean = true,
    /** Your real floor, desk, walls and chair as a glowing outline inside the places (needs position tracking, RR1). */
    val roomOutline: Boolean = true,
    /** Two-finger scroll: index and middle together, pointed at a screen, then moved (DECISIONS 129). */
    val twoFingerScroll: Boolean = true,
    /** Flip the two-finger scroll both ways (default: fingers up scrolls the page down, as Dylan asked). */
    val twoFingerScrollReversed: Boolean = false,
    /** Jarvis, the voice assistant (18 Dec): listens for "Jarvis, ..." while VR runs. Offline, on the phone. */
    val jarvisEnabled: Boolean = true,
    /** Jarvis answers out loud (the phone's own text-to-speech). Off: answers only on its screen. */
    val jarvisSpeaks: Boolean = true,
    /** Jarvis speaks with a Gemini voice when a Gemini API key is saved (18 Dec). The key is NOT kept here. */
    val jarvisGeminiVoice: Boolean = true,
    /** Gemini speech model (core.jarvis.GeminiTts.DEFAULT_MODEL unless changed). */
    val jarvisGeminiModel: String = com.deskvr.core.jarvis.GeminiTts.DEFAULT_MODEL,
    /** Gemini prebuilt voice name. */
    val jarvisVoiceName: String = com.deskvr.core.jarvis.GeminiTts.DEFAULT_VOICE,
    /** Open palm toward you, swiped sideways: next / previous scene (18 Dec). */
    val sceneSwipe: Boolean = true,
    /** Dictate (dock, "Jarvis, dictate") presses Wispr Flow's hands-free shortcut on the PC (18 Dec). */
    val wisprFlow: Boolean = true,
    /** That shortcut, as Wispr Flow shows it ("ctrl+win+space" is its Windows default for hands-free). */
    val wisprHotkey: String = com.deskvr.core.input.Hotkey.WISPR_DEFAULT,
    /** Extra clockwise turn of the camera picture (0/90/180/270), only if it still looks wrong. */
    val cameraTurnDeg: Int = 0,
    /** Flip the camera picture left-to-right. */
    val cameraMirror: Boolean = false,
    // Screens
    val defaultDiagonalIn: Float = 32f,
    val defaultAspect: AspectPreset = AspectPreset.R16_9,
    val defaultDistanceM: Float = 1.2f,
    val resizeMode: ResizeMode = ResizeMode.REFLOW,
    // PC companion
    val pcHost: String = "",
    val pcPort: Int = 8765,
    /** The PC's hand-tracking/control port as it last reported it (0 = not known yet: pcPort + 1). */
    val pcControlPort: Int = 0,
    val pcToken: String = "",
    /** SHA-256 of the PC's TLS certificate (hex). "" = learn it on the next connection (trust on first use). */
    val pcCertPin: String = "",
    val pcConnection: PcConnection = PcConnection.USB,
    /** Browser, Claude and YouTube open on the PC (in a window on a PC screen) instead of running on the phone. */
    val appsOnPc: Boolean = true,
    /** Keyboard-and-mouse mode: looking at another PC screen for a moment moves the mouse pointer onto it. */
    val mouseFollowsGaze: Boolean = true,
    val pcVideo: PcVideoMode = PcVideoMode.AUTO,
    val pcFps: Int = 30,
    /** 0 = let the companion pick (about 6 Mbit/s per 1080p30 screen). */
    val pcBitrateKbps: Int = 0,
    // Hand tracking
    val handTrackingFps: Int = 30,
    /** Off = keyboard-and-mouse mode: no hand tracking at all, the camera only shows passthrough. */
    val handTrackingEnabled: Boolean = true,
    /** Run the hand model on the PC when it offers it (falls back to the phone by itself). */
    val handCompute: HandCompute = HandCompute.PC,
    /** The phone's own hand model on the graphics chip instead of the main processor (H3; off = main processor). */
    val handModelGpu: Boolean = false,
    /** Ghost hands: how see-through the inside of the hand is (0 = only the outline, 1 = solid white). */
    val ghostHandOpacity: Float = 0.30f,
    val cameraOffsetX: Float = 0.0f,
    val cameraOffsetY: Float = 0.03f,
    val gestures: GestureConfig = GestureConfig(),
    // Misc
    val perfHud: Boolean = false,
    val lowPowerMode: Boolean = false,
    val debugMode: Boolean = false,
    // DeskVR Glass UI
    val uiScale: Float = 1.0f,
    val reduceMotion: Boolean = false,
    val highContrast: Boolean = false,
    val uiSoundVolume: Float = 0.5f,
    val haptics: Boolean = true,
    val glassBlur: Boolean = true,
    // Hands and direct touch
    val handLook: HandLook = HandLook.ANIMATED,
    val hoverGlow: Boolean = true,
    /** Hand cut-out size multiplier (1 = default thickness). */
    val handMaskSize: Float = 1.0f,
    /** Hand cut-out edge softness 0..1. */
    val handMaskSoftness: Float = 0.5f,
    /** Learned by reach calibration (image-space correction of the fingertip). */
    val touchCalOffsetX: Float = 0f,
    val touchCalOffsetY: Float = 0f,
    val touchCalScale: Float = 1f,
    val reachCalibrated: Boolean = false,
    /** Advanced debug: draw a thin pointer line from the fingertip. Off by default. */
    val debugShowPointer: Boolean = false,
    // Setup
    val firstRunDone: Boolean = false,
    /** The start-screen choice last used (remembered; the start screen always asks again). */
    val startMode: StartMode = StartMode.PC,
    /** DeX mode: desktop resolution and text size. */
    val dexDesktop: com.deskvr.core.dex.DexDesktopSize = com.deskvr.core.dex.DexDesktopSize.BIGGER_TEXT,
    /** DeX mode: phone apps opened most recently, "package/activity", newest first. */
    val dexRecents: List<String> = emptyList(),
    // Extra monitors / streaming
    /** Total decode budget across all PC streams, in megapixels per second. */
    /** 0 = automatic: read from what the phone's own H.264 decoder reports it can sustain. */
    val streamBudgetMpps: Float = 0f,
    /** "Desk layout" preset used by "Add all monitors": ARC or GRID_2X3. */
    val desktopLayoutPreset: String = "ARC",
) {
    fun clamped(): DeskVrSettings = copy(
        ipdMm = ipdMm.coerceIn(50f, 80f),
        fovDeg = fovDeg.coerceIn(60f, 120f),
        k1 = k1.coerceIn(-1f, 2f),
        k2 = k2.coerceIn(-1f, 2f),
        renderScale = renderScale.coerceIn(MIN_RENDER_SCALE, MAX_RENDER_SCALE),
        refreshHz = if (refreshHz >= 90) 120 else 60,
        viewSize = viewSize.coerceIn(0.5f, 1.0f),
        cameraTurnDeg = ((cameraTurnDeg / 90) * 90 % 360 + 360) % 360,
        passthroughZoom = passthroughZoom.coerceIn(0.5f, 3f),
        passthroughOffsetX = passthroughOffsetX.coerceIn(-0.5f, 0.5f),
        passthroughOffsetY = passthroughOffsetY.coerceIn(-0.5f, 0.5f),
        passthroughOpacity = passthroughOpacity.coerceIn(0f, 1f),
        defaultDiagonalIn = defaultDiagonalIn.coerceIn(5f, 55f),
        defaultDistanceM = defaultDistanceM.coerceIn(0.5f, 4f),
        pcPort = pcPort.coerceIn(1, 65535),
        pcControlPort = pcControlPort.coerceIn(0, 65535),
        pcFps = pcFps.coerceIn(15, 60),
        pcBitrateKbps = if (pcBitrateKbps <= 0) 0 else pcBitrateKbps.coerceIn(1000, 40000),
        handTrackingFps = handTrackingFps.coerceIn(5, 60),
        uiScale = uiScale.coerceIn(0.8f, 1.4f),
        uiSoundVolume = uiSoundVolume.coerceIn(0f, 1f),
        handMaskSize = handMaskSize.coerceIn(0.6f, 1.6f),
        handMaskSoftness = handMaskSoftness.coerceIn(0f, 1f),
        ghostHandOpacity = ghostHandOpacity.coerceIn(0f, 1f),
        touchCalOffsetX = touchCalOffsetX.coerceIn(-0.2f, 0.2f),
        touchCalOffsetY = touchCalOffsetY.coerceIn(-0.2f, 0.2f),
        touchCalScale = touchCalScale.coerceIn(0.7f, 1.4f),
        streamBudgetMpps = if (streamBudgetMpps <= 0f) 0f else streamBudgetMpps.coerceIn(20f, 1500f),
        gestures = gestures.clamped(),
    )

    /** "Generic plastic VR case" preset: typical lens values for cheap phone headsets. */
    fun withGenericCasePreset(): DeskVrSettings = copy(ipdMm = 63f, fovDeg = 90f, k1 = 0.34f, k2 = 0.55f, passthroughZoom = 1.0f)

    /** Settings with the low-power profile applied (does not change stored values). */
    fun effective(): DeskVrSettings = if (!lowPowerMode) this else copy(
        renderScale = minOf(renderScale, 0.7f),
        refreshHz = 60,
        handTrackingFps = minOf(handTrackingFps, 15),
        glassBlur = false,
    )

    /** The address the headset should use for the PC: loopback over USB, the typed address on Wi-Fi. */
    val pcEffectiveHost: String get() = if (pcConnection == PcConnection.USB) "127.0.0.1" else pcHost.trim()

    /** True when hands are drawn and gestures act (false in keyboard-and-mouse mode). */
    val handsActive: Boolean get() = handTrackingEnabled

    /** Content resolution multiplier under low power. */
    val contentResolutionScale: Float get() = if (lowPowerMode) 0.75f else 1.0f

    companion object {
        const val DEFAULT_RENDER_SCALE = 1.5f
        const val MIN_RENDER_SCALE = 0.6f
        const val MAX_RENDER_SCALE = 2.0f
    }
}
