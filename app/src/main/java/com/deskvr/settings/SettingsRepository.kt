package com.deskvr.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.config.GestureConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "deskvr_settings")

/** Stores [DeskVrSettings] in Jetpack DataStore (Preferences). */
class SettingsRepository(private val context: Context) {

    private object K {
        val ipd = floatPreferencesKey("ipd_mm")
        val fov = floatPreferencesKey("fov_deg")
        val k1 = floatPreferencesKey("k1")
        val k2 = floatPreferencesKey("k2")
        // v2: supersampling (default 1.5). The old key held 1.0 on every phone that ever saved settings.
        val renderScale = floatPreferencesKey("render_scale_v2")
        val passthroughHighRes = booleanPreferencesKey("passthrough_high_res")
        val refresh = intPreferencesKey("refresh_hz")
        val passOn = booleanPreferencesKey("pass_on")
        val passZoom = floatPreferencesKey("pass_zoom")
        val viewSize = floatPreferencesKey("view_size")
        val buttonsDown = booleanPreferencesKey("buttons_down")
        val camTurn = intPreferencesKey("camera_turn")
        val camMirror = booleanPreferencesKey("camera_mirror")
        val passX = floatPreferencesKey("pass_x")
        val passY = floatPreferencesKey("pass_y")
        val passOpacity = floatPreferencesKey("pass_opacity")
        val lens = stringPreferencesKey("camera_lens")
        val diag = floatPreferencesKey("default_diag")
        val aspect = stringPreferencesKey("default_aspect")
        val dist = floatPreferencesKey("default_dist")
        val resize = stringPreferencesKey("resize_mode")
        val pcHost = stringPreferencesKey("pc_host")
        val pcPort = intPreferencesKey("pc_port")
        val pcControlPort = intPreferencesKey("pc_control_port")
        val pcToken = stringPreferencesKey("pc_token")
        val pcPin = stringPreferencesKey("pc_cert_pin")
        val pcConn = stringPreferencesKey("pc_connection_v2")
        val pcVideo = stringPreferencesKey("pc_video")
        val pcFps = intPreferencesKey("pc_fps")
        val pcKbps = intPreferencesKey("pc_kbps")
        // 2 = pinch thresholds re-measured (0.40/0.80); older stored values are dropped once.
        val gestureVersion = intPreferencesKey("g_version")
        val handFps = intPreferencesKey("hand_fps")
        val camX = floatPreferencesKey("cam_x")
        val camY = floatPreferencesKey("cam_y")
        val hud = booleanPreferencesKey("perf_hud")
        val lowPower = booleanPreferencesKey("low_power")
        // gestures
        val pinchClose = floatPreferencesKey("g_pinch_close")
        val pinchOpen = floatPreferencesKey("g_pinch_open")
        val extendRatio = floatPreferencesKey("g_extend_ratio")
        val thumbRatio = floatPreferencesKey("g_thumb_ratio")
        val webHold = longPreferencesKey("g_web_hold")
        val webDrop = longPreferencesKey("g_web_drop")
        val webRearm = longPreferencesKey("g_web_rearm")
        // _v2 (18 Dec): the hand smoother's beta is now per palm width a second (HandSmoother), so values saved
        // for the old per-number filter (1.5 Hz / 0.02) must not be read back.
        // _v3 (18 Dec afternoon, DECISIONS 136): new defaults; a saved 4.0 from the morning build made hands shake.
        val euroMin = floatPreferencesKey("g_hand_smooth_min_v3")
        val euroBeta = floatPreferencesKey("g_hand_smooth_beta_v3")
        val palmWidth = floatPreferencesKey("g_palm_width")
        val layout = stringPreferencesKey("saved_layout")
        /** DeX mode keeps its own screens (phone apps), separate from the PC layout. */
        val dexLayout = stringPreferencesKey("saved_layout_dex")
        val uiScale = floatPreferencesKey("ui_scale")
        val reduceMotion = booleanPreferencesKey("ui_reduce_motion")
        val highContrast = booleanPreferencesKey("ui_high_contrast")
        val uiVolume = floatPreferencesKey("ui_sound_volume")
        val haptics = booleanPreferencesKey("ui_haptics")
        val blur = booleanPreferencesKey("ui_glass_blur")
        // "_v2" keys: the defaults changed (ghost hands, USB cable), so older saved values are not reused.
        val handLook = stringPreferencesKey("hand_look_v4")
        val handsOn = booleanPreferencesKey("hands_on")
        val positionTracking = booleanPreferencesKey("position_tracking_v2") // v2: on by default (Dylan, 10 Dec)
        val handCompute = stringPreferencesKey("hand_compute")
        val handModelGpu = booleanPreferencesKey("hand_model_gpu")
        val environment = stringPreferencesKey("environment")
        val doubleTapRoom = booleanPreferencesKey("double_tap_room")
        val roomOutline = booleanPreferencesKey("room_outline")
        val twoFingerScroll = booleanPreferencesKey("two_finger_scroll")
        val twoFingerReversed = booleanPreferencesKey("two_finger_scroll_reversed")
        val jarvisOn = booleanPreferencesKey("jarvis_enabled")
        val jarvisSpeaks = booleanPreferencesKey("jarvis_speaks")
        val jarvisGemini = booleanPreferencesKey("jarvis_gemini_voice")
        val jarvisGeminiModel = stringPreferencesKey("jarvis_gemini_model")
        val jarvisVoiceName = stringPreferencesKey("jarvis_voice_name")
        val sceneSwipe = booleanPreferencesKey("scene_swipe")
        val wisprFlow = booleanPreferencesKey("wispr_flow")
        val wisprHotkey = stringPreferencesKey("wispr_hotkey")
        val ghostFill = floatPreferencesKey("ghost_fill")
        val appsOnPc = booleanPreferencesKey("apps_on_pc")
        val mouseGaze = booleanPreferencesKey("mouse_follows_gaze")
        val hoverGlow = booleanPreferencesKey("hover_glow")
        val maskSize = floatPreferencesKey("hand_mask_size")
        val maskSoft = floatPreferencesKey("hand_mask_softness")
        val calX = floatPreferencesKey("touch_cal_x")
        val calY = floatPreferencesKey("touch_cal_y")
        val calScale = floatPreferencesKey("touch_cal_scale")
        val reachCal = booleanPreferencesKey("reach_calibrated")
        val debugPointer = booleanPreferencesKey("debug_show_pointer")
        val firstRun = booleanPreferencesKey("first_run_done")
        // v2: 0 = automatic from the phone's decoder. The old key held a fixed 110 that shrank 3 monitors below 1080p.
        val streamBudget = floatPreferencesKey("stream_budget_mpps_v2")
        val deskLayout = stringPreferencesKey("desk_layout")
        val startMode = stringPreferencesKey("start_mode")
        val dexDesktop = stringPreferencesKey("dex_desktop")
        val dexRecents = stringPreferencesKey("dex_recents")
        val fistCurl = floatPreferencesKey("g_fist_curl_v2") // v2: measured scale (Dec 10); old 1.0 values are ignored
        val clickMax = longPreferencesKey("g_click_max")
        val longPress = longPreferencesKey("g_long_press")
        val reachNear = floatPreferencesKey("g_reach_near")
        val reachFar = floatPreferencesKey("g_reach_far")
        val depthCutoff = floatPreferencesKey("g_depth_cutoff")
        val grabSmooth = floatPreferencesKey("g_grab_smooth")
    }

