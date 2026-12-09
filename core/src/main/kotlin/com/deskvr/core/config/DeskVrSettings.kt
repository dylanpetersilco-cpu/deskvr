package com.deskvr.core.config

import com.deskvr.core.screens.AspectPreset
import com.deskvr.core.screens.ResizeMode

enum class CameraLens { MAIN_WIDE, ULTRAWIDE }

/**
 * How your hands look in VR.
 * REAL: your real hands from the camera, cut out and drawn in front of the screens (default).
 * VIRTUAL: translucent glow hands. BOTH: real hands with a soft glow outline. OFF: nothing drawn.
 */
enum class HandLook { REAL, VIRTUAL, BOTH, OFF }

/** How the headset reaches the Windows PC. USB uses `adb reverse`, so the PC is 127.0.0.1. */
enum class PcConnection { WIFI, USB }

/** Video format for PC screens. AUTO = H.264 when the companion offers it, else MJPEG. */
enum class PcVideoMode { AUTO, H264, MJPEG }

/** All user settings. Pure data so it can be unit tested and shared by UI and renderer. */
data class DeskVrSettings(
    // Optics
    val ipdMm: Float = 63f,
    val fovDeg: Float = 90f,
    val k1: Float = 0.34f,
    val k2: Float = 0.55f,
    val renderScale: Float = 1.0f,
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
    val pcToken: String = "",
    /** SHA-256 of the PC's TLS certificate (hex). "" = learn it on the next connection (trust on first use). */
    val pcCertPin: String = "",
    val pcConnection: PcConnection = PcConnection.WIFI,
    val pcVideo: PcVideoMode = PcVideoMode.AUTO,
    val pcFps: Int = 30,
    /** 0 = let the companion pick (about 6 Mbit/s per 1080p30 screen). */
    val pcBitrateKbps: Int = 0,
    // Hand tracking
    val handTrackingFps: Int = 30,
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
    val handLook: HandLook = HandLook.REAL,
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
    // Extra monitors / streaming
    /** Total decode budget across all PC streams, in megapixels per second. */
    val streamBudgetMpps: Float = 110f,
    /** "Desk layout" preset used by "Add all monitors": ARC or GRID_2X3. */
    val desktopLayoutPreset: String = "ARC",
) {
    fun clamped(): DeskVrSettings = copy(
        ipdMm = ipdMm.coerceIn(50f, 80f),
        fovDeg = fovDeg.coerceIn(60f, 120f),
        k1 = k1.coerceIn(-1f, 2f),
        k2 = k2.coerceIn(-1f, 2f),
        renderScale = renderScale.coerceIn(0.6f, 1.0f),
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
        pcFps = pcFps.coerceIn(15, 60),
        pcBitrateKbps = if (pcBitrateKbps <= 0) 0 else pcBitrateKbps.coerceIn(1000, 40000),
        handTrackingFps = handTrackingFps.coerceIn(5, 60),
        uiScale = uiScale.coerceIn(0.8f, 1.4f),
        uiSoundVolume = uiSoundVolume.coerceIn(0f, 1f),
        handMaskSize = handMaskSize.coerceIn(0.6f, 1.6f),
        handMaskSoftness = handMaskSoftness.coerceIn(0f, 1f),
        touchCalOffsetX = touchCalOffsetX.coerceIn(-0.2f, 0.2f),
        touchCalOffsetY = touchCalOffsetY.coerceIn(-0.2f, 0.2f),
        touchCalScale = touchCalScale.coerceIn(0.7f, 1.4f),
        streamBudgetMpps = streamBudgetMpps.coerceIn(20f, 400f),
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

    /** Content resolution multiplier under low power. */
    val contentResolutionScale: Float get() = if (lowPowerMode) 0.75f else 1.0f
}
