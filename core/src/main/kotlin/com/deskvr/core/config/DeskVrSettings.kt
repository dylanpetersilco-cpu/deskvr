package com.deskvr.core.config

import com.deskvr.core.screens.AspectPreset
import com.deskvr.core.screens.ResizeMode

enum class CameraLens { MAIN_WIDE, ULTRAWIDE }

/** How the headset reaches the Windows PC. USB uses `adb reverse`, so the PC is 127.0.0.1. */
enum class PcConnection { WIFI, USB }

/** Video format for PC screens. AUTO = H.264 when the companion offers it, else MJPEG. */
enum class PcVideoMode { AUTO, H264, MJPEG }

/** How hands are drawn in VR. */
enum class HandStyle { OFF, FINGERTIPS, SKELETON }

/** All user settings. Pure data so it can be unit tested and shared by UI and renderer. */
data class DeskVrSettings(
    // Optics
    val ipdMm: Float = 63f,
    val fovDeg: Float = 90f,
    val k1: Float = 0.34f,
    val k2: Float = 0.55f,
    val renderScale: Float = 1.0f,
    val refreshHz: Int = 120,
    // Passthrough
    val passthroughEnabled: Boolean = true,
    val passthroughZoom: Float = 1.0f,
    val passthroughOffsetX: Float = 0f,
    val passthroughOffsetY: Float = 0f,
    val passthroughOpacity: Float = 0.85f,
    val cameraLens: CameraLens = CameraLens.MAIN_WIDE,
    // Screens
    val defaultDiagonalIn: Float = 32f,
    val defaultAspect: AspectPreset = AspectPreset.R16_9,
    val defaultDistanceM: Float = 1.2f,
    val resizeMode: ResizeMode = ResizeMode.REFLOW,
    // PC companion
    val pcHost: String = "",
    val pcPort: Int = 8765,
    val pcToken: String = "",
    val pcConnection: PcConnection = PcConnection.WIFI,
    val pcVideo: PcVideoMode = PcVideoMode.AUTO,
    val pcFps: Int = 30,
    /** 0 = let the companion pick (about 6 Mbit/s per 1080p30 screen). */
    val pcBitrateKbps: Int = 0,
    // Hand tracking
    val handTrackingFps: Int = 30,
    val shoulderOffsetX: Float = 0.18f,
    val shoulderOffsetY: Float = -0.30f,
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
    val handStyle: HandStyle = HandStyle.SKELETON,
) {
    fun clamped(): DeskVrSettings = copy(
        ipdMm = ipdMm.coerceIn(50f, 80f),
        fovDeg = fovDeg.coerceIn(60f, 120f),
        k1 = k1.coerceIn(-1f, 2f),
        k2 = k2.coerceIn(-1f, 2f),
        renderScale = renderScale.coerceIn(0.6f, 1.0f),
        refreshHz = if (refreshHz >= 90) 120 else 60,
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
    )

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