    val settings: Flow<DeskVrSettings> = context.dataStore.data.map { it.toSettings() }

    /** Blocking read, used once when the VR activity starts. */
    fun loadBlocking(): DeskVrSettings = runBlocking { settings.first() }

    suspend fun save(s: DeskVrSettings) {
        val c = s.clamped()
        context.dataStore.edit { p ->
            p[K.ipd] = c.ipdMm; p[K.fov] = c.fovDeg; p[K.k1] = c.k1; p[K.k2] = c.k2
            p[K.renderScale] = c.renderScale; p[K.passthroughHighRes] = c.passthroughHighRes; p[K.refresh] = c.refreshHz
            p[K.passOn] = c.passthroughEnabled; p[K.passZoom] = c.passthroughZoom
            p[K.viewSize] = c.viewSize; p[K.buttonsDown] = c.buttonsDown; p[K.camTurn] = c.cameraTurnDeg; p[K.camMirror] = c.cameraMirror
            p[K.passX] = c.passthroughOffsetX; p[K.passY] = c.passthroughOffsetY
            p[K.passOpacity] = c.passthroughOpacity; p[K.lens] = c.cameraLens.name
            p[K.diag] = c.defaultDiagonalIn; p[K.aspect] = c.defaultAspect.name; p[K.dist] = c.defaultDistanceM
            p[K.resize] = c.resizeMode.name
            p[K.pcHost] = c.pcHost.trim(); p[K.pcPort] = c.pcPort; p[K.pcControlPort] = c.pcControlPort; p[K.pcToken] = c.pcToken.trim()
            p[K.pcPin] = c.pcCertPin
            p[K.pcConn] = c.pcConnection.name; p[K.pcVideo] = c.pcVideo.name; p[K.pcFps] = c.pcFps; p[K.pcKbps] = c.pcBitrateKbps
            p[K.gestureVersion] = GESTURE_VERSION
            p[K.handFps] = c.handTrackingFps
            p[K.camX] = c.cameraOffsetX; p[K.camY] = c.cameraOffsetY
            p[K.hud] = c.perfHud; p[K.lowPower] = c.lowPowerMode
            p[K.uiScale] = c.uiScale; p[K.reduceMotion] = c.reduceMotion; p[K.highContrast] = c.highContrast
            p[K.uiVolume] = c.uiSoundVolume; p[K.haptics] = c.haptics; p[K.blur] = c.glassBlur
            p[K.handLook] = c.handLook.name; p[K.hoverGlow] = c.hoverGlow
            p[K.handsOn] = c.handTrackingEnabled; p[K.positionTracking] = c.positionTracking; p[K.environment] = c.environment; p[K.doubleTapRoom] = c.doubleTapRoom; p[K.roomOutline] = c.roomOutline; p[K.twoFingerScroll] = c.twoFingerScroll; p[K.twoFingerReversed] = c.twoFingerScrollReversed; p[K.jarvisOn] = c.jarvisEnabled; p[K.jarvisSpeaks] = c.jarvisSpeaks; p[K.jarvisGemini] = c.jarvisGeminiVoice; p[K.jarvisGeminiModel] = c.jarvisGeminiModel; p[K.jarvisVoiceName] = c.jarvisVoiceName; p[K.sceneSwipe] = c.sceneSwipe; p[K.wisprFlow] = c.wisprFlow; p[K.wisprHotkey] = c.wisprHotkey; p[K.handCompute] = c.handCompute.name; p[K.handModelGpu] = c.handModelGpu; p[K.ghostFill] = c.ghostHandOpacity
            p[K.appsOnPc] = c.appsOnPc; p[K.mouseGaze] = c.mouseFollowsGaze
            p[K.maskSize] = c.handMaskSize; p[K.maskSoft] = c.handMaskSoftness
            p[K.calX] = c.touchCalOffsetX; p[K.calY] = c.touchCalOffsetY; p[K.calScale] = c.touchCalScale
            p[K.reachCal] = c.reachCalibrated; p[K.debugPointer] = c.debugShowPointer; p[K.firstRun] = c.firstRunDone
            p[K.streamBudget] = c.streamBudgetMpps; p[K.deskLayout] = c.desktopLayoutPreset
            p[K.startMode] = c.startMode.name; p[K.dexDesktop] = c.dexDesktop.name
            p[K.dexRecents] = c.dexRecents.joinToString("\n")
            val g = c.gestures
            p[K.pinchClose] = g.pinchCloseRatio; p[K.pinchOpen] = g.pinchOpenRatio
            p[K.extendRatio] = g.fingerExtendRatio; p[K.thumbRatio] = g.thumbExtendPalmRatio
            p[K.webHold] = g.webPoseHoldMs; p[K.webDrop] = g.webPoseDropMs; p[K.webRearm] = g.webPoseRearmMs
            p[K.euroMin] = g.oneEuroMinCutoff; p[K.euroBeta] = g.oneEuroBeta; p[K.palmWidth] = g.palmWidthMeters
            p[K.fistCurl] = g.fistCurlBelow; p[K.clickMax] = g.clickMaxMs; p[K.longPress] = g.longPressMs
            p[K.reachNear] = g.reachNearM; p[K.reachFar] = g.reachFarM
            p[K.depthCutoff] = g.depthMinCutoff; p[K.grabSmooth] = g.grabSmoothing
        }
    }

    fun saveBlocking(s: DeskVrSettings) = runBlocking { save(s) }

    /** Stores only the PC certificate pin (learned on first connection), leaving other settings alone. */
    suspend fun savePcCertPin(pin: String) { context.dataStore.edit { it[K.pcPin] = pin } }

    suspend fun saveLayout(text: String, dex: Boolean = false) { context.dataStore.edit { it[if (dex) K.dexLayout else K.layout] = text } }
    fun loadLayoutBlocking(dex: Boolean = false): String = runBlocking { context.dataStore.data.first()[if (dex) K.dexLayout else K.layout] ?: "" }

    /** Named workspaces (Layouts > Save 1-3): whole arrangements in the same text format as the auto-saved layout. */
    private fun workspaceKey(slot: Int) = stringPreferencesKey("workspace_$slot")
    suspend fun saveWorkspace(slot: Int, text: String) { context.dataStore.edit { it[workspaceKey(slot)] = text } }
    fun loadWorkspaceBlocking(slot: Int): String = runBlocking { context.dataStore.data.first()[workspaceKey(slot)] ?: "" }

    private fun Preferences.toSettings(): DeskVrSettings {
        val d = DeskVrSettings()
        val g = GestureConfig()
        val newGestures = (this[K.gestureVersion] ?: 1) >= GESTURE_VERSION
        return DeskVrSettings(
            ipdMm = this[K.ipd] ?: d.ipdMm,
            fovDeg = this[K.fov] ?: d.fovDeg,
            k1 = this[K.k1] ?: d.k1,
            k2 = this[K.k2] ?: d.k2,
            renderScale = this[K.renderScale] ?: d.renderScale,
            passthroughHighRes = this[K.passthroughHighRes] ?: d.passthroughHighRes,
            refreshHz = this[K.refresh] ?: d.refreshHz,
            passthroughEnabled = this[K.passOn] ?: d.passthroughEnabled,
            passthroughZoom = this[K.passZoom] ?: d.passthroughZoom,
            viewSize = this[K.viewSize] ?: d.viewSize,
            buttonsDown = this[K.buttonsDown] ?: d.buttonsDown,
            cameraTurnDeg = this[K.camTurn] ?: d.cameraTurnDeg,
            cameraMirror = this[K.camMirror] ?: d.cameraMirror,
            passthroughOffsetX = this[K.passX] ?: d.passthroughOffsetX,
            passthroughOffsetY = this[K.passY] ?: d.passthroughOffsetY,
            passthroughOpacity = this[K.passOpacity] ?: d.passthroughOpacity,
            cameraLens = enumOr(this[K.lens], d.cameraLens),
            defaultDiagonalIn = this[K.diag] ?: d.defaultDiagonalIn,
            defaultAspect = enumOr(this[K.aspect], d.defaultAspect),
            defaultDistanceM = this[K.dist] ?: d.defaultDistanceM,
            resizeMode = enumOr(this[K.resize], d.resizeMode),
            pcHost = this[K.pcHost] ?: d.pcHost,
            pcPort = this[K.pcPort] ?: d.pcPort,
            pcControlPort = this[K.pcControlPort] ?: d.pcControlPort,
            pcToken = this[K.pcToken] ?: d.pcToken,
            pcCertPin = this[K.pcPin] ?: d.pcCertPin,
            pcConnection = enumOr(this[K.pcConn], d.pcConnection),
            pcVideo = enumOr(this[K.pcVideo], d.pcVideo),
            pcFps = this[K.pcFps] ?: d.pcFps,
            pcBitrateKbps = this[K.pcKbps] ?: d.pcBitrateKbps,
            handTrackingFps = this[K.handFps] ?: d.handTrackingFps,
            cameraOffsetX = this[K.camX] ?: d.cameraOffsetX,
            cameraOffsetY = this[K.camY] ?: d.cameraOffsetY,
            gestures = g.copy(
                pinchCloseRatio = (if (newGestures) this[K.pinchClose] else null) ?: g.pinchCloseRatio,
                pinchOpenRatio = (if (newGestures) this[K.pinchOpen] else null) ?: g.pinchOpenRatio,
                fingerExtendRatio = this[K.extendRatio] ?: g.fingerExtendRatio,
                thumbExtendPalmRatio = this[K.thumbRatio] ?: g.thumbExtendPalmRatio,
                webPoseHoldMs = this[K.webHold] ?: g.webPoseHoldMs,
                webPoseDropMs = this[K.webDrop] ?: g.webPoseDropMs,
                webPoseRearmMs = this[K.webRearm] ?: g.webPoseRearmMs,
                oneEuroMinCutoff = this[K.euroMin] ?: g.oneEuroMinCutoff,
                oneEuroBeta = this[K.euroBeta] ?: g.oneEuroBeta,
                palmWidthMeters = this[K.palmWidth] ?: g.palmWidthMeters,
                fistCurlBelow = this[K.fistCurl] ?: g.fistCurlBelow,
                fistReleaseAbove = (this[K.fistCurl] ?: g.fistCurlBelow) + (g.fistReleaseAbove - g.fistCurlBelow),
                clickMaxMs = (if (newGestures) this[K.clickMax] else null) ?: g.clickMaxMs,
                longPressMs = (if (newGestures) this[K.longPress] else null) ?: g.longPressMs,
                reachNearM = this[K.reachNear] ?: g.reachNearM,
                reachFarM = this[K.reachFar] ?: g.reachFarM,
                depthMinCutoff = this[K.depthCutoff] ?: g.depthMinCutoff,
                grabSmoothing = this[K.grabSmooth] ?: g.grabSmoothing,
            ),
            perfHud = this[K.hud] ?: d.perfHud,
            lowPowerMode = this[K.lowPower] ?: d.lowPowerMode,
            uiScale = this[K.uiScale] ?: d.uiScale,
            reduceMotion = this[K.reduceMotion] ?: d.reduceMotion,
            highContrast = this[K.highContrast] ?: d.highContrast,
            uiSoundVolume = this[K.uiVolume] ?: d.uiSoundVolume,
            haptics = this[K.haptics] ?: d.haptics,
            glassBlur = this[K.blur] ?: d.glassBlur,
            handLook = enumOr(this[K.handLook], d.handLook),
            hoverGlow = this[K.hoverGlow] ?: d.hoverGlow,
            handTrackingEnabled = this[K.handsOn] ?: d.handTrackingEnabled,
            positionTracking = this[K.positionTracking] ?: d.positionTracking,
            environment = this[K.environment] ?: d.environment,
            doubleTapRoom = this[K.doubleTapRoom] ?: d.doubleTapRoom,
            roomOutline = this[K.roomOutline] ?: d.roomOutline,
            twoFingerScroll = this[K.twoFingerScroll] ?: d.twoFingerScroll,
            twoFingerScrollReversed = this[K.twoFingerReversed] ?: d.twoFingerScrollReversed,
            jarvisEnabled = this[K.jarvisOn] ?: d.jarvisEnabled,
            jarvisSpeaks = this[K.jarvisSpeaks] ?: d.jarvisSpeaks,
            jarvisGeminiVoice = this[K.jarvisGemini] ?: d.jarvisGeminiVoice,
            jarvisGeminiModel = this[K.jarvisGeminiModel] ?: d.jarvisGeminiModel,
            jarvisVoiceName = this[K.jarvisVoiceName] ?: d.jarvisVoiceName,
            sceneSwipe = this[K.sceneSwipe] ?: d.sceneSwipe,
            wisprFlow = this[K.wisprFlow] ?: d.wisprFlow,
            wisprHotkey = this[K.wisprHotkey] ?: d.wisprHotkey,
            handCompute = enumOr(this[K.handCompute], d.handCompute),
            handModelGpu = this[K.handModelGpu] ?: d.handModelGpu,
            ghostHandOpacity = this[K.ghostFill] ?: d.ghostHandOpacity,
            appsOnPc = this[K.appsOnPc] ?: d.appsOnPc,
            mouseFollowsGaze = this[K.mouseGaze] ?: d.mouseFollowsGaze,
            handMaskSize = this[K.maskSize] ?: d.handMaskSize,
            handMaskSoftness = this[K.maskSoft] ?: d.handMaskSoftness,
            touchCalOffsetX = this[K.calX] ?: d.touchCalOffsetX,
            touchCalOffsetY = this[K.calY] ?: d.touchCalOffsetY,
            touchCalScale = this[K.calScale] ?: d.touchCalScale,
            reachCalibrated = this[K.reachCal] ?: d.reachCalibrated,
            debugShowPointer = this[K.debugPointer] ?: d.debugShowPointer,
            firstRunDone = this[K.firstRun] ?: d.firstRunDone,
            streamBudgetMpps = this[K.streamBudget] ?: d.streamBudgetMpps,
            desktopLayoutPreset = this[K.deskLayout] ?: d.desktopLayoutPreset,
            startMode = enumOr(this[K.startMode], d.startMode),
            dexDesktop = enumOr(this[K.dexDesktop], d.dexDesktop),
            dexRecents = this[K.dexRecents]?.split('\n')?.filter { com.deskvr.core.dex.Dex.isComponent(it) } ?: d.dexRecents,
        ).clamped()
    }

    // 3: thresholds measured on real hands (Dec 10).
    private companion object { const val GESTURE_VERSION = 8 } // 8: pinch close 0.34 + 50 ms (17 Dec false clicks); // 7: 6 degree drag slop (12 Dec goggles test); 6: forgiving pinch (open 0.65, every still pinch clicks, long press 900 ms)

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default
}
