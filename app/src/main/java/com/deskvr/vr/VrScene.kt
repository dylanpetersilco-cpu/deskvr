package com.deskvr.vr

import android.content.Context
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import com.deskvr.content.DexDisplayContent
import com.deskvr.content.GeckoContent
import com.deskvr.content.PcScreen
import com.deskvr.content.PcScreenContent
import com.deskvr.content.ScreenContent
import com.deskvr.content.TestPatternContent
import com.deskvr.camera.ArCoreCamera
import com.deskvr.camera.CameraDescription
import com.deskvr.camera.Passthrough
import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.hand.LM
import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandProjector
import com.deskvr.core.hand.HandGesture
import com.deskvr.core.hand.HandMaskBuilder
import com.deskvr.core.hand.HandShapes
import com.deskvr.core.config.HandLook
import com.deskvr.core.interact.CalibrationController
import com.deskvr.core.interact.GrabEvent
import com.deskvr.core.interact.GazeFocus
import com.deskvr.core.interact.GrabMode
import com.deskvr.core.interact.HeadsetCommand
import com.deskvr.core.interact.ScreenNudge
import com.deskvr.core.interact.GrabTarget
import com.deskvr.core.interact.HandInput
import com.deskvr.core.interact.PassthroughGeometry
import com.deskvr.core.interact.PinchTouch
import com.deskvr.core.interact.TouchCalibration
import com.deskvr.core.interact.TouchEvent
import com.deskvr.core.interact.TouchPoint
import com.deskvr.core.interact.TouchRay
import com.deskvr.core.interact.WindowAccess
import com.deskvr.core.interact.WindowGrabController
import com.deskvr.core.perf.PerfLog
import com.deskvr.perf.DecoderCapability
import com.deskvr.perf.PhoneLoad
import com.deskvr.core.interact.WindowPart
import com.deskvr.core.render.RenderLayer
import com.deskvr.core.render.RenderPlan
import com.deskvr.core.hand.WebPoseEvent
import com.deskvr.core.input.KeyOutput
import com.deskvr.core.input.KeyType
import com.deskvr.core.input.KeyboardLayout
import com.deskvr.core.head.PositionFusion
import com.deskvr.core.math.Quat
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.menu.MenuConfig
import com.deskvr.core.menu.MenuItem
import com.deskvr.core.perf.FpsCounter
import com.deskvr.core.perf.ThermalAction
import com.deskvr.core.perf.ThermalPolicy
import com.deskvr.core.perf.ThermalStatus
import com.deskvr.core.render.DynamicResolution
import com.deskvr.core.render.EyeGeometry
import com.deskvr.core.render.Optics
import com.deskvr.core.screens.ContentSizing
import com.deskvr.core.screens.LayoutCodec
import com.deskvr.core.screens.LayoutEngine
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.ScreenLimits
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState
import com.deskvr.core.screens.SizePresets
import com.deskvr.core.screens.SnapLayout
import com.deskvr.core.screens.ContentFit
import com.deskvr.core.screens.Scene
import com.deskvr.core.screens.SceneCodec
import com.deskvr.core.screens.SceneTransition
import com.deskvr.core.screens.Scenes
import com.deskvr.core.jarvis.Direction as JDirection
import com.deskvr.core.jarvis.JarvisApp
import com.deskvr.core.jarvis.AppNameMatch
import com.deskvr.core.jarvis.OpenTargets
import com.deskvr.core.jarvis.JarvisCatalog
import com.deskvr.core.jarvis.JarvisCommand
import com.deskvr.core.jarvis.JarvisTarget
import com.deskvr.core.jarvis.ScrollAmount
import com.deskvr.core.jarvis.VolumeChange
import com.deskvr.jarvis.JarvisContent
import com.deskvr.jarvis.JarvisController
import com.deskvr.core.screens.WindowOps
import com.deskvr.core.screens.ScreenOrientation
import com.deskvr.core.stream.LowPowerAdvisor
import com.deskvr.core.stream.StreamDemand
import com.deskvr.core.stream.StreamPlanner
import com.deskvr.ui.glass.PcPickItem
import com.deskvr.ui.glass.PcPickerPanel
import com.deskvr.ui.glass.DexAppTile
import com.deskvr.ui.glass.DexAppsPanel
import com.deskvr.core.dex.Dex
import com.deskvr.core.dex.DexApp
import com.deskvr.core.dex.DexAppCatalog
import com.deskvr.core.dex.DexDisplaySpec
import com.deskvr.dex.DexApps
import com.deskvr.dex.DexBridge
import com.deskvr.core.screens.WorldRect
import com.deskvr.feedback.Feedback
import com.deskvr.gl.Draw
import com.deskvr.gl.RenderTarget
import com.deskvr.record.EncoderSurface
import com.deskvr.record.ViewRecorder
import com.deskvr.mirror.MirrorStreamer
import com.deskvr.core.render.FramePacer
import com.deskvr.core.render.RecordingSpec
import com.deskvr.gl.Shaders
import com.deskvr.hand.HandFrame
import com.deskvr.hand.HandTracker
import com.deskvr.head.HeadTracker
import com.deskvr.net.PcApi
import com.deskvr.net.PcInfo
import com.deskvr.screens.ChromeHit
import com.deskvr.screens.ScreenEntity
import com.deskvr.core.ui.CubicBezier
import com.deskvr.core.ui.GlassTokens
import com.deskvr.core.ui.WordSuggestions
import com.deskvr.ui.glass.DialogPanel
import com.deskvr.ui.glass.Dock
import com.deskvr.ui.glass.GlassPanel as Panel
import com.deskvr.ui.glass.GlassRenderer
import com.deskvr.ui.glass.HudCard
import com.deskvr.ui.glass.KeyboardPanel
import com.deskvr.ui.glass.LayoutsPanel
import com.deskvr.content.MediaContent
import com.deskvr.core.os.AppLibrary
import com.deskvr.core.os.AppOrigin
import com.deskvr.core.os.FileItem
import com.deskvr.core.os.Files
import com.deskvr.core.os.HomeTab
import com.deskvr.core.os.LibraryApp
import com.deskvr.core.os.SettingsCatalog
import com.deskvr.core.os.SettingsSection
import com.deskvr.ui.glass.CalibrationGlass
import com.deskvr.ui.glass.HandVisual
import com.deskvr.ui.glass.HandsGlass
import com.deskvr.ui.glass.Ripple
import com.deskvr.ui.glass.QuickSettingsPanel
import com.deskvr.ui.glass.SystemStatus
import com.deskvr.ui.glass.ToastStack
import com.deskvr.ui.glass.UiCtx
import com.deskvr.ui.glass.WindowChrome
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.tan

/** Callbacks from the scene (GL thread) to the activity. Implementations hop to the main thread. */
interface SceneHost {
    fun saveSettings(s: DeskVrSettings)
    fun saveLayout(text: String)
    fun loadLayout(): String
    /** Named workspace slot [slot] (0-based); "" when empty. */
    fun saveWorkspace(slot: Int, text: String)
    fun loadWorkspace(slot: Int): String
    fun exit()
    fun toggleDictation()
    fun setRefreshRate(hz: Int)
    fun thermalStatus(): Int
    fun thermalHeadroom(): Float
    /** Refresh rate the screen is running at right now (Hz), or 0 when unknown. */
    fun displayRefreshHz(): Float = 0f
    val displayWidthMeters: Float
    /** Battery percent (or -1) and whether it is charging. */
    fun battery(): Pair<Int, Boolean>
    /** Battery temperature in °C, or NaN when the phone doesn't say. */
    fun batteryTempC(): Float = Float.NaN
    /** Media volume 0..1. */
    fun mediaVolume(): Float
    fun setMediaVolume(v: Float)
    /** True when a Bluetooth keyboard is connected. */
    fun keyboardConnected(): Boolean
    /** Leaves VR and opens the phone settings screen. */
    fun openSettings()
}

/**
 * Everything in the VR world. All methods run on the GL thread unless noted.
 * Rendering: each eye into an offscreen buffer, then a radial lens-distortion pass side by side.
 */
class VrScene(
    private val context: Context,
    initialSettings: DeskVrSettings,
    private val head: HeadTracker,
    private val handTracker: HandTracker,
    private val passthrough: Passthrough,
    private val feedback: Feedback,
    private val pcApi: PcApi,
    private val host: SceneHost,
) {
    @Volatile var settings: DeskVrSettings = initialSettings
        private set
    @Volatile var cameraDescription: CameraDescription? = null
    private var projector: HandProjector? = null

    private lateinit var shaders: Shaders
    private lateinit var draw: Draw
    private var leftEye: RenderTarget? = null
    private var rightEye: RenderTarget? = null
    private var viewW = 1; private var viewH = 1

    private val screens = ArrayList<ScreenEntity>()
    private var nextId = 1
    private var focusedId: Int? = null
    private var layoutDirty = false
    private var lastLayoutSaveMs = 0L
    private var restored = false

    /** PC screens put away because the PC wasn't there at the start; they return with it, and stay in the saved layout. */
    private var parkedPc: List<ScreenState> = emptyList()
    /** Home opens by itself once the view has settled (nothing else to show at the start). 0 = no. */
    private var openHomeAtMs = 0L
    /** The folder a photo or video was opened from, for swiping through it (next media screen to be made). */
    private var nextAlbum: List<FileItem> = emptyList()
    private val sysStatus = SystemStatus()
    private val dock = Dock(sysStatus)
    private val quick = QuickSettingsPanel(sysStatus)
    private val layoutsPanel = LayoutsPanel()
    private val environmentsPanel = com.deskvr.ui.glass.EnvironmentsPanel()
    /** How much of your real room shows over a virtual environment (smooth fade, double-tap peek). */
    private val roomFade = com.deskvr.core.env.RoomFade()
    private var envRenderer: com.deskvr.env.EnvironmentRenderer? = null
    private val homeBackdrop = com.deskvr.env.HomeBackdrop(context)
    /** 0 = your room or place shows behind Home .. 1 = Home's own background covers it. */
    private val backdrop = com.deskvr.core.ui.AnimValue(0f, GlassTokens.Motion.baseMs)
    /** Where the wave between your room and a place starts (world direction you faced when it began). */
    private val waveOrigin = floatArrayOf(0f, 0f, -1f)
    /** Screens pinned to real places in the room (ARCore anchors + saved landmarks). */
    private val roomPins = com.deskvr.room.RoomPinning(context.filesDir) { text, icon -> showMessage(text, SystemClock.uptimeMillis(), icon = icon) }
    /** State before Maximize, per screen id, so the button can put it back. Not saved. */
    private val maximizedFrom = HashMap<Int, ScreenState>()
    // Scenes (18 Dec): whole worlds in the save slots. Names, which slots hold one, and the one you're in.
    private val sceneNames = Array(Scenes.SLOTS) { Scenes.defaultName(it) }
    private val sceneEmpty = BooleanArray(Scenes.SLOTS) { true }
    private val sceneSummaries = Array(Scenes.SLOTS) { "Empty" }
    private var activeScene = -1
    /** Screens gliding to their place in the scene just opened, by id. */
    private val sceneMoves = HashMap<Int, SceneTransition.Move>()
    private var sceneMoveStartMs = 0L
    private val pcPicker = PcPickerPanel()
    private val dexApps = DexAppsPanel()
    /** The phone's apps in Apps-panel order (loaded off the GL thread when the panel opens). */
    @Volatile private var dexAppList: List<DexApp> = emptyList()
    private val streamPlanner = StreamPlanner()
    /** Supersampling that steps down when frames slow or the phone heats up (see DynamicResolution). */
    private val dynRes = DynamicResolution(DeskVrSettings.DEFAULT_RENDER_SCALE)
    /** The phone's hardware H.264 decoder limits, read once (off the GL thread). */
    @Volatile private var decoder: DecoderCapability.Result? = null
    @Volatile private var decoderProbed = false
    private val lowPowerAdvisor = LowPowerAdvisor()
    /** When each PC screen last left the view (for slow-then-pause). */
    private val outOfViewSince = HashMap<Int, Long>()
    private var lastPlanMs = 0L
    /** Sources whose H.264 failed this session: they reopen as MJPEG. */
    private val keyboardPanel = KeyboardPanel()
    private val dialog = DialogPanel()
    private val toasts = ToastStack()
    private val hud = HudCard()
    /** Front-most first (hit-testing order). */
    private val tabletopPanel = com.deskvr.ui.glass.TabletopPanel()
    private val cameraPanel = com.deskvr.ui.glass.CameraPanel()
    private val panels: List<Panel> get() = listOf(dialog, keyboardPanel, quick, layoutsPanel, environmentsPanel, pcPicker, dexApps, tabletopPanel, cameraPanel, home.bar, home.panel, dock)

    // Cinema mode, tabletop world and the third-person camera (17 Dec, DECISIONS 124-126).
    private val cinema = com.deskvr.core.screens.CinemaMode()
    // Step-through screens, giant mode and your room rebuilt (21 Dec, DECISIONS ST1-ST5, GM1-GM3, RR1-RR4).
    private val step = com.deskvr.core.screens.StepThrough()
    private val pushes = mapOf(Hand.LEFT to com.deskvr.core.screens.PushDetector(), Hand.RIGHT to com.deskvr.core.screens.PushDetector())
    /** Where a push is filling its ring on a screen: (point, screen normal, progress). */
    private val pushRings = HashMap<Hand, Triple<Vec3, Vec3, Float>>()
    private var skyRenderer: com.deskvr.gl.SkyPortalRenderer? = null
    private val giant = com.deskvr.core.screens.GiantMode()
    /** Hands whose current pinch began on empty air (two of them = giant mode's spread and squeeze). */
    private val airPinch = HashSet<Hand>()
    private var giantToastMs = 0L
    private val roomOutline = com.deskvr.core.room.RoomOutline()
    private var roomRenderer: com.deskvr.room.RoomOutlineRenderer? = null
    private val arToWorldM = FloatArray(16)
    /** The ARCore camera whose room callbacks point here (it can be swapped when VR restarts). */
    private var roomHooked: ArCoreCamera? = null
    private var lastRoomLogMs = 0L
    private val tabletop = com.deskvr.core.screens.Tabletop()
    /** Hand that summoned the tabletop with its palm, and when it was last seen. */
    private var tabletopHand: Hand? = null
    private var tabletopHandSeenMs = 0L
    private val tpCam = com.deskvr.core.render.ThirdPersonCamera()
    private val avatar = com.deskvr.core.render.AvatarMesh(com.deskvr.core.render.AvatarMesh.Style.HEAD_AND_SHOULDERS)
    private var avatarBuiltNs = 0L
    private val cameraModel = com.deskvr.core.render.CameraModelMesh()
    private var solidRenderer: com.deskvr.gl.SolidMeshRenderer? = null
    private val roomPano = com.deskvr.room.RoomPanorama()
    /** Distance along the ray and offset while a hand drags the camera. */
    private var cameraDrag: Pair<Float, Vec3>? = null
    /** The running recording films from the floating camera (true) or your own eyes (false). */
    private var recordThirdPerson = false
    private val tpView = FloatArray(16)
    private val tpRot = FloatArray(16)
    private val tpInv = FloatArray(16)
    private var glass: GlassRenderer? = null
    private var ui: UiCtx? = null
    private var worldEnd = 0
    /** Where in the glass layer Home's pictures go: after its plates, before its badges and the panels. */
    private var homeEnd = 0
    private var lastStatusMs = 0L
    private var typedWord = ""
    private val hoverIds = HashMap<Hand, String?>()
    private val invVP = FloatArray(16)
    private var slowFrames = 0

    private val hands = mapOf(Hand.LEFT to HandRuntime(Hand.LEFT, initialSettings.gestures), Hand.RIGHT to HandRuntime(Hand.RIGHT, initialSettings.gestures))
    private val grabs = WindowGrabController(initialSettings.gestures)
    private val ripples = ArrayList<Ripple>()
    private var lastGrabHintMs = 0L
    private val calib = CalibrationController()
    private var plan: List<RenderLayer> = RenderPlan.layers(initialSettings)
    /** Flat debug view: tints the hand mask so its shape and the grab state are visible. */
    @Volatile var debugMask = false
    private var lastHandFrame: HandFrame? = null
    private val glTasks = ConcurrentLinkedQueue<() -> Unit>()

    @Volatile private var pcInfo: PcInfo? = null
    private var headQ = Quat.IDENTITY
    /**
     * The head's rotation when the camera picture now on view (and the hand frames from it) was taken. The view
     * itself turns with the motion sensor ([headQ], predicted to the moment the frame is shown); the camera
     * picture and camera-space hands are placed with this, so they stay where they were seen (DECISIONS 143).
     */
    private var camQ = Quat.IDENTITY
    private val yawDrift = com.deskvr.core.head.YawDriftCorrector()
    private val camLockedVP = FloatArray(16)
    private val camModel = FloatArray(16)
    private val camTmp = FloatArray(16)
    private var viewLagMaxDeg = 0f
    private var viewLagLogMs = 0L
    /** The hand look to bring back when the PC's ghost-hands shortcut shows hands again. */
    private var lookBeforeHiding = HandLook.ANIMATED

    /** Animated hands (DECISIONS 123): one mesh per hand, rebuilt each frame from the tracked joints. */
    private var handMeshRenderer: com.deskvr.gl.HandMeshRenderer? = null
    private val handMeshes = mapOf(Hand.LEFT to com.deskvr.core.hand.HandMesh(), Hand.RIGHT to com.deskvr.core.hand.HandMesh())
    private val meshJoints = HashMap<Hand, Array<Vec3>>()
    private val meshDepth = HashMap<Hand, Float>()
    /** When [meshDepth] was last updated (uptime ms), so its smoothing is the same at any frame rate. */
    private val meshDepthMs = HashMap<Hand, Long>()
    /** Fingertip glow per hand, eased so a pinch/fist flicker in the gesture doesn't flash the tips. */
    private val meshGlow = HashMap<Hand, Float>()
    private val meshScratch = Array(LM.COUNT) { Vec3.ZERO }
    private val meshReady = HashSet<Hand>()
    /** When each hand's mesh was last rebuilt from tracking (uptime ms): a hand is held and faded through gaps. */
    private val meshBuiltMs = HashMap<Hand, Long>()
    /** Head position (metres from the last recenter); stays zero unless ARCore position tracking runs. */
    private var headPos = Vec3.ZERO
    private val positionFusion = PositionFusion()
    /** Set from the UI thread when ARCore owns the camera (position tracking on); null = rotation only. */
    @Volatile var arCamera: ArCoreCamera? = null
    private var headYaw = 0f
    private var headPitch = 0f
    private var lastFrameMs = 0L
    private val fps = FpsCounter()
    private var frameMsAvg = 0f
    /** Draws the eyes only when the picture would change (heat, DECISIONS H5). */
    private val gate = com.deskvr.core.render.FrameGate()
    private val sceneSig = com.deskvr.core.render.FrameSignature()
    private val contentSig = com.deskvr.core.render.FrameSignature()
    private var lastSigSettings: DeskVrSettings? = null
    private var settingsSerial = 0
    private var eyesDrawn = 0
    private var eyesPerSec = 0f
    private var lastEyesMs = 0L
    /** The animated hands of this frame (made once a frame, drawn into every view). */
    private var meshItems: List<com.deskvr.gl.HandMeshRenderer.Item> = emptyList()
    private var lastHudMs = 0L
    /** Measured numbers of this VR session (one sample per second), saved when VR pauses. */
    private val perf = PerfLog()
    private var lastPerfMs = 0L
    private var lastPerfBatteryMs = 0L
    private var perfBattery = -1 to false
    private var perfTempC = Float.NaN
    private var handLatencySumMs = 0f
    private var handLatencyCount = 0
    private val phoneLoad = PhoneLoad()
    /** The PC's own measured load, fetched off the GL thread every 5 s while VR runs. */
    @Volatile private var pcLoad: Map<String, Float> = emptyMap()
    @Volatile private var pcLoadFetching = false
    private var lastPcLoadMs = 0L
    private var lastThermalCheckMs = 0L
    private var lastThermalOffer = -1
    private var lastThermal = 0

    // "Record": the first-person view as a flat 16:9 video (see RecordingSpec)
    private var recorder: ViewRecorder? = null
    private var encoderSurface: EncoderSurface? = null
    private val recordPacer = FramePacer()
    private val recordLock = Any()
    private val recProj = FloatArray(16)
    private val recPassRect = FloatArray(4)
    /** True while the recording view is being drawn (animations step only in the eye passes). */
    private var recordingPass = false
    /** "Show VR view" on the PC (MV1-MV5): your first-person view, sent while the PC's window is open. */
    private val mirror = MirrorStreamer(pcApi) { pcControlPort() }
    private var mirrorPacer = FramePacer()
    /** True while the PC's view is drawn: it shows what you see, so the floating camera is in it. */
    private var mirrorPass = false

    // Jarvis, the voice assistant (18 Dec). Commands arrive on the GL thread via runJarvis.
    private val jarvis = JarvisController(context, { task -> post(task) }, { cmd -> runJarvis(cmd) }, { text -> onJarvisSaid(text) })
    /** A voice scroll in progress (an eased drag, so pages scroll smoothly and don't fling). */
    private var voiceScroll: VoiceScroll? = null
    /** "Keep scrolling": the screen being scrolled slowly, or null. */
    private var autoScrollId: Int? = null
    private var autoScroll: VoiceScroll? = null

    /** Home, the floating wall of apps (OS1-OS7). */
    private val home: HomeOs = HomeOs(context, pcApi, feedback, { task -> post(task) }, homeActions())

    // matrices
    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val rot = FloatArray(16)
    private val eyeT = FloatArray(16)
    private val headLockedVP = FloatArray(16)

    // ------------------------------------------------------------------ lifecycle

    fun onSurfaceCreated() {
        // After a lost GL context everything made in the old one goes FIRST: GL reuses the same numbers, so
        // releasing an old texture or buffer after making the new ones deleted the new ones.
        val reopen = if (restored) screens.map { it.state.copy(source = sourceFor(it)) } else emptyList()
        screens.forEach { it.content.releaseGl(); it.releaseChrome() }
        screens.clear()
        glass?.release(); glass = null
        leftEye?.release(); rightEye?.release()
        leftEye = null; rightEye = null
        shaders = Shaders()
        draw = Draw(shaders)
        handMeshRenderer = com.deskvr.gl.HandMeshRenderer()
        solidRenderer = com.deskvr.gl.SolidMeshRenderer()
        roomPano.onContextLost()
        home.onContextLost(); homeBackdrop.onContextLost()
        skyRenderer?.onContextLost(); skyRenderer = com.deskvr.gl.SkyPortalRenderer()
        roomRenderer?.onContextLost(); roomRenderer = com.deskvr.room.RoomOutlineRenderer(shaders)
        passthrough.initGl()
        glass = GlassRenderer(context).also { ui = UiCtx(it.batch) }
        // A new GL context: the old cube map is gone. Bake the chosen place again (fades in once ready).
        envRenderer?.onContextLost()
        envRenderer = com.deskvr.env.EnvironmentRenderer(context).also { r ->
            roomFade.choose(com.deskvr.core.env.Environment.parse(settings.environment))
            r.prepare(roomFade.environment)
        }
        placeDock(0f)
        dock.visible = true
        syncSliders()
        // (Re)create screen contents for the new GL context.
        if (!restored) {
            restored = true
            home.data.onPcBack = { if (parkedPc.isNotEmpty()) refreshPcInfo(null) }
            // DeskVR starts with the PC's own screens only (16 Dec, Dylan: "I just want the four blank screens so I
            // can put whatever I want on them"): web pages left open on the phone last time are not brought back.
            val saved = LayoutCodec.decode(host.loadLayout(), nextId)
                .filter { it.kind == ScreenKind.PC_MONITOR || it.kind == ScreenKind.JARVIS }
            if (!saved.isEmpty()) {
                for (s in saved) addEntity(s.copy(id = nextId++), animate = false)
                focusedId = screens.firstOrNull()?.id
            }
            // No PC there: its screens would only stand there blank (12 Dec: Dylan read that as "clicking does not
            // work"). They are put away until it answers, and Home opens: the phone's apps and websites still work.
            refreshPcInfo { info, _ ->
                val now = SystemClock.uptimeMillis()
                if (info != null) {
                    // Every PC display on screen at start, even when an older layout saved fewer of them.
                    if (info.monitors.isNotEmpty() && screens.count { it.state.kind == ScreenKind.PC_MONITOR } < info.monitors.size) addAllMonitors(now)
                    if (screens.isEmpty()) openHomeAtMs = now + HOME_AT_START_MS
                    return@refreshPcInfo
                }
                if (pcApi.configured) {
                    showMessage("Your PC isn't answering. Its screens open by themselves once DeskVR runs there and the cable is in.", now, icon = "alert")
                    Log.w(TAG, "PC not reachable at VR start")
                }
                parkPcScreens()
                if (screens.isNotEmpty()) return@refreshPcInfo
                // CI emulator: a test pattern first, so its feature run has a screen to work with.
                if (ciMode) spawnScreen(ScreenKind.TEST_PATTERN, "", announce = false) else openHomeAtMs = now + HOME_AT_START_MS
            }
        } else {
            for (s in reopen) addEntity(s, animate = false)
        }
        applyEffectiveSettings()
    }

    fun onSurfaceChanged(w: Int, h: Int) {
        viewW = w; viewH = h
        createEyeTargets()
    }

    private fun createEyeTargets() {
        leftEye?.release(); rightEye?.release()
        val scale = currentRenderScale()
        val ew = ((viewW / 2) * scale).toInt().coerceAtLeast(16)
        val eh = (viewH * scale).toInt().coerceAtLeast(16)
        leftEye = RenderTarget(ew, eh, depth = true)
        rightEye = RenderTarget(ew, eh, depth = true)
        gate.invalidate()
    }

    /** Low power keeps its fixed 0.7; otherwise the user's scale, lowered by [dynRes] when needed. */
    private fun currentRenderScale(): Float {
        if (settings.lowPowerMode) return settings.effective().renderScale
        dynRes.setRange(settings.renderScale)
        return dynRes.scale
    }

    fun onCameraReady(desc: CameraDescription) {
        cameraDescription = desc
        glTasks.add { rebuildProjector() }
    }

    private fun rebuildProjector() {
        val d = cameraDescription ?: return
        val frame = lastHandFrame
        val rot = passthrough.rotationDegrees
        val upright = d.rawIntrinsics.rotated(rot)
        val k = if (frame != null) upright.scaledTo(frame.width, frame.height) else upright
        projector = HandProjector(k, settings.gestures.palmWidthMeters, Vec3(settings.cameraOffsetX, settings.cameraOffsetY, -0.01f))
    }

    fun release() {
        jarvis.release()
        stopRecording("VR closed")
        releaseEncoderSurface()
        mirror.pause()
        mirror.releaseEncoder()
        screens.forEach { it.content.releaseGl(); it.releaseChrome() }
        screens.clear()
        glass?.release(); glass = null
        leftEye?.release(); rightEye?.release()
        roomPano.release()
        home.release()
        skyRenderer?.release(); skyRenderer = null
        roomRenderer?.release(); roomRenderer = null
        solidRenderer?.release(); solidRenderer = null
        passthrough.release()
    }

    /** Thread-safe: run [task] on the GL thread at the next frame. */
    fun post(task: () -> Unit) { glTasks.add(task) }

    // ------------------------------------------------------------------ per frame

    fun onDrawFrame() {
        val nowMs = SystemClock.uptimeMillis()
        val dt = if (lastFrameMs == 0L) 1f / 120f else ((nowMs - lastFrameMs) / 1000f).coerceIn(0.001f, 0.1f)
        lastFrameMs = nowMs
        val t0 = System.nanoTime()
        while (true) { (glTasks.poll() ?: break).invoke() }

        val frameNs = (1_000_000_000L / settings.effective().refreshHz)
        headQ = head.predicted(frameNs)
        headYaw = headQ.yaw(); headPitch = headQ.pitch()

        val ar = arCamera
        if (ar != null && ar.running) {
            val pose = ar.onGlFrame()
            headPos = positionFusion.update(pose?.first, pose?.second ?: 0f, headYaw, dt)
            // With position tracking, the view turns with the CAMERA's own orientation for the picture on
            // screen, not the rotation sensor's (which is ~50-100 ms ahead of the camera picture). Otherwise
            // the room in the passthrough lags behind while the screens don't, so on Dylan's S23 the screens
            // looked as if they moved with him. Rotated into DeskVR's world by the measured heading difference.
            // The camera's own orientation is ~50-100 ms behind the motion sensor and updates ~30 times a
            // second. It used to turn the whole VIEW, so every virtual thing (screens, places, the dock) was
            // dragged along with each head turn and then caught up: the world "bent as he moved" (28 Dec,
            // DECISIONS 143). Now the view turns with the sensor, and only the camera picture and the hands seen
            // in it are placed with the camera's orientation, so they still line up with the room.
            val arRot = ar.lastRotation
            val off = positionFusion.headingOffset
            val camValid = pose != null && arRot != null && !off.isNaN()
            camQ = if (camValid && arRot != null) (Quat.fromYaw(off) * arRot).normalized() else headQ
            if (camValid) {
                // DECISIONS 145: the sensor's slow heading drift is taken out while the head is still, so the view
                // stays on the real room; and the eye movement that TURNING causes is worked out from the fast
                // sensor instead of waiting for ARCore's late position, so near things don't swim as you turn.
                headQ = yawDrift.apply(headQ, camQ, dt)
                headYaw = headQ.yaw(); headPitch = headQ.pitch()
                headPos = com.deskvr.core.head.NeckModel.headPosition(headPos, camQ, headQ)
            }
        } else {
            headPos = Vec3.ZERO
            camQ = headQ
            passthrough.update()
        }
        noteViewLag(nowMs)
        // Pinned screens follow their room anchors (they hold still if tracking is lost).
        if (roomPins.update(arCamera, positionFusion, screens, { grabs.isHeld(it) }, dt, nowMs)) layoutDirty = true
        processHandFrame(nowMs)
        updateHandsForDisplay()
        if (openHomeAtMs != 0L && nowMs >= openHomeAtMs) { openHomeAtMs = 0L; if (!home.open && screens.isEmpty()) home.open(HomeTab.FAVORITES, nowMs) }
        home.step(nowMs, dt, waitingForPc = parkedPc.isNotEmpty())
        updateCinema(dt)
        updateGiant(nowMs, dt)
        updateStepThrough(nowMs, dt)
        val wantBackdrop = home.open && !home.roomBehind && !roomFade.peek
        if (wantBackdrop) homeBackdrop.prepare()
        backdrop.set(if (wantBackdrop && homeBackdrop.ready) 1f else 0f)
        backdrop.step(dt * 1000f, settings.reduceMotion)
        // While Home is open your screens fade away behind it.
        val behindHome = 1f - home.fade.value
        if (behindHome < 1f) for (s in screens) s.alpha *= behindHome
        updateRoomScan(nowMs)
        updateTabletop(nowMs)
        updateThirdPersonCamera(dt)
        updateSceneMoves(nowMs)
        updateGrabs(nowMs, dt)
        updatePushes(nowMs)
        updateVoiceScroll(nowMs)
        if (jarvis.tick(nowMs)) feedback.toast()
        if (!settings.handTrackingEnabled) updateGaze(nowMs)
        for (h in hands.values) interact(h, nowMs)
        for (s in screens) {
            if (hands.values.none { (it.hoverTarget as? Target.ScreenPart)?.entity === s }) s.hoveredButton = null
        }
        ripples.removeAll { nowMs - it.startMs > HandsGlass.RIPPLE_MS }

        val fovHalf = Math.toRadians(settings.fovDeg / 2.0).toFloat()
        val fwd = headQ.forward()
        for (s in screens) {
            // From the rectangle as drawn (giant mode grows and moves it), seen from where your head is.
            val drawn = s.rect
            val toCenter = drawn.center - headPos
            val dist = toCenter.length().coerceAtLeast(0.05f)
            val angle = acos(fwd.dot(toCenter / dist).coerceIn(-1f, 1f))
            val half = atan(drawn.halfWidth / dist)
            // A minimized screen counts as out of view, so its PC stream slows and then pauses.
            // Screens faded out by cinema mode count as out of view too: their streams slow and pause.
            // On Home's "Open now" wall every screen shows as a live card.
            val inView = if (home.open) home.showsCards && !s.state.minimized else !s.state.minimized && s.alpha > 0.05f && (s.inCinema || angle < fovHalf + half + 0.1f)
            s.inView = inView
            s.content.updateGl(nowMs, inView)
            s.refreshChrome()
        }
        if (nowMs - lastPlanMs > PLAN_INTERVAL_MS) { lastPlanMs = nowMs; planStreams(nowMs) }

        // Environment: bake a strip of the cube map if one is being made; fade only once it can be drawn.
        envRenderer?.let { r -> if (r.bakeStep()) environmentsPanel.preparing = null }
        val linearBefore = roomFade.linear
        if (!roomFade.environment.isVirtual || envRenderer?.ready == true) roomFade.step(dt * 1000f)
        if (roomFade.environment == com.deskvr.core.env.Environment.JARVIS) envRenderer?.let { r ->
            // The Jarvis place's core follows Jarvis: your voice while it listens, a speech-like beat while it talks.
            val talkPulse = if (jarvis.talking) 0.55f + 0.45f * kotlin.math.abs(kotlin.math.sin(nowJarvisMs() / 95.0)).toFloat() else 0f
            val target = maxOf(talkPulse, if (jarvis.listening) (jarvis.level * 1.4f).coerceIn(0f, 1f) else 0f)
            r.jarvis[0] += (target - r.jarvis[0]) * (1f - kotlin.math.exp(-dt / 0.08f))
            r.jarvis[1] = if (jarvis.talking) 1f else 0f
            r.jarvis[2] = if (jarvis.listening) 1f else 0f
        }
        // One place waved out to make room for the next: prepare the next one now (it waves in once baked).
        roomFade.takeSwitch()?.let { prepareEnvironment(it, nowMs) }
        // The wave starts where you are looking, and keeps that start while it runs.
        if (!roomFade.inTransition) {
            val f = headQ.forward()
            waveOrigin[0] = f.x; waveOrigin[1] = f.y; waveOrigin[2] = f.z
        }
        if (linearBefore >= 1f && roomFade.linear < 1f) feedback.placeEnter()
        else if (linearBefore <= 0f && roomFade.linear > 0f) feedback.placeLeave()
        envRenderer?.setWave(roomFade.inTransition, waveOrigin[0], waveOrigin[1], waveOrigin[2], roomFade.front, roomFade.placeInside)

        composeUi(nowMs, dt)
        meshItems = if (tpCam.placed || (RenderLayer.ANIMATED_HANDS in plan && !debugMask)) handMeshItems(dt * 1000f) else emptyList()
        render(nowMs)

        fps.frame(nowMs)
        frameMsAvg = frameMsAvg * 0.95f + (System.nanoTime() - t0) / 1e6f * 0.05f
        housekeeping(nowMs)
    }

    // ------------------------------------------------------------------ hands

    private val twoPalm = com.deskvr.core.hand.TwoPalmRecenter()
    private var lastResultMs = 0L
    private var resultGapMs = 33f
    /** Hands count as lost after this long without a result: 200 ms, longer when results come slowly. */
    private val handLostMs: Long get() = (resultGapMs * 2.5f).toLong().coerceIn(HAND_LOST_MS, 600L)
    private var statResults = 0
    private var statWithHand = 0
    private var statSinceMs = 0L

    private fun processHandFrame(nowMs: Long) {
        // Keyboard-and-mouse mode: no hand results are used (hands time out below and stop acting).
        val frame = if (settings.handTrackingEnabled) handTracker.latest.get() else null
        if (frame != null && frame !== lastHandFrame) {
            val firstFrame = lastHandFrame == null
            lastHandFrame = frame
            // Camera capture to result in hand: the whole hand-tracking delay (inference, PC round trip, queues).
            val handAgeMs = (SystemClock.elapsedRealtimeNanos() - frame.captureNs) / 1e6f
            if (handAgeMs in 0f..2000f) { handLatencySumMs += handAgeMs; handLatencyCount++ }
            // Every 5 s: how fast hand results arrive and how many contain a hand (a slow or blind tracker
            // shows here, not as "gestures don't work").
            statResults++; if (frame.hands.isNotEmpty()) statWithHand++
            // A slow tracker (overloaded phone, busy PC) answers every 150-300 ms: with a fixed 200 ms
            // timeout every hand counted as lost between results, which hid the ghost hand and dropped grabs.
            if (lastResultMs > 0L) resultGapMs += ((nowMs - lastResultMs).coerceAtMost(1000L) - resultGapMs) * 0.2f
            lastResultMs = nowMs
            if (statSinceMs == 0L) statSinceMs = nowMs
            if (nowMs - statSinceMs >= 5000L) {
                Log.i(TAG, "Hand tracking: %.1f results/s, %d%% with a hand, source=%s, inference %d ms".format(
                    statResults * 1000f / (nowMs - statSinceMs), if (statResults > 0) statWithHand * 100 / statResults else 0,
                    handTracker.source, frame.inferenceMs))
                statResults = 0; statWithHand = 0; statSinceMs = nowMs
            }
            if (firstFrame || projector == null || projector!!.intrinsics.width != frame.width) rebuildProjector()
            val proj = projector
            val cfg = settings.gestures
            val captureMs = frame.captureNs / 1_000_000L
            // A hand missing from this result breaks its "steady" run.
            for (h in hands.values) if (frame.hands.none { it.hand == h.hand }) h.gate.onLost()
            for (lm in frame.hands) {
                val h = hands.getValue(lm.hand)
                // Ignore stray far-away "hands" and single-result flickers (CardboardXR's gate).
                // The "far stray hand" check is only for a NEW hand. A hand seen in the last second (or holding a
                // window) is the same hand: a fist looks narrower, so its depth guess reads far, and after one
                // missed result the gate refused the fist again and again (10 Dec: grabs dropped with a steady fist).
                val known = grabs.held(h.hand) != null || h.touch.active || (h.lastSeenMs > 0L && nowMs - h.lastSeenMs < 1000L)
                if (!h.gate.onResult(proj?.palmDepth(lm) ?: 0.4f, known)) continue
                h.present = true; h.lastSeenMs = nowMs
                h.pushLandmarks(lm, captureMs)
                if (proj != null) h.depth.update(proj.palmDepth(lm), frame.captureNs / 1e9)
                h.reach = h.depth.reach()
                val shape = HandShapes.measure(lm, cfg)
                h.shape = shape
                val rawBefore = h.classifier.raw
                h.gesture = h.classifier.update(shape, nowMs)
                // One line per change of the raw pose, so a gesture that never fires can be diagnosed from logcat.
                if (h.classifier.raw != rawBefore) Log.i(TAG, "Hand ${h.hand.name}: raw=${h.classifier.raw} shown=${h.gesture} " +
                    "reach i=%.2f m=%.2f r=%.2f p=%.2f pinch=%.2f thumbOut=%b palmToCam=%b".format(
                        shape.index, shape.middle, shape.ring, shape.pinky, shape.pinchRatio, shape.thumbOut, shape.palmFacesCamera))
                onGestureChanged(h, nowMs)
                updateTwoFingerScroll(h, nowMs)
                // Spider-Man pose (Home). Never while touching or holding a window.
                val suppressed = h.touch.active || grabs.held(h.hand) != null
                if (h.web.update(h.gesture == HandGesture.WEB, suppressed, nowMs) == WebPoseEvent.TRIGGERED) {
                    Log.i(TAG, "Web pose: Home ${if (home.open) "close" else "open"} (${h.hand.name})")
                    toggleHome(nowMs)
                }
                // Open palm turned UP (tabletop), told apart from the palm held up toward you (recenter) by how
                // the hand leans away from the camera (core PalmUp).
                val free = grabs.held(h.hand) == null && !h.touch.active
                h.palmUp = free && (h.gesture == HandGesture.PALM || h.gesture == HandGesture.OPEN) && shape.palmFacesCamera &&
                    com.deskvr.core.screens.PalmUp.isPalmUp(lm.px(LM.MIDDLE_MCP) - lm.px(LM.WRIST), lm.py(LM.MIDDLE_MCP) - lm.py(LM.WRIST),
                        (lm.xyz[LM.MIDDLE_MCP * 3 + 2] - lm.xyz[LM.WRIST * 3 + 2]) * lm.imageWidth, lm.ny(LM.WRIST))
                val upProgress = h.palmUpHold.update(h.palmUp, nowMs)
                if (h.palmUpHold.consumeFired(upProgress) && !tabletop.open) {
                    Log.i(TAG, "Palm up hold: tabletop (${h.hand.name})")
                    openTabletop(h, nowMs)
                }
                // Open palm toward the camera, held -> recenter.
                val palmOpen = (h.gesture == HandGesture.PALM || (h.gesture == HandGesture.OPEN && shape.palmFacesCamera)) &&
                    free && !h.palmUp && !(tabletop.open && tabletopHand == h.hand)
                h.palmOpen = palmOpen
                h.palmProgress = h.palmHold.update(palmOpen, nowMs)
                if (h.palmHold.consumeFired(h.palmProgress)) { Log.i(TAG, "Palm hold: recenter (${h.hand.name})"); recenter(nowMs) }
                // The same palm swiped sideways: next / previous scene (18 Dec). Head-relative, so turning
                // your head isn't a swipe. A swipe never also recenters (the hold is cancelled until you let go).
                if (settings.sceneSwipe) {
                    val rel = h.palmCenter()?.let { headQ.conjugate().rotate(it - headPos) }
                    val swipe = h.palmSwipe.update(palmOpen && rel != null, rel?.x ?: Float.NaN, rel?.y ?: Float.NaN, nowMs)
                    if (swipe != 0) {
                        h.palmHold.suppressUntilRelease()
                        Log.i(TAG, "Palm swipe ${if (swipe > 0) "right: next" else "left: previous"} scene (${h.hand.name})")
                        cycleScene(swipe, nowMs)
                    }
                }
            }
            // Both open palms toward you for half a second: a quicker recenter (new hand control, DECISIONS 116).
            val l = hands[Hand.LEFT]; val r = hands[Hand.RIGHT]
            val lOpen = l != null && l.present && l.palmOpen
            val rOpen = r != null && r.present && r.palmOpen
            if (twoPalm.update(lOpen, rOpen, nowMs)) {
                Log.i(TAG, "Two-palm hold: recenter")
                hands.values.forEach { it.palmHold.suppressUntilRelease() }
                recenter(nowMs)
            }
            if (lOpen && rOpen) for (h in hands.values) h.palmProgress = maxOf(h.palmProgress, twoPalm.progress)
        }
        // Lost hands
        for (h in hands.values) {
            if (h.present && nowMs - h.lastSeenMs > handLostMs) {
                h.present = false
                airPinch -= h.hand
                endTouch(h, nowMs, cancelled = true)
                endTwoFingerScroll(h, lost = true)
                h.gate.onLost()
                h.web.handLost(nowMs)
                h.palmProgress = h.palmHold.update(false, nowMs)
                h.clearTracking()
            }
        }
        if (calib.active) {
            calib.onFrame(hands.values.firstOrNull { it.present }?.depth?.depthM ?: Float.NaN, nowMs)
            if (calib.step == CalibrationController.Step.DONE) finishCalibration(nowMs)
        }
        // While a hand holds something its identity is locked, so a left/right swap never moves the grab.
        handTracker.lockedHands = hands.values.filter { it.touch.active || it.twoFinger.active || grabs.held(it.hand) != null }.map { it.hand }.toSet()
    }

    /** Pinch starts/ends follow the debounced gesture. A fist always wins: it cancels a pinch. */
    private fun onGestureChanged(h: HandRuntime, nowMs: Long) {
        val pinching = h.gesture == HandGesture.PINCH
        when (h.pinchLife.onGesture(h.gesture, nowMs, touching = h.touching != null)) {
            com.deskvr.core.interact.PinchLifecycle.Action.BEGIN -> { airPinch -= h.hand; beginTouch(h, nowMs); h.pinchStartMs = nowMs }
            // A fist right after a pinch began is a fist forming: cancel, no click. Any other end is a release.
            com.deskvr.core.interact.PinchLifecycle.Action.CANCEL -> { airPinch -= h.hand; endTouch(h, nowMs, cancelled = true) }
            com.deskvr.core.interact.PinchLifecycle.Action.END -> { airPinch -= h.hand; endTouch(h, nowMs, cancelled = false) }
            com.deskvr.core.interact.PinchLifecycle.Action.NONE -> Unit
        }
        h.wasPinching = pinching
    }

    // ------------------------------------------------------------------ two-finger scroll (DECISIONS 129)

    /**
     * Index and middle finger held together, pointed at a screen: scrolls it as the hand moves, up/down and
     * sideways, with the flick glide of a pinch-drag. It starts only on screen content (never a button, the
     * dock or a panel), never clicks, and leaves the pinch path untouched. Hand results, GL thread.
     */
    private fun updateTwoFingerScroll(h: HandRuntime, nowMs: Long) {
        val want = settings.twoFingerScroll && h.gesture == HandGesture.SCROLL && h.touching == null && grabs.held(h.hand) == null
        if (!want) { endTwoFingerScroll(h, lost = false); return }
        if (h.twoFinger.active) return
        val ray = h.scrollRay ?: h.touchRay ?: return
        val hit = findHit(h, ray, nowMs) ?: return
        val sp = hit.target as? Target.ScreenPart ?: return
        if (sp.part !is ChromeHit.Content) return
        val (u, v) = touchUv(sp, ray) ?: return
        h.twoFinger.reversed = settings.twoFingerScrollReversed
        h.twoFinger.begin(u, v)
        h.scrolling = Touching(sp, u, v, hit.point)
        focus(sp.entity)
        feedback.touch()
        ripples += Ripple(hit.point, sp.entity.rect.normal, nowMs, strong = false)
        Log.i(TAG, "Two-finger scroll: start on ${sp.entity.state.kind} ${sp.entity.id} at %.3f,%.3f (${h.hand.name}, reversed=${h.twoFinger.reversed})".format(u, v))
    }

    /** Per render frame while two-finger scrolling: the page follows the fingers. */
    private fun moveTwoFingerScroll(h: HandRuntime) {
        val s = h.scrolling ?: return
        val ray = h.scrollRay ?: return
        val (u, v) = touchUv(s.target, ray) ?: return
        val e = (s.target as? Target.ScreenPart)?.entity ?: return
        e.lastHoverMs = SystemClock.uptimeMillis()
        for (ev in h.twoFinger.move(u, v)) {
            if (ev is TouchEvent.DragStart) Log.i(TAG, "Two-finger scroll: moving ${e.id}")
            e.content.touch(ev)
        }
    }

    /** Fingers apart, pose ended or hand lost: let go (a moving page glides on), or stop dead when the hand was lost. */
    private fun endTwoFingerScroll(h: HandRuntime, lost: Boolean) {
        if (!h.twoFinger.active) return
        val ev = if (lost) h.twoFinger.cancel() else h.twoFinger.end()
        val e = (h.scrolling?.target as? Target.ScreenPart)?.entity
        h.scrolling = null
        if (ev != null && e != null) e.content.touch(ev)
        Log.i(TAG, "Two-finger scroll: end (${if (lost) "hand lost" else "fingers apart"})")
    }

    /** Camera time (ms) of the passthrough frame on screen; hands are predicted to it. */
    private fun shownCameraMs(): Long {
        val nowRt = SystemClock.elapsedRealtimeNanos()
        val ts = passthrough.frameTimestampNs
        val t = if (passthrough.hasFrame && abs(nowRt - ts) < 500_000_000L) ts else nowRt - 40_000_000L
        return t / 1_000_000L
    }

    private fun passGeometry(): PassthroughGeometry {
        val pr = FloatArray(4).also { computePassRect(it) }
        return PassthroughGeometry(pr[0], pr[1], pr[2], pr[3], 20f)
    }

    /** Per render frame: predicted landmarks, touch rays, mask and world points for each hand. */
    private fun updateHandsForDisplay() {
        val geom = passGeometry()
        val cal = TouchCalibration(settings.touchCalOffsetX, settings.touchCalOffsetY, settings.touchCalScale)
        val shownMs = shownCameraMs()
        val look = settings.handLook
        val aspect = passthrough.uprightAspect
        // The animated hand replaces the camera picture of your hand: in its own look, and over an environment
        // for the camera looks (no real-room pixels around your hand there, Dylan 17 Dec).
        val animated = RenderPlan.layers(settings, inEnvironment = envShown() || backdrop.value > 0.5f).contains(RenderLayer.ANIMATED_HANDS)
        meshReady.clear()
        for (h in hands.values) {
            if (!h.present) { h.touchRay = null; h.scrollRay = null; h.palmRay = null; h.steadyRay = null; h.mask = null; h.frontMask = null; h.world = null; h.shown = null; meshDepth.remove(h.hand); continue }
            val shown = h.predictedAt(shownMs) ?: continue
            h.shown = shown
            val aim = h.predictedAt(shownMs + settings.gestures.predictionMs.toLong()) ?: shown
            val (tx, ty) = HandRuntime.pinchPoint(aim)
            h.rawPinch = tx to ty
            h.touchRay = TouchRay.build(tx, ty, geom, cal, camQ, headPos)
            val (fx, fy) = HandRuntime.twoFingerPoint(aim)
            h.scrollRay = TouchRay.build(fx, fy, geom, cal, camQ, headPos)
            val (px, py) = HandRuntime.palmPoint(aim)
            h.palmRay = TouchRay.build(px, py, geom, cal, camQ, headPos)
            val (sx, sy) = HandRuntime.palmPoint(shown)
            h.steadyRay = TouchRay.build(sx, sy, geom, cal, camQ, headPos)
            h.world = projector?.landmarksInWorld(shown, camQ, headPos)
            if (animated && !debugMask) {
                h.mask = null; h.frontMask = null
                if (buildHandMesh(h, shown, geom, cal)) { meshReady += h.hand; meshBuiltMs[h.hand] = SystemClock.uptimeMillis() }
                continue
            }
            // The third-person camera films your hands as the animated hand whatever look you see them in.
            if (tpCam.placed && buildHandMesh(h, shown, geom, cal)) { meshReady += h.hand; meshBuiltMs[h.hand] = SystemClock.uptimeMillis() }
            h.mask = when {
                debugMask || look == HandLook.REAL || look == HandLook.BOTH ->
                    HandMaskBuilder.build(shown, aspect, settings.handMaskSize, settings.handMaskSoftness)
                look == HandLook.GHOST ->
                    HandMaskBuilder.build(shown, aspect, HandMaskBuilder.GHOST_SIZE * settings.handMaskSize, HandMaskBuilder.GHOST_SOFTNESS)
                else -> null
            }
            // The camera picture of the hand drawn over the screens uses a roomier shape than the outline:
            // the hand result is a few frames older than the picture, so a tight shape cut fingertips and edges
            // off a moving hand and let the screen show through them (Dylan: "works kind of, but not really well").
            // A thin band of real room around the hand is far better than a chopped hand.
            h.frontMask = if (h.mask != null) HandMaskBuilder.build(shown, aspect, FRONT_MASK_SIZE * settings.handMaskSize, 0.35f) else null
        }
    }

    /**
     * The animated hands to draw this frame. A hand whose tracking drops out for a moment (a missed camera
     * result, a fast move, a hand turned edge-on) stays where it was last seen and fades out over
     * [MESH_HOLD_MS] instead of vanishing for those frames: with no camera picture of your real hand behind it,
     * every gap read as "the hand doesn't always show" (Dylan, 17 Dec). Headsets fade a lost hand the same way.
     */
    private fun handMeshItems(dtMs: Float): List<com.deskvr.gl.HandMeshRenderer.Item> {
        val now = SystemClock.uptimeMillis()
        return hands.values.mapNotNull { h ->
            val live = h.present && h.hand in meshReady
            val age = now - (meshBuiltMs[h.hand] ?: return@mapNotNull null)
            if (!live && age > MESH_HOLD_MS) return@mapNotNull null
            val joints = meshJoints[h.hand] ?: return@mapNotNull null
            val alpha = if (live) 1f else (1f - age.toFloat() / MESH_HOLD_MS).coerceIn(0f, 1f)
            val target = if (!h.present) 0f else if (h.gesture == HandGesture.PINCH) 1f
                else (1f - (((h.shape?.pinchRatio ?: 1f) - 0.15f) / 0.6f).coerceIn(0f, 1f)) * 0.6f
            // Eased (about 60 ms up, 120 ms down) so a gesture that flips for a frame doesn't flash the fingertips.
            val was = meshGlow[h.hand] ?: target
            val pinch = was + (target - was) * (1f - kotlin.math.exp(-dtMs / if (target > was) 20f else 40f))
            meshGlow[h.hand] = pinch
            com.deskvr.gl.HandMeshRenderer.Item(handMeshes.getValue(h.hand), joints, pinch, grabs.held(h.hand) != null, alpha)
        }
    }

    /**
     * Places the 21 joints for the animated hand and rebuilds its mesh. Each joint sits on the same sight line
     * the touch ray uses for that point of the camera picture (same geometry and calibration), so the drawn
     * pinch lands exactly where the pinch cursor is; its distance is the palm's estimated depth (smoothed, so
     * the hand doesn't pulse in depth) plus the tracker's per-joint relative depth.
     */
    private fun buildHandMesh(h: HandRuntime, lm: com.deskvr.core.hand.HandLandmarks, geom: PassthroughGeometry, cal: TouchCalibration): Boolean {
        val proj = projector
        val raw = proj?.palmDepth(lm)?.takeIf { it.isFinite() }?.coerceIn(0.15f, 0.9f) ?: DEFAULT_HAND_DEPTH_M
        // Eased over ~120 ms whatever the frame rate (it was 30% a frame: at 72 fps almost no smoothing, so palm-size
        // wobble pumped the hand in and out). Only a jump of 30 cm (a new hand) is taken at once.
        val prev = meshDepth[h.hand]
        val nowMs = SystemClock.uptimeMillis()
        val dtMs = (nowMs - (meshDepthMs[h.hand] ?: nowMs)).coerceIn(0L, 100L)
        meshDepthMs[h.hand] = nowMs
        val depth = if (prev == null || kotlin.math.abs(raw - prev) > 0.30f) raw
            else prev + (raw - prev) * (1f - kotlin.math.exp(-dtMs / 120f))
        meshDepth[h.hand] = depth
        // Built into a scratch array first: a bad result (non-finite numbers from the tracker or its
        // prediction) leaves the last good hand in place instead of a broken or missing one.
        val pts = meshScratch
        for (i in 0 until LM.COUNT) {
            if (!lm.nx(i).isFinite() || !lm.ny(i).isFinite()) return false
            val (cx, cy) = cal.apply(lm.nx(i), lm.ny(i))
            val dir = geom.directionFor(cx, cy)
            val rel = (proj?.relativeDepth(lm, i, depth) ?: 0f).let { if (it.isFinite()) it.coerceIn(-0.08f, 0.08f) else 0f }
            val d = (depth + rel).coerceAtLeast(0.08f)
            val k = d / (-dir.z).coerceAtLeast(0.2f)
            pts[i] = headPos + camQ.rotate(dir * k)
            if (!pts[i].x.isFinite() || !pts[i].y.isFinite() || !pts[i].z.isFinite()) return false
        }
        if (!handMeshes.getValue(h.hand).build(pts)) return false
        val keep = meshJoints.getOrPut(h.hand) { Array(LM.COUNT) { Vec3.ZERO } }
        pts.copyInto(keep)
        return true
    }

    /** Thread-safe: starts the ~15 s reach calibration (from Settings or the first-run guide). */
    fun startCalibration() = post {
        calib.start(SystemClock.uptimeMillis())
        feedback.panelOpened()
    }

    private fun finishCalibration(nowMs: Long) {
        val g = settings.gestures
        val r = calib.result(g.reachNearM, g.reachFarM)
        calib.cancel()
        updateSettings(settings.copy(
            touchCalOffsetX = r.touch.offsetX, touchCalOffsetY = r.touch.offsetY, touchCalScale = r.touch.scale,
            reachCalibrated = true, gestures = g.copy(reachNearM = r.reachNearM, reachFarM = r.reachFarM),
        ), persist = true)
        Log.i(TAG, "Calibration: $r")
        feedback.recentered()
        showMessage("Calibration saved. Touch should line up with your fingertip now.", nowMs, icon = "check")
    }

    private fun toggleHome(nowMs: Long) { if (calib.active || lensCheck) return; home.toggle(nowMs) }

    /** Performance overlay: "3DoF", or ARCore's state and how far the head has moved. */
    private fun positionLine(): String {
        val ar = arCamera ?: return "3DoF"
        if (!ar.running) return "3DoF"
        val room = if (roomPins.state == com.deskvr.core.room.RoomLockState.NONE) "" else "  room ${roomPins.state.name.lowercase()}"
        return (if (ar.trackingState == "tracking") String.format(Locale.US, "6DoF %.0f cm", headPos.length() * 100f)
            else "6DoF ${ar.trackingState}") + room
    }

    /** Any thread: a short notice in the headset. */
    fun notice(text: String) { glTasks.add { showMessage(text, SystemClock.uptimeMillis()) } }

    private fun recenter(nowMs: Long) {
        head.requestRecenter()
        positionFusion.recenter()
        yawDrift.reset()
        feedback.recentered()
        // Recenter is the way back from anywhere: normal-size screens, and out of any doorway (GM3, ST5).
        if (giant.active) giant.reset()
        if (step.active) step.close()
        home.recentered(nowMs)
        if (cinema.active) {
            // In the cinema, recenter brings the big screen in front of you; your layout stays as it was.
            cinemaRecenterAtMs = nowMs + 150L
            showMessage("Recentered: the cinema screen is in front of you", nowMs)
            return
        }
        // Like a headset's recenter: your screens come back in a tidy row in front of you, upright, at their
        // standard size. Done a few frames later, once the view has turned to where you look now.
        tidyAtMs = nowMs + 150L
        showMessage("Recentered: screens in front of you", nowMs)
    }

    private var tidyAtMs = 0L

    /** Runs a layout change but leaves screens pinned to the room where they are (they belong to the room, not the layout). */
    private inline fun keepPinned(block: () -> Unit) {
        val kept = screens.filter { it.state.pinned }.associate { it.id to it.state.pose }
        block()
        if (kept.isEmpty()) return
        for (e in screens) kept[e.id]?.let { e.state = e.state.copy(pose = it) }
    }

    private var cinemaRecenterAtMs = 0L

    private fun tidyIfDue(nowMs: Long) {
        if (cinemaRecenterAtMs != 0L && nowMs >= cinemaRecenterAtMs) { cinemaRecenterAtMs = 0L; cinema.recenter(headYaw, headPos) }
        if (tidyAtMs == 0L || nowMs < tidyAtMs) return
        tidyAtMs = 0L
        keepPinned { tidyNow() }
    }

    private fun tidyNow() {
        for (e in screens) {
            e.state = e.state.copy(tilt = 0f, turn = 0f)
            if (e.state.minimized) e.state = e.state.copy(minimized = false)
        }
        applyDeskLayout()
        // Non-PC screens (browser, YouTube) go on a row just below.
        val others = screens.filter { it.state.kind != ScreenKind.PC_MONITOR }
        if (others.isNotEmpty()) {
            val laid = LayoutEngine.gather(others.map { it.state }, headYaw, settings.defaultDistanceM)
            for (st in laid) screens.firstOrNull { it.id == st.id }?.let { it.state = st.copy(pose = st.pose.copy(pitch = -0.38f), resolution = it.state.resolution) }
        }
        layoutDirty = true
    }

    private fun findHit(h: HandRuntime?, ray: Ray, nowMs: Long): Hit? {
        var best: Hit? = null
        fun consider(hit: Hit) { if (best == null || hit.t < best!!.t) best = hit }
        for (p in panels) {
            val r = p.hit(ray) ?: continue
            val target: Target = when (p) {
                keyboardPanel -> p.buttonAt(r.u, r.v)?.let { Target.PanelButtonT(p, it.id) }
                    ?: keyboardPanel.keyAt(r.u, r.v)?.let { Target.KeyT(it) } ?: Target.PanelBackground(p)
                else -> p.sliderAt(r.u, r.v)?.let { Target.PanelSliderT(p, it) }
                    ?: p.buttonAt(r.u, r.v)?.let { Target.PanelButtonT(p, it.id) }
                    ?: Target.PanelBackground(p)
            }
            consider(Hit(target, r.t - 0.005f, r.point))
        }
        // Home hides the screens. A hand still in the pose that opened it doesn't pick anything.
        if (home.open) {
            if (h == null || !h.web.isActive) home.hit(ray)?.let { (target, t) -> consider(Hit(target, t, ray.at(t))) }
            return best
        }
        for (s in screens) {
            // Screens faded away for cinema mode can't be touched, nor a screen that is a doorway.
            if (s.state.minimized || s.alpha < 0.5f) continue
            if (step.active && s.id == step.screenId) continue
            val (part, t) = s.hitTest(ray, nowMs, s.id == focusedId) ?: continue
            consider(Hit(Target.ScreenPart(s, part), t, ray.at(t)))
        }
        // The tabletop model is in front of everything it overlaps (it floats close to you).
        tabletop.hit(ray, screens.map { it.state })?.let { (id, t) -> consider(Hit(Target.Miniature(id), t - 0.02f, ray.at(t))) }
        if (tpCam.placed) cameraHitT(ray)?.let { t -> consider(Hit(Target.CameraBody, t - 0.01f, ray.at(t))) }
        return best
    }

    /** Distance along [ray] to the floating camera's grab sphere, or null. */
    private fun cameraHitT(ray: Ray): Float? {
        val oc = ray.origin - tpCam.position
        val b = oc.dot(ray.direction)
        val c = oc.dot(oc) - com.deskvr.core.render.CameraModelMesh.GRAB_RADIUS_M * com.deskvr.core.render.CameraModelMesh.GRAB_RADIUS_M
        val disc = b * b - c
        if (disc < 0f) return null
        val t = -b - kotlin.math.sqrt(disc)
        return if (t > 0f) t else null
    }

    /** A ray turned by a small angle (degrees) from [ray], for the forgiving hover probes. */
    private fun offsetRay(ray: Ray, dxDeg: Float, dyDeg: Float): Ray {
        if (dxDeg == 0f && dyDeg == 0f) return ray
        val d = ray.direction
        val right = d.cross(Vec3.UP).let { if (it.length() < 1e-4f) Vec3.RIGHT else it.normalized() }
        val up = right.cross(d).normalized()
        val k = (Math.PI / 180.0).toFloat()
        return Ray(ray.origin, (d + right * tan(dxDeg * k) + up * tan(dyDeg * k)).normalized())
    }

    /** Window part under the open palm, or null (panels in front block it). */
    private fun grabTargetAt(ray: Ray, nowMs: Long): GrabTarget? {
        // Cinema mode keeps the big screen where it is; with the tabletop open a fist closes the model instead.
        if (cinema.visible || tabletop.open || home.open) return null
        val hit = findHit(null, ray, nowMs) ?: return null
        val sp = hit.target as? Target.ScreenPart ?: return null
        val part = when (val p = sp.part) {
            is ChromeHit.Corner -> WindowPart.Corner(p.index)
            // One-hand resize, made easy to hit: a fist anywhere in a corner region of the picture (the outer
            // fifth each way) resizes, not just on the small corner handle that only shows after a hover
            // (Dylan, 11 Dec: "the screen resizing does not work").
            is ChromeHit.Content -> {
                val r = sp.entity.rect
                val fx = p.hit.localX / r.halfWidth; val fy = p.hit.localY / r.halfHeight
                if (kotlin.math.abs(fx) > 1f - CORNER_ZONE && kotlin.math.abs(fy) > 1f - CORNER_ZONE) {
                    WindowPart.Corner(when { fx < 0f && fy > 0f -> 0; fx > 0f && fy > 0f -> 1; fx > 0f -> 2; else -> 3 })
                } else WindowPart.Body
            }
            else -> WindowPart.Body
        }
        return GrabTarget(sp.entity.id, part)
    }

    private val windowAccess = object : WindowAccess {
        override fun state(id: Int): ScreenState? = screens.firstOrNull { it.id == id }?.state
        override fun setPose(id: Int, pose: ScreenPose) {
            screens.firstOrNull { it.id == id }?.let {
                it.state = ScreenOrientation.follow(it.state, it.state.copy(pose = pose)); layoutDirty = true
            }
        }
        override fun setSize(id: Int, size: ScreenSize) {
            screens.firstOrNull { it.id == id }?.let { it.state = it.state.copy(size = size); layoutDirty = true }
        }
        override fun setTilt(id: Int, tilt: Float) {
            // A tilted screen is drawn flat (a curve only bends around you when upright).
            screens.firstOrNull { it.id == id }?.let { it.state = it.state.copy(tilt = tilt); layoutDirty = true }
        }
    }

    /** Window grabbing for both hands (fist = move, fist on a corner = resize, two fists = scale). */
    private fun updateGrabs(nowMs: Long, dt: Float) {
        tidyIfDue(nowMs)
        val cfg = settings.gestures
        val inputs = HashMap<Hand, HandInput>()
        for (h in hands.values) {
            val ray = h.palmRay
            val canHover = h.present && ray != null && (h.gesture == HandGesture.OPEN || h.gesture == HandGesture.NONE) && !h.touch.active &&
                h.reach >= cfg.hoverMinReach && !(h.web.isActive)
            // A pinch that tightens into a fist is the click hand curling, not a grab: on 12 Dec two of Dylan's
            // YouTube pinches turned into fists and dragged the window instead of clicking. No grab starts
            // while pinching or for a moment after a pinch-click.
            val pinchCurl = h.pinchLife.blocksGrab(nowMs, h.touch.active, grabs.held(h.hand) != null)
            val over = if (canHover) h.grabHover.update(nowMs) { dx, dy -> grabTargetAt(offsetRay(ray!!, dx, dy), nowMs) }
                else { h.grabHover.reset(); null }
            inputs[h.hand] = HandInput(h.present, if (pinchCurl) HandGesture.NONE else h.gesture, if (pinchCurl) null else over, ray?.direction, h.reach, ray?.origin ?: headPos, roll = h.shown?.let { lm ->
                kotlin.math.atan2(lm.py(LM.PINKY_MCP) - lm.py(LM.INDEX_MCP), lm.px(LM.PINKY_MCP) - lm.px(LM.INDEX_MCP))
            })
        }
        grabs.update(inputs, windowAccess, dt, nowMs)
        for ((hand, ev) in grabs.events) {
            when (ev) {
                is GrabEvent.Started -> {
                    screens.firstOrNull { it.id == ev.target.windowId }?.let { focus(it) }
                    feedback.grab()
                    Log.i(TAG, "Grab started: ${hand.name} ${grabs.machine(hand).mode} ${ev.target.windowId}")
                }
                is GrabEvent.Ended -> {
                    Log.i(TAG, "Grab ended: ${hand.name} ${ev.windowId} (${ev.reason})")
                    feedback.release()
                    screens.firstOrNull { it.id == ev.windowId }?.let {
                        applyResolutionAfterResize(it)
                        // A pinned screen you moved is pinned again where you left it.
                        if (it.state.pinned) { roomPins.moved(arCamera, positionFusion, it); layoutDirty = true }
                    }
                }
            }
        }
        // Hover glow + lift: ~0.6 while an open hand is over a window, 1 while it is held.
        for (s in screens) {
            val held = grabs.isHeld(s.id)
            val hovered = Hand.entries.any { grabs.hovered(it)?.windowId == s.id }
            s.glowAnim.set(if (!settings.hoverGlow) 0f else if (held) 1f else if (hovered) 0.6f else 0f)
            s.glowAnim.step(dt * 1000f, settings.reduceMotion)
            if (held || hovered) s.lastHoverMs = nowMs
        }
    }

    /** Fingertip hover (with snapping/hysteresis) and per-frame pinch moves. */
    private fun interact(h: HandRuntime, nowMs: Long) {
        val ray = h.touchRay
        if (!h.present || ray == null) { h.hoverTarget = null; return }
        // Two-finger scrolling: nothing else is aimed or pressed with this hand meanwhile.
        if (h.scrolling != null) { h.hoverTarget = null; moveTwoFingerScroll(h); return }
        val cfg = settings.gestures
        val touching = h.touching
        val tgt: Target? = when {
            touching != null -> touching.target
            grabs.held(h.hand) != null || h.gesture == HandGesture.FIST -> { h.hover.reset(); null }
            h.reach < cfg.hoverMinReach && !home.open -> { h.hover.reset(); null }
            else -> h.hover.update(nowMs) { dx, dy -> findHit(h, offsetRay(ray, dx, dy), nowMs)?.target }
        }
        h.hoverTarget = tgt
        if (tgt != null && touching == null) h.aim.record(nowMs, tgt, ray)
        for (p in panels) {
            val id = when {
                tgt is Target.PanelButtonT && tgt.panel === p -> tgt.id
                tgt is Target.PanelSliderT && tgt.panel === p -> tgt.slider.id
                tgt is Target.KeyT && p === keyboardPanel -> KeyboardPanel.keyId(tgt.key.row, tgt.key.x)
                else -> null
            }
            if (id != null || otherHandHovers(h, p) == null) p.setHovered(id)
        }
        if (tgt is Target.ScreenPart) {
            tgt.entity.lastHoverMs = nowMs
            tgt.entity.hoveredButton = when (val part = tgt.part) {
                is ChromeHit.TopButton -> part.id
                is ChromeHit.Handle -> "#grab"
                is ChromeHit.Corner -> "#corner${part.index}"
                is ChromeHit.Content -> null
            }
        }
        // A soft tick when the fingertip moves onto a new control.
        val hoverId = when (tgt) {
            is Target.PanelButtonT -> tgt.id; is Target.PanelSliderT -> tgt.slider.id
            is Target.KeyT -> KeyboardPanel.keyId(tgt.key.row, tgt.key.x); is Target.HomeTile -> "home${tgt.index}${tgt.close}"
            is Target.ScreenPart -> (tgt.part as? ChromeHit.TopButton)?.id?.let { "scr${tgt.entity.id}.$it" }
            else -> null
        }
        if (hoverId != hoverIds[h.hand]) { hoverIds[h.hand] = hoverId; if (hoverId != null && touching == null) feedback.hover() }

        if (touching != null) when (touching.target) {
            is Target.Miniature -> { dragMiniature(ray); return }
            is Target.HomeTile, Target.HomeWall -> { home.drag(h.hand, h.steadyRay ?: ray, nowMs); return }
            Target.CameraBody -> { cameraDrag?.let { (d, off) -> tpCam.moveTo(ray.at(d) + off, headPos) }; return }
            else -> Unit
        }
        if (touching != null && h.touch.active) {
            val uv = touchUv(touching.target, ray) ?: return
            touching.u = uv.first; touching.v = uv.second
            crossMonitorDrag(touching, ray, nowMs)
            val ev = h.touch.move(TouchPoint(uv.first, uv.second), headRelative((h.steadyRay ?: ray).direction), nowMs) ?: return
            dispatchTouch(h, touching, ev, nowMs)
        }
    }

    /**
     * Drag and drop between Windows displays: while a PC screen holds the left button down (long press
     * then drag), a hand that moves onto ANOTHER PC display's screen moves the Windows cursor onto that
     * display, button still held, so Windows carries the dragged window, file or selection across.
     */
    private fun crossMonitorDrag(touching: Touching, ray: Ray, nowMs: Long) {
        val src = (touching.target as? Target.ScreenPart)?.entity ?: return
        val pc = src.content as? PcScreenContent ?: return
        if (!pc.isMouseDragging) { pc.crossTarget = null; return }
        var target: Triple<Int, Float, Float>? = null
        for (o in screens) {
            if (o === src || o.state.minimized) continue
            val oc = o.content as? PcScreenContent ?: continue
            if (oc.monitor <= 0) continue
            val (part, _) = o.hitTest(ray, nowMs, false) ?: continue
            val hit = (part as? ChromeHit.Content)?.hit ?: continue
            val (u, v) = oc.toWindowsUv(hit.u, hit.v) ?: continue
            target = Triple(oc.monitor, u, v)
            break
        }
        pc.crossTarget = target
    }

    private fun otherHandHovers(h: HandRuntime, p: Panel): Target? {
        val t = hands.getValue(h.hand.other()).hoverTarget ?: return null
        return when (t) {
            is Target.PanelButtonT -> if (t.panel === p) t else null
            is Target.PanelSliderT -> if (t.panel === p) t else null
            is Target.KeyT -> if (p === keyboardPanel) t else null
            else -> null
        }
    }

    /** Where [ray] meets the target's surface (extended beyond its edges), as 0..1 coordinates. */
    private fun touchUv(t: Target, ray: Ray): Pair<Float, Float>? = when (t) {
        is Target.ScreenPart -> {
            val r0 = t.entity.rect
            val plane = WorldRect(r0.center, r0.right, r0.up, 1e3f, 1e3f, r0.curveRadius)
            plane.intersect(ray)?.let { r ->
                (r.localX / (2f * r0.halfWidth) + 0.5f) to (0.5f - r.localY / (2f * r0.halfHeight))
            }
        }
        is Target.PanelSliderT -> t.panel.rect.copy(halfWidth = 1e3f, halfHeight = 1e3f).intersect(ray)?.let { r ->
            (r.localX / t.panel.widthM + 0.5f) to 0.5f
        }
        else -> 0.5f to 0.5f
    }

    private fun touchPoint(t: Target, ray: Ray, nowMs: Long): Vec3? = when (t) {
        is Target.ScreenPart -> t.entity.rect.copy(halfWidth = 1e3f, halfHeight = 1e3f).intersect(ray)?.point
        is Target.HomeTile -> home.centerOf(t)
        else -> findHit(null, ray, nowMs)?.point
    }

    private fun normalOf(t: Target, at: Vec3): Vec3 = when (t) {
        is Target.ScreenPart -> t.entity.rect.normal
        is Target.PanelButtonT -> t.panel.rect.normal
        is Target.PanelSliderT -> t.panel.rect.normal
        is Target.KeyT -> keyboardPanel.rect.normal
        else -> (-at).normalized()
    }

    private fun beginTouch(h: HandRuntime, nowMs: Long) {
        val ray = h.touchRay ?: return
        if (calib.active) {
            val raw = h.rawPinch ?: return
            if (calib.onPinch(raw.first, raw.second, nowMs)) { feedback.click(); ripples += Ripple(ray.at(0.6f), -ray.direction, nowMs, strong = true) }
            return
        }
        // Click where the hand pointed just before the fingers closed (no pinch drift), and still click if
        // the closing hand read as a fist for a frame and lost the hover (Dylan, 11 Dec: "clicking does not
        // work properly").
        val pre = h.aim.pick(nowMs)
        h.aim.clear()
        var t = pre?.target ?: h.hoverTarget
        if (t == null) {
            // Half of giant mode's two-hand spread (GM1).
            if (!home.open) airPinch += h.hand
            return
        }
        val aimRay = pre?.ray ?: ray
        val (u, v) = touchUv(t, aimRay) ?: (0.5f to 0.5f)
        // A pinch on the grab bar or a corner handle just outside the picture is meant for the picture (8 of
        // Dylan's 21 screen pinches on 12 Dec landed there, mostly on video controls at the bottom edge):
        // click the nearest point of the picture. Moving and resizing those use a fist, not a pinch.
        val tp = t
        if (tp is Target.ScreenPart && (tp.part is ChromeHit.Handle || tp.part is ChromeHit.Corner) &&
            u in -0.06f..1.06f && v in -0.10f..1.10f) {
            val hit = when (val pt = tp.part) { is ChromeHit.Handle -> pt.hit; is ChromeHit.Corner -> pt.hit; else -> null }
            if (hit != null) t = Target.ScreenPart(tp.entity, ChromeHit.Content(hit))
        }
        val picked = t
        if (picked is Target.Miniature) {
            val mid = picked.id
            val states = screens.map { it.state }
            val hitT = tabletop.hit(aimRay, states)?.takeIf { it.first == mid }?.second ?: tabletop.hit(ray, states)?.second
            if (hitT != null) {
                tabletop.beginDrag(mid, aimRay, hitT, states)
                screens.firstOrNull { it.id == mid }?.let { focus(it) }
                feedback.grab()
                Log.i(TAG, "Tabletop: drag screen $mid")
            }
        } else if (picked == Target.CameraBody) {
            val hitT = cameraHitT(aimRay) ?: cameraHitT(ray) ?: tpCam.position.distanceTo(aimRay.origin)
            cameraDrag = hitT to (tpCam.position - aimRay.at(hitT))
            feedback.grab()
            Log.i(TAG, "Camera: drag")
        }
        val point = touchPoint(t, aimRay, nowMs) ?: aimRay.at(1f)
        Log.i(TAG, "Pinch: ${t.javaClass.simpleName} at %.3f,%.3f (aim from %d ms before)".format(u, v, pre?.let { nowMs - it.timeMs } ?: 0L))
        val touching = Touching(t, u.coerceIn(0f, 1f), v.coerceIn(0f, 1f), point)
        h.touching = touching
        ripples += Ripple(point, normalOf(t, point), nowMs, strong = false)
        val ev = h.touch.press(TouchPoint(touching.u, touching.v), headRelative((h.steadyRay ?: ray).direction), nowMs)
        dispatchTouch(h, touching, ev, nowMs)
    }

    /**
     * The hand's direction as seen from the head (camera), for telling a click from a drag. With goggles on
     * the head always moves a little, and in world terms that moved every pinch past the drag slop, so a
     * click became a scroll. A headset judges a pinch-drag by the hand's own movement, as this does.
     */
    private fun headRelative(dir: Vec3): Vec3 = headQ.conjugate().rotate(dir)

    private fun endTouch(h: HandRuntime, nowMs: Long, cancelled: Boolean) {
        val touching = h.touching ?: return
        h.touching = null
        when (touching.target) {
            is Target.Miniature -> tabletop.endDrag()?.let { id ->
                feedback.release()
                screens.firstOrNull { it.id == id }?.let { e ->
                    applyResolutionAfterResize(e)
                    if (e.state.pinned) roomPins.moved(arCamera, positionFusion, e)
                }
                layoutDirty = true
            }
            is Target.HomeTile, Target.HomeWall -> home.release(h.hand, nowMs, lost = !h.present)
            Target.CameraBody -> { cameraDrag = null; feedback.release(); Log.i(TAG, "Camera placed at ${tpCam.position}") }
            else -> Unit
        }
        val ray = h.touchRay
        val wasDragging = h.touch.state == PinchTouch.State.DRAGGING
        // UI controls fire like real buttons: on release, unless the finger was dragged off.
        val stillOver = ray != null && findHit(h, ray, nowMs)?.target == touching.target
        val ev = if (cancelled) h.touch.cancel() else h.touch.release(TouchPoint(touching.u, touching.v), nowMs)
        if (ev != null) dispatchTouch(h, touching, ev, nowMs, released = !cancelled, uiFires = !cancelled && (!wasDragging || stillOver))
        if (hands.values.none { it.touching != null }) panels.forEach { it.pressed = null }
    }

    /**
     * Pinch events to whatever was touched. Content gets real touch semantics (click / long press /
     * drag); UI controls press on pinch and act on release.
     */
    private fun dispatchTouch(h: HandRuntime, t: Touching, ev: TouchEvent, nowMs: Long, released: Boolean = false, uiFires: Boolean = false) {
        when (val tg = t.target) {
            // Home's tiles open when the pinch ends or is held a moment, not at once: the same pinch may be a flick.
            is Target.HomeTile, Target.HomeWall -> if (ev is TouchEvent.Down) (h.steadyRay ?: h.touchRay)?.let { home.press(h.hand, tg, it, nowMs) }
            // Dock and panel buttons act as soon as the pinch closes. Acting on release
            // lost presses (16 Dec, "the Environment button does nothing"): Dylan holds a pinch for a second or
            // more, the hand drifts and opening the fingers moves the aim off a small dock button, or reads as a
            // fist for a frame, and the release was then thrown away.
            is Target.PanelButtonT -> if (ev is TouchEvent.Down) {
                tg.panel.pressed = tg.id
                feedback.click()
                Log.i(TAG, "Panel button: ${tg.panel.javaClass.simpleName} ${tg.id}")
                onPanelButton(tg.panel, tg.id, nowMs)
            }
            is Target.KeyT -> when {
                ev is TouchEvent.Down -> { keyboardPanel.pressed = KeyboardPanel.keyId(tg.key.row, tg.key.x); feedback.touch() }
                released && uiFires -> { feedback.click(); onKeyboardKey(tg.key, nowMs) }
            }
            is Target.PanelSliderT -> if (tg.panel === home.panel) {
                if (ev is TouchEvent.Down) tg.panel.pressed = tg.slider.id
                home.onSlider(tg.slider.id, tg.slider.valueAt(t.u),
                    done = !(ev is TouchEvent.Down || ev is TouchEvent.DragStart || ev is TouchEvent.DragMove || ev is TouchEvent.LongPress))
            } else when (ev) {
                is TouchEvent.Down -> { tg.panel.pressed = tg.slider.id; setSlider(tg.slider.id, tg.slider.valueAt(t.u), persist = false) }
                is TouchEvent.DragStart, is TouchEvent.DragMove, is TouchEvent.LongPress -> setSlider(tg.slider.id, tg.slider.valueAt(t.u), persist = false)
                else -> setSlider(tg.slider.id, quick.values[tg.slider.id] ?: tg.slider.valueAt(t.u), persist = true)
            }
            is Target.ScreenPart -> {
                val e = tg.entity
                when (val part = tg.part) {
                    is ChromeHit.Content -> {
                        focus(e)
                        if (ev !is TouchEvent.DragMove) Log.i(TAG, "Touch ${e.state.kind} ${e.id}: ${ev.javaClass.simpleName}")
                        e.content.touch(ev)
                        val pc = e.content as? com.deskvr.content.PcScreenContent
                        if (ev is TouchEvent.Down && pc != null && pc.controlOff && nowMs - lastControlHintMs > 8000) {
                            lastControlHintMs = nowMs
                            showMessage("Clicking is off on the PC: in the DeskVR window there, tick \"Allow mouse and keyboard control\".", nowMs)
                        }
                        when (ev) {
                            is TouchEvent.Down -> feedback.touch()
                            is TouchEvent.Click -> { feedback.click(); ripples += Ripple(t.point, e.rect.normal, nowMs, strong = true) }
                            is TouchEvent.LongPress -> feedback.click()
                            else -> Unit
                        }
                    }
                    // Cinema (and the title bar) act as the pinch closes, like the dock buttons (DECISIONS 122).
                    is ChromeHit.TopButton -> if (part.id == "cinema" || part.id == "title") {
                        if (ev is TouchEvent.Down) { feedback.click(); onScreenButton(e, part.id, nowMs) }
                    } else if (released && uiFires) { feedback.click(); onScreenButton(e, part.id, nowMs) }
                    is ChromeHit.Handle, is ChromeHit.Corner -> if (ev is TouchEvent.Down && nowMs - lastGrabHintMs > 6000) {
                        lastGrabHintMs = nowMs
                        showMessage("Make a fist over the window to move it (or on a corner to resize).", nowMs, icon = "move")
                    }
                }
            }
            is Target.PanelBackground, is Target.Miniature, Target.CameraBody -> Unit
        }
    }

    private var lastControlHintMs = 0L

    private fun applyResolutionAfterResize(e: ScreenEntity) {
        val res = ContentSizing.onResize(settings.resizeMode, e.state.size, e.state.resolution, settings.contentResolutionScale)
        e.state = e.state.copy(resolution = res)
        e.content.setResolution(res)
        layoutDirty = true
    }

    // ------------------------------------------------------------------ keyboard-and-mouse mode

    private val gazeFocus = GazeFocus()
    /** Where the centre of view meets a screen or panel (keyboard-and-mouse mode), for the gaze ring. */
    private var gazePoint: Vec3? = null

    private fun gazeRay() = Ray(headPos, headQ.forward())

    /** Hand tracking off: the screen you look at becomes active, and the PC's mouse pointer can follow it. */
    private fun updateGaze(nowMs: Long) {
        val hit = findHit(null, gazeRay(), nowMs)
        gazePoint = hit?.point
        val sp = hit?.target as? Target.ScreenPart
        sp?.entity?.lastHoverMs = nowMs // the looked-at screen shows its controls
        val id = gazeFocus.update(sp?.entity?.id, nowMs) ?: return
        val e = screens.firstOrNull { it.id == id } ?: return
        focus(e)
        val mon = (e.content as? PcScreenContent)?.monitor ?: 0
        if (settings.mouseFollowsGaze && mon > 0 && pcApi.configured) {
            Thread { try { pcApi.pointerTo(mon) } catch (ex: Exception) { Log.w(TAG, "pointer to display $mon: ${ex.message}") } }.start()
        }
    }

    /** "Select" from the PC keyboard: acts on whatever is at the centre of view. */
    private fun gazeSelect(nowMs: Long) {
        val ray = gazeRay()
        val hit = findHit(null, ray, nowMs) ?: return
        when (val t = hit.target) {
            is Target.PanelButtonT -> { feedback.click(); onPanelButton(t.panel, t.id, nowMs) }
            is Target.KeyT -> { feedback.click(); onKeyboardKey(t.key, nowMs) }
            is Target.HomeTile -> home.activate(t, nowMs)
            is Target.ScreenPart -> when (val part = t.part) {
                is ChromeHit.TopButton -> { feedback.click(); onScreenButton(t.entity, part.id, nowMs) }
                else -> { feedback.click(); focus(t.entity) }
            }
            else -> Unit
        }
    }

    /** The screen a keyboard shortcut acts on: the one you look at, else the active one. */
    private fun commandTarget(nowMs: Long): ScreenEntity? =
        (findHit(null, gazeRay(), nowMs)?.target as? Target.ScreenPart)?.entity ?: screens.firstOrNull { it.id == focusedId }

    /** A shortcut pressed on the PC keyboard (Ctrl+Alt+Shift + key; see deskvr_headset.py). Works with hands on or off. */
    fun onHeadsetCommand(wire: String) = post {
        val nowMs = SystemClock.uptimeMillis()
        // The Jarvis plugin door: another program on the PC sent Jarvis a line (GET /jarvis?text=...).
        if (wire.startsWith(JARVIS_PREFIX)) {
            val text = wire.removePrefix(JARVIS_PREFIX).trim().take(300)
            if (text.isNotEmpty()) jarvis.typed(text)
            return@post
        }
        val cmd = HeadsetCommand.of(wire) ?: return@post
        when (cmd) {
            HeadsetCommand.TOGGLE_HANDS -> {
                val on = !settings.handTrackingEnabled
                updateSettings(settings.copy(handTrackingEnabled = on), persist = true)
                applyEffectiveSettings()
                showMessage(if (on) "Hand tracking on" else "Hand tracking off: use the PC's keyboard and mouse", nowMs)
            }
            HeadsetCommand.TOGGLE_GHOST -> {
                val show = settings.handLook == HandLook.OFF
                // Showing again brings back the look you had (Animated, Real...), not always the default.
                if (!show) lookBeforeHiding = settings.handLook
                updateSettings(settings.copy(handLook = if (show) lookBeforeHiding else HandLook.OFF), persist = true)
                showMessage(if (show) "Hands shown" else "Hands hidden (hands still work)", nowMs)
            }
            HeadsetCommand.RECENTER -> recenter(nowMs)
            HeadsetCommand.MENU -> toggleHome(nowMs)
            HeadsetCommand.SELECT -> gazeSelect(nowMs)
            else -> {
                val e = commandTarget(nowMs) ?: return@post
                val next = ScreenNudge.apply(e.state, cmd) ?: return@post
                val sizeChanged = next.size != e.state.size
                e.state = next
                focus(e)
                if (sizeChanged) applyResolutionAfterResize(e) else layoutDirty = true
            }
        }
    }

    /** Each start gets a new number; a poller whose number is no longer current stops (one may still be inside a 20 s poll). */
    private val eventsGeneration = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile private var eventsRunning = false

    /** Listens for PC keyboard shortcuts while the headset is running (a long poll, so it works over USB too). */
    fun startEventPolling() {
        startJarvis()
        mirror.resume()
        if (eventsRunning) return
        eventsRunning = true
        val gen = eventsGeneration.incrementAndGet()
        Thread({
            var seq = -1L
            while (eventsRunning && gen == eventsGeneration.get()) {
                if (!pcApi.configured) { Thread.sleep(3000); continue }
                try {
                    val (latest, cmds) = pcApi.pollEvents(seq)
                    // latest < seq: the PC app restarted and numbers from 0 again. Starting over from its
                    // number keeps shortcuts working (they used to stop until the headset app restarted).
                    if (gen != eventsGeneration.get()) break // paused (and maybe resumed) while waiting: the new poller takes over
                    if (seq >= 0 && latest >= seq) cmds.forEach { onHeadsetCommand(it) }
                    seq = latest
                } catch (e: Exception) {
                    // PC asleep, app closed, cable out: wait and ask again (an older PC app has no /events).
                    try { Thread.sleep(3000) } catch (_: InterruptedException) { }
                }
            }
        }, "deskvr-pc-events").apply { isDaemon = true }.start()
    }

    fun stopEventPolling() {
        eventsRunning = false; eventsGeneration.incrementAndGet(); mirror.pause()
        // Right away, not on the GL thread (it may already be paused): the microphone is never kept in the background.
        jarvis.stopForBackground()
        // The GL thread is paused by now, so its list can be read here.
        for (e in screens) (e.content as? MediaContent)?.pauseForBackground()
    }

    /** Control port of the PC app (hand tracking and input), as the PC reported it. */
    fun pcControlPort(): Int = pcInfo?.controlPort ?: knownControlPort()

    /** Before /info answers: the port the PC last reported, not a guess (port + 1 was wrong once the PC moved ports). */
    private fun knownControlPort(): Int = settings.pcControlPort.takeIf { it > 0 } ?: (settings.pcPort + 1)

    /**
     * Browser, Claude and YouTube open in the PC's own browser, on a PC screen in the headset, so the
     * PC does the work (and its network is used). The screen you are using is chosen; with none open,
     * the first shared display is opened.
     */
    private fun openWebOnPc(label: String, url: String, nowMs: Long, programName: String? = null, onPhone: () -> Unit) =
        onPcScreen(label, nowMs, offline = { why ->
            showMessage("Couldn't reach the PC ($why). Opening $label on the phone instead.", SystemClock.uptimeMillis())
            onPhone()
        }) { mon ->
            // "Jarvis, open <name>": a program on the PC by that name wins over its website (Dylan, 20 Dec), then the
            // phone's own app of that name, unless it is a website DeskVR knows.
            val launched = programName?.let { n -> try { pcApi.launchOnPc(n, mon) } catch (e: Exception) { Log.w(TAG, "launch $n: ${e.message}"); null } }
            val app = if (launched == null && programName != null && OpenTargets.site(programName) == null && DexBridge.service != null) phoneAppNamed(programName) else null
            when {
                launched != null -> launched
                app != null -> { post { openDexApp(app, ownWindow = true, SystemClock.uptimeMillis()) }; "Opening ${app.label} from your phone" }
                else -> pcApi.openOnPc(url, mon)
            }
        }

    /** Reading every app's name takes a moment: never on the GL thread. */
    private fun phoneAppNamed(name: String): DexApp? = try {
        DexApps.load(context).let { all -> AppNameMatch.best(name, all.map { it.label }).takeIf { it >= 0 }?.let { all[it] } }
    } catch (e: Exception) { null }

    /**
     * Opens something on the PC, on one of its screens in the headset: picks the screen, brings it up if none is
     * open, says where it is, and runs [work] with the display's number off the GL thread. [offline]: no answer.
     */
    private fun onPcScreen(label: String, nowMs: Long, offline: (String) -> Unit, work: (Int) -> String) {
        // If PC screens are open but none is showing a picture yet (stream still connecting or the PC app
        // stopped), opening the page on the PC would look like nothing happened. Open it here instead.
        // (It used to open on the phone while the PC screens were still connecting: those phone pages are
        // signed out, so 16 Dec Dylan saw Claude and YouTube signed out. Only an unreachable PC opens it here now.)
        Log.i(TAG, "Opening $label on the PC")
        showMessage("Opening $label on the PC…", nowMs, icon = "pcLink")
        refreshPcInfo { info, err ->
            val now = SystemClock.uptimeMillis()
            if (info == null) { offline(err ?: "no answer"); return@refreshPcInfo }
            // Apps open on a VIRTUAL display (one of the headset's own monitors), never on the laptop's
            // own screen: the focused screen if it shows one, else the first open one, else the first there is.
            val virtualMons = info.monitors.filter { it.virtual }.map { it.index }.toSet()
            fun monOf(e: ScreenEntity) = (e.content as? PcScreenContent)?.monitor ?: 0
            val current = screens.firstOrNull { it.id == focusedId && monOf(it) in virtualMons }
                ?: screens.firstOrNull { monOf(it) in virtualMons }
                ?: if (virtualMons.isEmpty()) screens.firstOrNull { it.id == focusedId && monOf(it) > 0 } ?: screens.firstOrNull { monOf(it) > 0 } else null
            var mon = current?.let { monOf(it) } ?: 0
            if (mon <= 0) {
                val m = info.monitors.firstOrNull { it.virtual } ?: info.monitors.firstOrNull()
                if (m == null) { showMessage("The PC shares no display. Tick one in the DeskVR window on the PC.", now); return@refreshPcInfo }
                mon = m.index
                openPcSource(info, m.sourceId)
            }
            val target = screens.firstOrNull { (it.content as? PcScreenContent)?.monitor == mon }
            target?.let { focus(it) }
            // Say where it is when that screen isn't in front of you (Dylan's YouTube opened on a screen
            // out of view, so it looked as if nothing had opened).
            val where = target?.takeIf { !it.inView || it.state.minimized }?.let { e ->
                if (e.state.minimized) " (that screen is minimized)" else {
                    val d = PositionFusion.wrap(e.state.pose.yaw - headYaw)
                    if (kotlin.math.abs(d) > 2.4f) " (behind you)" else if (d > 0) " (to your left)" else " (to your right)"
                }
            } ?: ""
            pcBackground("Opening $label on PC display $mon$where…", now) { work(mon) + where }
        }
    }

    // ------------------------------------------------------------------ actions

    private fun focus(e: ScreenEntity) {
        if (focusedId != e.id) {
            screens.firstOrNull { it.id == focusedId }?.let { if (it.addressEditing) { it.addressEditing = false } }
            focusedId = e.id
            gazeFocus.sync(e.id)
            // Keyboard focus on the PC follows: a keyboard plugged into the PC types into this display.
            (e.content as? PcScreenContent)?.focusOnPc()
        }
    }

    /** Opens a screen or website the way Home does. */
    private fun openItem(item: MenuItem, nowMs: Long) {
        val kind = item.kind
        when (kind) {
            null -> recenter(nowMs)
            ScreenKind.JARVIS -> openJarvisScreen(nowMs)
            ScreenKind.DEX_DESKTOP -> openDexApps(nowMs)
            ScreenKind.PHONE -> openPhoneScreen(nowMs)
            ScreenKind.PC_MONITOR -> spawnPcScreen(nowMs)
            else -> if (settings.appsOnPc && pcApi.configured) openWebOnPc(item.label, item.url, nowMs) { openWebOnPhone(item) } else openWebOnPhone(item)
        }
    }

    /** A website without the PC: the phone's own app for it when that can open (Disney+ only plays there), else a web screen. */
    private fun openWebOnPhone(item: MenuItem) {
        val app = if (item.androidPackage.isEmpty() || DexBridge.service == null) null
            // Only this one app is looked up: loading the whole app list here stalled the headset view.
            else try { DexApps.launcherFor(context, item.androidPackage, item.label) } catch (e: Exception) { null }
        if (app != null) openDexApp(app, ownWindow = true, SystemClock.uptimeMillis())
        else spawnScreen(item.kind ?: ScreenKind.BROWSER, item.url)
    }

    // ------------------------------------------------------------------ Home (OS1-OS7)

    private fun homeActions(): HomeActions = object : HomeActions {
        override val settings: DeskVrSettings get() = this@VrScene.settings
        override fun headPos() = this@VrScene.headPos
        override fun headYaw() = this@VrScene.headYaw
        override fun openScreens(): List<ScreenEntity> = screens
        override fun titleOf(e: ScreenEntity) = if (e.state.kind == ScreenKind.JARVIS) "Jarvis" else nameOf(e)

        override fun openApp(app: LibraryApp, nowMs: Long) {
            when (app.origin) {
                // Capitals are kinds of screen, small letters the dock's buttons.
                AppOrigin.DESKVR -> ScreenKind.entries.firstOrNull { it.name == app.target }
                    ?.let { openItem(MenuItem(app.label, it, "", app.icon), nowMs) } ?: onPanelButton(dock, app.target, nowMs)
                AppOrigin.WEB -> {
                    val known = MenuConfig.DEFAULT_ITEMS.firstOrNull { it.url == app.target }
                    openItem(known ?: MenuItem(app.label, ScreenKind.BROWSER, app.target, app.icon, app.phonePackage), nowMs)
                }
                AppOrigin.PHONE -> openPhoneApp(DexApp(app.label, app.target), nowMs)
                AppOrigin.PC -> onPcScreen(app.label, nowMs, offline = { showMessage("Couldn't reach the PC: $it", SystemClock.uptimeMillis(), icon = "alert") }) { mon ->
                    pcApi.launchById(app.target, mon)
                }
            }
        }

        override fun openPhoneApp(app: DexApp, nowMs: Long) {
            if (DexBridge.service != null) { openDexApp(app, ownWindow = true, nowMs); return }
            // Asking whether the helper is set up can take a moment.
            Thread {
                val ready = DexBridge.setupState(context) == com.deskvr.core.dex.DexSetupState.READY
                post {
                    val now = SystemClock.uptimeMillis()
                    if (ready) openDexApp(app, ownWindow = true, now)
                    else showMessage("Phone apps need Shizuku running. Start it on the phone: DeskVR's settings page, under Phone apps, shows how.", now, icon = "alert")
                }
            }.start()
        }

        override fun openMedia(item: FileItem, folder: List<FileItem>, nowMs: Long) {
            val source = Files.mediaSource(item) ?: return
            nextAlbum = Files.album(folder, item).first
            spawnScreen(ScreenKind.MEDIA, "", source = source)
            nextAlbum = emptyList()
        }

        override fun openPcFile(item: FileItem, nowMs: Long) =
            onPcScreen(item.name, nowMs, offline = { showMessage("Couldn't reach the PC: $it", SystemClock.uptimeMillis(), icon = "alert") }) { mon -> pcApi.homeOpenFile(item.path, mon) }

        override fun showScreen(e: ScreenEntity) {
            if (e.state.minimized) e.state = e.state.copy(minimized = false)
            // One that is out of view comes to you: you picked it to look at it.
            val d = PositionFusion.wrap(e.state.pose.yaw - this@VrScene.headYaw)
            if (kotlin.math.abs(d) > 0.6f && !e.state.pinned) movePose(e, LayoutEngine.spawnPose(this@VrScene.headYaw, headPitch, settings.defaultDistanceM))
            focus(e)
            layoutDirty = true
        }

        override fun closeScreen(e: ScreenEntity) = this@VrScene.closeScreen(e)

        override fun changeSettings(s: DeskVrSettings, section: SettingsSection, done: Boolean) {
            if (settings.handTrackingEnabled && !s.handTrackingEnabled) {
                // Without hands, only a keyboard can bring them back.
                showMessage("Your hands will stop working in VR. To turn them back on you need the PC's keyboard (Ctrl + Alt + Shift + H) or the phone's settings page.",
                    SystemClock.uptimeMillis(), actionLabel = "Turn hands off") { updateSettings(s, persist = true); applyEffectiveSettings() }
                return
            }
            updateSettings(s, persist = done)
            if (!done) return
            applyEffectiveSettings()
            syncSliders()
            if (section == SettingsSection.JARVIS) startJarvis()
            if (section == SettingsSection.PC) home.data.pollSoon()
        }

        override fun settingsAction(id: String, nowMs: Long) {
            when (id) {
                "lens" -> { home.close(); syncSliders(); if (!quick.visible) togglePopover(quick); setLensCheck(true, nowMs) }
                "calibrate" -> { home.close(); startCalibration() }
                "phone" -> { saveLayoutNow(); host.openSettings() }
                "reset" -> showMessage("Every setting goes back to how DeskVR came. Pairing, favorites and scenes stay.", nowMs, actionLabel = "Reset settings") {
                    updateSettings(SettingsCatalog.reset(settings), persist = true)
                    applyEffectiveSettings(); syncSliders(); startJarvis()
                }
            }
        }

        override fun showKeyboard(show: Boolean) { homeKeyboard = show; this@VrScene.showKeyboard(show) }
        override fun message(text: String, icon: String?) = showMessage(text, SystemClock.uptimeMillis(), icon = icon)

        override fun homeOpened() {
            for (p in listOf(quick, layoutsPanel, environmentsPanel, pcPicker, dexApps)) p.visible = false
            if (keyboardPanel.visible) this@VrScene.showKeyboard(false)
            if (tabletop.open) closeTabletop(commit = true, nowMs = SystemClock.uptimeMillis())
            if (step.active) step.close()
            for (hand in Hand.entries) if (grabs.held(hand) != null) grabs.machine(hand).cancel()
            airPinch.clear()
        }

        override fun homeClosed() { if (homeKeyboard) { homeKeyboard = false; this@VrScene.showKeyboard(false) } }
    }
    private var homeKeyboard = false

    /** Puts the PC's screens away until it answers. */
    private fun parkPcScreens() {
        val pcs = screens.filter { it.state.kind == ScreenKind.PC_MONITOR }
        if (pcs.isEmpty()) return
        parkedPc = pcs.map { it.state }
        pcs.forEach { closeScreen(it) }
        Log.i(TAG, "PC screens put away: ${parkedPc.size}")
    }

    private fun unparkPcScreens() {
        if (parkedPc.isEmpty()) return
        val back = parkedPc
        parkedPc = emptyList()
        val open = openPcSources()
        for (st in back) if (PcInfo.normalizeSource(st.source) !in open) addEntity(st.copy(id = nextId++), animate = true)
        if (focusedId == null) focusedId = screens.lastOrNull()?.id
        layoutDirty = true
        showMessage("Your PC is back, and so are its screens.", SystemClock.uptimeMillis(), icon = "pcLink")
    }

    private fun defaultSize(): ScreenSize =
        ScreenSize.fromDiagonal(settings.defaultDiagonalIn, settings.defaultAspect.ratio ?: (16f / 9f))

    private fun spawnScreen(kind: ScreenKind, url: String, size: ScreenSize = defaultSize(), source: String = url, announce: Boolean = true): ScreenEntity? {
        val nowMs = SystemClock.uptimeMillis()
        if (!ScreenLimits.canAdd(screens.map { it.state }, kind)) {
            showMessage(when (kind) {
                ScreenKind.PC_MONITOR -> "That's the most PC screens at once."
                ScreenKind.MEDIA -> "You already have ${ScreenLimits.MAX_MEDIA_SCREENS} photos or videos open. Close one to open another."
                else -> ScreenLimits.CAP_MESSAGE
            }, nowMs)
            return null
        }
        val pose = LayoutEngine.spawnPose(headYaw, headPitch, settings.defaultDistanceM)
        val state = ScreenState(nextId++, kind, pose, size, false, ContentSizing.forSize(size, settings.contentResolutionScale), source)
        val e = addEntity(state, animate = true)
        focus(e)
        layoutDirty = true
        if (announce) Log.i(TAG, "Spawned ${kind.name} screen ${state.id}")
        return e
    }

    private fun addEntity(state: ScreenState, animate: Boolean): ScreenEntity {
        val content = createContent(state)
        val e = ScreenEntity(state, content, if (animate) SystemClock.uptimeMillis() else 0L)
        content.initGl(draw, state.resolution)
        screens += e
        return e
    }

    private fun createContent(s: ScreenState): ScreenContent = when (s.kind) {
        ScreenKind.BROWSER, ScreenKind.CLAUDE, ScreenKind.YOUTUBE -> {
            // Disney+ and Instagram are browser screens too: name them by their page, not "Browser".
            val item = MenuConfig.DEFAULT_ITEMS.firstOrNull { it.kind == s.kind && it.url.isNotEmpty() && it.url == s.source }
                ?: MenuConfig.DEFAULT_ITEMS.firstOrNull { it.kind == s.kind }
            GeckoContent(context, s.source.ifBlank { item?.url ?: "https://www.google.com/" }, item?.label ?: "Web")
        }
        ScreenKind.PC_MONITOR -> {
            val info = pcInfo
            val src = PcInfo.normalizeSource(s.source)
            PcScreenContent(pcApi, src, settings.pcFps, settings.pcBitrateKbps, settings.pcVideo,
                info?.controlEnabled ?: false, info?.controlPort ?: knownControlPort(),
                info?.titleOf(src) ?: PcInfo(emptyList(), false, 0).titleOf(src))
        }
        ScreenKind.TEST_PATTERN -> TestPatternContent()
        ScreenKind.JARVIS -> JarvisContent(jarvis)
        ScreenKind.DEX_DESKTOP, ScreenKind.DEX_APP -> {
            val desktop = s.kind == ScreenKind.DEX_DESKTOP
            val comp = Dex.componentOf(s.source)
            val spec = if (desktop) DexDisplaySpec.desktop(settings.dexDesktop) else DexDisplaySpec.appWindow(settings.dexDesktop)
            val label = comp?.let { c -> dexAppList.firstOrNull { it.component == c }?.label ?: c.substringBefore('/').substringAfterLast('.') } ?: "Phone desktop"
            DexDisplayContent(context, s.id, spec, desktop, comp, label, { msg -> notice(msg) })
        }
        ScreenKind.MEDIA -> MediaContent(context, s.source, nextAlbum, onAspect = { a -> post { fitToPicture(s.id, a) } })
        ScreenKind.PHONE -> DexDisplayContent(context, s.id, phoneSpec(), desktop = false, component = null, title = "Phone",
            onNotice = { msg -> notice(msg) }, phone = true)
    }

    /** A photo's or video's shape is known: its screen takes that shape, at the same size (diagonal). */
    private fun fitToPicture(id: Int, aspect: Float) {
        val e = screens.firstOrNull { it.id == id } ?: return
        if (kotlin.math.abs(aspect / e.state.size.aspect - 1f) < 0.01f) return
        e.state = e.state.copy(size = ScreenSize.clamp(ScreenSize.fromDiagonal(e.state.size.diagonalIn, aspect), lockAspect = true))
        applyResolutionAfterResize(e)
    }

    /** Opens the PC picker: Add all monitors, desk layout preset, and one tile per monitor / window. */
    private fun spawnPcScreen(nowMs: Long) {
        if (!pcApi.configured) { showMessage("Pair with your PC in Settings first.", nowMs); return }
        showMessage("Asking the PC what it can show…", nowMs, icon = "pcLink")
        refreshPcInfo { info, error ->
            val now = SystemClock.uptimeMillis()
            if (info == null) { showMessage(error ?: "Couldn't reach the PC", now); return@refreshPcInfo }
            fillPcPicker(info)
            if (!pcPicker.visible) togglePopover(pcPicker)
        }
    }

    // ------------------------------------------------------------------ the phone's apps

    private fun dexDesktop(): ScreenEntity? = screens.firstOrNull { it.state.kind == ScreenKind.DEX_DESKTOP }

    /** The phone desktop screen: 16:9, at the default size and distance, straight ahead. */
    private fun spawnDexDesktop(announce: Boolean = true): ScreenEntity? {
        dexDesktop()?.let { e -> if (e.state.minimized) e.state = e.state.copy(minimized = false); focus(e); return e }
        val size = ScreenSize.fromDiagonal(settings.defaultDiagonalIn, DexDisplaySpec.desktop(settings.dexDesktop).aspect)
        return spawnScreen(ScreenKind.DEX_DESKTOP, "", size, Dex.DESKTOP_SOURCE, announce)
    }

    // ------------------------------------------------------------------ the phone screen

    private fun phoneScreen(): ScreenEntity? = screens.firstOrNull { it.state.kind == ScreenKind.PHONE }

    /** The phone's own screen shape and density, upright (see [DexDisplaySpec.phone]). */
    private fun phoneSpec(): DexDisplaySpec {
        val m = android.util.DisplayMetrics()
        return try {
            val wm = context.getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val b = wm.maximumWindowMetrics.bounds
                DexDisplaySpec.phone(b.width(), b.height(), context.resources.configuration.densityDpi)
            } else {
                @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
                DexDisplaySpec.phone(m.widthPixels, m.heightPixels, m.densityDpi)
            }
        } catch (e: Exception) { DexDisplaySpec.PHONE_FALLBACK }
    }

    /**
     * "Phone" in Home (Dylan, 18 Dec: mirror my phone into the headset). The phone IS the headset, so
     * copying its real screen would only show the VR view inside itself: instead the phone gets a second,
     * phone-shaped screen of its own (same shape and density as its real one) with its home screen and its
     * apps, touched with a pinch like any screen. Already open: brings it forward.
     */
    private fun openPhoneScreen(nowMs: Long) {
        phoneScreen()?.let { e -> if (e.state.minimized) e.state = e.state.copy(minimized = false); focus(e); return }
        if (!ScreenLimits.canAdd(screens.map { it.state }, ScreenKind.PHONE)) {
            showMessage("The phone can show ${Dex.MAX_DISPLAYS} of its own screens at once. Close a phone window first.", nowMs, icon = "alert"); return
        }
        val size = ScreenSize.fromDiagonal(PHONE_DIAGONAL_IN, phoneSpec().aspect)
        spawnScreen(ScreenKind.PHONE, "", size, Dex.PHONE_SOURCE) ?: return
        showMessage("Opening your phone screen…", nowMs, icon = "phone")
        // Its app list opens with it: on phones whose home screen app won't run on a second screen the
        // screen starts empty, and this is how apps get onto it.
        openDexApps(nowMs, forPhone = true)
    }

    /**
     * "Phone desktop" in Home: makes sure the desktop is there, then shows the phone's apps.
     * [forPhone]: the phone screen's apps button; apps open full screen on the phone screen instead.
     */
    private fun openDexApps(nowMs: Long, forPhone: Boolean = false) {
        if (forPhone && phoneScreen() == null) return
        if (!forPhone) spawnDexDesktop()
        if (dexApps.visible && dexApps.forPhone == forPhone) { togglePopover(dexApps); return }
        dexApps.visible = false // showing the other list: switch it over rather than close it
        dexApps.forPhone = forPhone
        dexApps.message = "Loading your apps…"
        togglePopover(dexApps)
        Thread({
            val list = try { DexAppCatalog.order(DexApps.load(context), settings.dexRecents, context.packageName) } catch (e: Exception) { emptyList() }
            post {
                dexAppList = list
                if (dexApps.page >= DexAppCatalog.pageCount(list.size)) dexApps.page = 0
                fillDexApps()
                // Say plainly when Android apps can't open yet (helper not set up): the web screens still work.
                val ready = DexBridge.service != null || DexBridge.setupState(context) == com.deskvr.core.dex.DexSetupState.READY
                dexApps.message = when {
                    list.isEmpty() -> "No apps found."
                    !ready -> "Android apps need Shizuku running (see Phone apps on DeskVR's settings page on the phone)."
                    dexApps.forPhone -> "Pinch an app to open it on your phone screen. Use its Back and Home buttons like a phone."
                    else -> "Pinch an app. Back: the arrow on its screen. Type with a Bluetooth keyboard or the Keyboard button."
                }
            }
        }, "deskvr-dex-apps").apply { isDaemon = true }.start()
    }

    private fun fillDexApps() {
        val list = dexAppList
        dexApps.pages = DexAppCatalog.pageCount(list.size)
        val start = dexApps.page.coerceIn(0, dexApps.pages - 1) * DexAppCatalog.PAGE_SIZE
        dexApps.tiles = DexAppCatalog.page(list, dexApps.page).mapIndexed { i, a -> DexAppTile("dexapp:${start + i}", a.label) }
    }

    /** Opens a phone app on the desktop, or on a new phone display of its own (a floating window). */
    private fun openDexApp(app: DexApp, ownWindow: Boolean, nowMs: Long) {
        updateSettings(settings.copy(dexRecents = DexAppCatalog.touched(settings.dexRecents, app.component)), persist = true)
        if (ownWindow) {
            // Already open in its own window: bring that one forward instead of a second copy.
            screens.firstOrNull { it.state.kind == ScreenKind.DEX_APP && Dex.componentOf(it.state.source) == app.component }?.let {
                if (it.state.minimized) it.state = it.state.copy(minimized = false); focus(it); return
            }
            if (!ScreenLimits.canAdd(screens.map { it.state }, ScreenKind.DEX_APP)) {
                showMessage("That's the most phone windows at once (${Dex.MAX_DISPLAYS} with the desktop). Close one first.", nowMs, icon = "alert"); return
            }
            val size = ScreenSize.fromDiagonal((settings.defaultDiagonalIn * 0.75f).coerceAtLeast(12f), DexDisplaySpec.appWindow(settings.dexDesktop).aspect)
            spawnScreen(ScreenKind.DEX_APP, "", size, Dex.appSource(app.component))
            showMessage("Opening ${app.label} in its own window…", nowMs, icon = "window")
            return
        }
        val desk = spawnDexDesktop() ?: return
        (desk.content as? DexDisplayContent)?.launch(app.component, app.label)
        showMessage("Opening ${app.label} on the desktop…", nowMs, icon = "pc")
    }

    /** An app from the phone screen's app list: full screen on the phone screen, like opening it on the phone. */
    private fun openOnPhoneScreen(app: DexApp, nowMs: Long) {
        val e = phoneScreen() ?: return
        updateSettings(settings.copy(dexRecents = DexAppCatalog.touched(settings.dexRecents, app.component)), persist = true)
        focus(e)
        (e.content as? DexDisplayContent)?.launch(app.component, app.label)
        showMessage("Opening ${app.label} on your phone screen…", nowMs, icon = "phone")
    }

    private fun openPcSources(): Set<String> =
        screens.filter { it.state.kind == ScreenKind.PC_MONITOR }.map { PcInfo.normalizeSource(it.state.source) }.toSet()

    private fun fillPcPicker(info: PcInfo) {
        val open = openPcSources()
        val mons = info.monitors.map {
            PcPickItem("src:${it.sourceId}", "Monitor ${it.index}${if (it.virtual) " (virtual)" else ""}",
                "${it.width} × ${it.height}", "pc", it.sourceId in open)
        }
        val wins = info.windows.map { PcPickItem("src:${it.id}", it.title.take(28), "App window", "window", it.id in open) }
        pcPicker.items = (mons + wins).take(PcPickerPanel.MAX_TILES)
        pcPicker.gridLayout = settings.desktopLayoutPreset == SnapLayout.DESK_GRID_2X3.name
        pcPicker.virtualCount = info.virtualCount
        pcPicker.message = when {
            info.windowsSupported && info.windows.isEmpty() -> "No app windows open on the PC."
            !info.windowsSupported -> "Window sharing needs the new DeskVR-PC app."
            info.monitors.size < 3 -> "Only ${info.monitors.size} display(s): add virtual monitors in the PC app for more."
            else -> if (info.video) "Video: H.264 (sharp, light on Wi-Fi)" else "Video: MJPEG (update the PC app for H.264)"
        }
    }

    private fun openPcSource(info: PcInfo, source: String): ScreenEntity? {
        if (source in openPcSources()) return null
        val size = ScreenSize.fromDiagonal(settings.defaultDiagonalIn, info.aspectOf(source))
        return spawnScreen(ScreenKind.PC_MONITOR, "", size, source)
    }

    /** "Add all monitors": opens every shared monitor and arranges all PC screens with the desk preset. */
    private fun addAllMonitors(nowMs: Long) {
        val info = pcInfo ?: return
        var added = 0
        for (m in info.monitors) {
            if (screens.count { it.state.kind == ScreenKind.PC_MONITOR } >= ScreenLimits.MAX_PC_SCREENS) break
            if (openPcSource(info, m.sourceId) != null) added++
        }
        applyDeskLayout()
        showMessage(if (added > 0) "Added $added monitor(s)" else "All monitors are already open", nowMs, icon = "check")
    }

    /** Arranges PC screens with the remembered desk preset (monitor order first, then windows). */
    private fun applyDeskLayout() = keepPinned { applyDeskLayoutAll() }

    private fun applyDeskLayoutAll() {
        val preset = SnapLayout.entries.firstOrNull { it.name == settings.desktopLayoutPreset } ?: SnapLayout.DESK_ARC
        val pcStates = screens.filter { it.state.kind == ScreenKind.PC_MONITOR }.map { it.state }
            .sortedWith(compareBy<ScreenState>({ !PcInfo.normalizeSource(it.source).startsWith("monitor:") },
                { PcInfo.normalizeSource(it.source).substringAfter(':').toLongOrNull() ?: 0L }))
        val laid = LayoutEngine.desk(pcStates, preset, headYaw, settings.defaultDistanceM)
        for (st in laid) screens.firstOrNull { it.id == st.id }?.let { e ->
            val sizeChanged = e.state.size != st.size
            e.state = st.copy(resolution = e.state.resolution)
            if (sizeChanged) applyResolutionAfterResize(e)
        }
        layoutDirty = true
    }

    /**
     * Performance manager, a few times per second: in-view PC screens stream at full rate and at a
     * resolution matching their apparent size; out-of-view ones slow down, then pause; the total
     * decode load stays under the budget (lower in low-power mode). Suggests low power if frames lag.
     */
    private fun planStreams(nowMs: Long) {
        val pcs = screens.filter { it.state.kind == ScreenKind.PC_MONITOR }
        if (pcs.isEmpty()) return
        val eff = settings.effective()
        if (!decoderProbed) {
            decoderProbed = true
            Thread({ decoder = DecoderCapability.avc() }, "deskvr-decoder-probe").start()
        }
        streamPlanner.budgetPixelsPerSec = when {
            settings.lowPowerMode -> StreamPlanner.LOW_POWER_BUDGET
            settings.streamBudgetMpps > 0f -> (settings.streamBudgetMpps * 1_000_000).toLong()
            else -> StreamPlanner.budgetFromDecoder(decoder?.pixelsPerSec ?: 0L)
        }
        // A decoder without 4K support never gets asked for it.
        streamPlanner.maxHeight = if (decoder?.supports4k == false) 1440 else 2160
        streamPlanner.activeFps = if (settings.lowPowerMode) 20 else 30
        val eyeH = leftEye?.height ?: 1080
        val fovY = Math.toRadians(settings.fovDeg.toDouble()).toFloat()
        val focusedPc = focusedId
        val demands = pcs.map { e ->
            if (e.inView) outOfViewSince.remove(e.id) else outOfViewSince.getOrPut(e.id) { nowMs }
            val since = outOfViewSince[e.id]
            StreamDemand(
                e.id, e.inView,
                StreamPlanner.apparentHeightPx(e.state.size.heightM, e.state.pose.distance, eyeH, fovY),
                e.state.size.widthM / e.state.size.heightM,
                focused = e.id == focusedPc || grabs.isHeld(e.id),
                outOfViewSec = if (since == null) 0f else (nowMs - since) / 1000f,
            )
        }
        for (plan in streamPlanner.plan(demands)) {
            val e = pcs.firstOrNull { it.id == plan.id } ?: continue
            (e.content as? PcScreenContent)?.applyPlan(plan)
        }
        outOfViewSince.keys.retainAll(pcs.map { it.id }.toSet())
        if (lowPowerAdvisor.onFrame(nowMs, frameMsAvg, eff.refreshHz, settings.lowPowerMode) && pcs.size >= 3) {
            showMessage("Lots of screens: turn on Low power in Quick settings for smoother frames.", nowMs, icon = "lowPower")
        }
    }

    /** Runs a PC request off the GL thread and shows its answer (or the PC's reason it refused) as a toast. */
    private fun pcBackground(pending: String, nowMs: Long, work: () -> String) {
        showMessage(pending, nowMs, icon = "pcLink")
        Thread {
            val msg = try { work() } catch (e: Exception) { PcApi.explain(e) }
            post {
                showMessage(msg, SystemClock.uptimeMillis(), icon = "pc")
                refreshPcInfo { info, _ -> if (info != null && pcPicker.visible) fillPcPicker(info) }
            }
        }.start()
    }

    /** Fetches PC info on a background thread; [done] runs on the GL thread. */
    private fun refreshPcInfo(done: ((PcInfo?, String?) -> Unit)?) {
        if (!pcApi.configured) { done?.invoke(null, "Set the PC address in Settings"); return }
        Thread {
            try {
                val info = pcApi.fetchInfo()
                pcInfo = info
                if (parkedPc.isNotEmpty()) post { unparkPcScreens() }
                if (info.controlPort != settings.pcControlPort) post { updateSettings(settings.copy(pcControlPort = info.controlPort), persist = true) }
                if (done != null) post { done(info, null) }
            } catch (e: Exception) {
                if (done != null) post { done(null, e.message ?: "Couldn't reach the PC") }
            }
        }.start()
    }

    private fun closeScreen(e: ScreenEntity) {
        if (wisprScreenId == e.id) { wisprDictating = false; wisprScreenId = null }
        for (h in hands.values) {
            if ((h.touching?.target as? Target.ScreenPart)?.entity === e) { h.touch.cancel(); h.touching = null }
            if ((h.scrolling?.target as? Target.ScreenPart)?.entity === e) { h.twoFinger.cancel(); h.scrolling = null }
        }
        if (grabs.isHeld(e.id)) for (hand in Hand.entries) if (grabs.held(hand) == e.id) grabs.machine(hand).cancel()
        (e.content as? DexDisplayContent)?.close()
        roomPins.forget(e.id)
        if (cinema.shownId == e.id) cinema.reset()
        if (tabletop.draggingId == e.id) tabletop.endDrag()
        sceneMoves.remove(e.id)
        if (autoScrollId == e.id) stopAutoScroll()
        if (voiceScroll?.id == e.id) voiceScroll = null
        e.content.releaseGl(); e.releaseChrome()
        screens.remove(e)
        if (focusedId == e.id) focusedId = screens.lastOrNull()?.id
        layoutDirty = true
    }

    private fun onScreenButton(e: ScreenEntity, id: String, nowMs: Long) {
        focus(e)
        when (id) {
            "cinema", "title" -> toggleCinema(e, nowMs)
            "back" -> e.content.goBack()
            // Phone screen: Android's Home there, and the phone's app list aimed at it.
            "home" -> (e.content as? DexDisplayContent)?.goHome()
            "apps" -> openDexApps(nowMs, forPhone = true)
            "reload" -> e.content.reload()
            "address" -> {
                e.addressEditing = true
                e.addressBuffer = ""
                showKeyboard(true)
            }
            "rotate" -> { e.state = e.state.copy(size = ScreenSize.clamp(e.state.size.rotated(), lockAspect = true)); applyResolutionAfterResize(e) }
            "size" -> { e.state = e.state.copy(size = SizePresets.next(e.state.size)); applyResolutionAfterResize(e) }
            "curve" -> { e.state = e.state.copy(curved = !e.state.curved, tilt = 0f, turn = 0f); layoutDirty = true }
            "orient" -> {
                e.state = ScreenOrientation.next(e.state.copy(curved = false))
                showMessage(ScreenOrientation.of(e.state).label, nowMs, icon = "orient")
                layoutDirty = true
            }
            "res" -> {
                val pc = e.content as? PcScreenContent
                val mon = pc?.monitor ?: 0
                val info = pcInfo
                if (pc == null || mon <= 0) { showMessage("Only whole Windows displays have a resolution to change", nowMs, icon = "alert"); return }
                if (info != null && !info.canChange(mon)) {
                    showMessage("The PC only lets the headset change virtual displays (display_changes in the PC's config.json)", nowMs, icon = "alert"); return
                }
                val ca = pc.contentAspect
                val pa = e.state.size.aspect
                // A screen whose shape no longer matches the picture (freeform or rotated to portrait):
                // make the Windows display that shape (turned 90 degrees for portrait). Otherwise: next size.
                val match = ca != null && kotlin.math.abs(ca / pa - 1f) > 0.03f
                pcBackground(if (match) "Matching display $mon to this screen's shape…" else "Next resolution for display $mon…", nowMs) {
                    val wh = if (match) pcApi.setDisplayMode(mon, aspect = pa) else pcApi.setDisplayMode(mon, next = true)
                    "Display $mon is now $wh"
                }
            }
            "pin" -> {
                val (msg, icon) = roomPins.toggle(arCamera, positionFusion, e, screens)
                showMessage(msg, nowMs, icon = icon)
                layoutDirty = true
            }
            "lock" -> {
                e.state = e.state.copy(aspectLocked = !e.state.aspectLocked)
                showMessage(if (e.state.aspectLocked) "Corners keep the shape" else
                    if (e.content.contentAspect != null) "Free resize: the picture keeps its shape inside (bars fill the rest)"
                    else "Free resize: width and height change separately", nowMs, icon = if (e.state.aspectLocked) "lock" else "unlock")
                layoutDirty = true
            }
            "max" -> {
                val restore = maximizedFrom.remove(e.id)
                if (restore != null && WindowOps.isMaximized(e.state)) {
                    e.state = restore.copy(id = e.id, source = e.state.source)
                } else {
                    maximizedFrom[e.id] = e.state
                    e.state = WindowOps.maximized(e.state, headYaw, headPitch)
                }
                applyResolutionAfterResize(e)
            }
            "min" -> {
                e.state = e.state.copy(minimized = true)
                if (focusedId == e.id) focusedId = screens.lastOrNull { !it.state.minimized }?.id
                showMessage("Minimized. Home > Open now brings it back.", nowMs, icon = "minimize")
                layoutDirty = true
            }
            "close" -> closeScreen(e)
        }
    }

    private fun onPanelButton(p: Panel, id: String, nowMs: Long) {
        // What the dock opens is about your screens or a panel of its own: Home makes room for it.
        if (p === dock && home.open && id !in DOCK_BESIDE_HOME) home.close()
        when (p) {
            home.bar -> home.onBar(id, nowMs)
            home.panel -> home.onPanel(id, nowMs)
            dock -> when {
                id == "home" -> toggleHome(nowMs)
                id.startsWith("app.") -> {
                    val kind = ScreenKind.entries.firstOrNull { it.name == id.removePrefix("app.") } ?: return
                    if (kind == ScreenKind.PC_MONITOR) spawnPcScreen(nowMs)
                    else if (kind == ScreenKind.JARVIS) openJarvisScreen(nowMs)
                    else if (kind == ScreenKind.DEX_DESKTOP) openDexApps(nowMs)
                    else if (kind == ScreenKind.PHONE) openPhoneScreen(nowMs)
                    else MenuConfig.DEFAULT_ITEMS.firstOrNull { it.kind == kind }?.let { spawnScreen(kind, it.url) }
                }
                id == "layouts" -> {
                    if (!layoutsPanel.visible) refreshSceneList()
                    togglePopover(layoutsPanel)
                }
                id == "keyboard" -> showKeyboard(!keyboardPanel.visible)
                id == "passthrough" -> if (home.open) roomBehindHome(nowMs) else setPassthrough(!settings.passthroughEnabled, nowMs)
                id == "recenter" -> recenter(nowMs)
                id == "dictate" -> dictate(!wisprDictating, nowMs, byVoice = false)?.let { if (it.isNotBlank()) jarvis.say(it) }
                id == "record" -> toggleRecording(nowMs, thirdPerson = false)
                id == "cinema" -> {
                    if (cinema.active) leaveCinema(nowMs)
                    else (focused()?.takeIf { !it.state.minimized } ?: screens.filter { !it.state.minimized }.minByOrNull {
                        kotlin.math.acos(headQ.forward().dot(it.direction).coerceIn(-1f, 1f))
                    })?.let { toggleCinema(it, nowMs) } ?: showMessage("Open a screen first, then watch it in cinema mode", nowMs, icon = "alert")
                }
                id == "tabletop" -> if (tabletop.open) closeTabletop(commit = true, nowMs = nowMs) else openTabletop(null, nowMs)
                id == "camera" -> when {
                    recorder != null && recordThirdPerson -> stopRecording("stopped")
                    tpCam.placed -> removeCamera(nowMs)
                    else -> placeCamera(nowMs)
                }
                id == "roompins" -> toggleAllRoomPins(nowMs)
                id == "environment" -> {
                    environmentsPanel.chosen = roomFade.environment.name
                    environmentsPanel.doubleTapOn = settings.doubleTapRoom
                    environmentsPanel.roomOutlineOn = settings.roomOutline
                    togglePopover(environmentsPanel)
                }
                id == "status" -> { syncSliders(); togglePopover(quick) }
            }
            environmentsPanel -> {
                if (id.startsWith("env.")) chooseEnvironment(com.deskvr.core.env.Environment.parse(id.removePrefix("env.")), nowMs)
                else if (id == "room_outline") {
                    val on = !settings.roomOutline
                    updateSettings(settings.copy(roomOutline = on), persist = true)
                    environmentsPanel.roomOutlineOn = on
                    Log.i(TAG, "Room outline: ${if (on) "on" else "off"}")
                    showMessage(when {
                        !on -> "Room outline off"
                        arCamera == null -> "Room outline on. It needs position tracking (Settings) to see your room."
                        else -> "Room outline on. Look around your room for a few seconds so the phone can find it."
                    }, nowMs, icon = "layout")
                }
            }
            tabletopPanel -> when {
                id == "tt.done" -> closeTabletop(commit = true, nowMs = nowMs)
                id == "tt.cancel" -> undoTabletopMoves(nowMs)
                id.startsWith("tt.load.") -> id.removePrefix("tt.load.").toIntOrNull()?.let { slot ->
                    if (switchScene(slot, nowMs)) { finishSceneMoves(); tabletop.rebase(screens.map { it.state }) }
                }
                id == "tt.save" -> saveScene(if (activeScene >= 0) activeScene else firstEmptyScene() ?: 0, nowMs)
            }
            cameraPanel -> when (id) {
                "cam.rec" -> toggleRecording(nowMs, thirdPerson = true)
                "cam.framing" -> {
                    tpCam.framing = com.deskvr.core.render.ThirdPersonCamera.Framing.entries.let { it[(tpCam.framing.ordinal + 1) % it.size] }
                    showMessage("Camera: ${tpCam.framing.label}", nowMs, icon = "camera3p")
                }
                "cam.lens" -> {
                    tpCam.lens = com.deskvr.core.render.ThirdPersonCamera.Lens.entries.let { it[(tpCam.lens.ordinal + 1) % it.size] }
                    showMessage("Camera: ${tpCam.lens.label}", nowMs, icon = "lens")
                }
                "cam.reset" -> { tpCam.placeDefault(headPos, headYaw); showMessage("Camera behind your right shoulder", nowMs, icon = "camera3p") }
                "cam.remove" -> removeCamera(nowMs)
            }
            layoutsPanel -> when {
                id.startsWith("ws.save.") -> {
                    val slot = id.removePrefix("ws.save.").toIntOrNull() ?: return
                    saveScene(slot, nowMs)
                }
                id.startsWith("ws.load.") -> {
                    val slot = id.removePrefix("ws.load.").toIntOrNull() ?: return
                    switchScene(slot, nowMs)
                    layoutsPanel.visible = false
                }
                id == "showall" -> { showAllScreens(); layoutsPanel.visible = false }
                else -> { applyLayout(id); layoutsPanel.visible = false }
            }
            dexApps -> when {
                id == "dex.desk" -> dexApps.ownWindow = false
                id == "dex.own" -> dexApps.ownWindow = true
                id == "dex.prev" -> { dexApps.page = (dexApps.page - 1).coerceAtLeast(0); fillDexApps() }
                id == "dex.next" -> { dexApps.page = if (dexApps.page + 1 >= dexApps.pages) 0 else dexApps.page + 1; fillDexApps() }
                id.startsWith("dexapp:") -> {
                    val app = dexAppList.getOrNull(id.removePrefix("dexapp:").toIntOrNull() ?: -1) ?: return
                    if (dexApps.forPhone) openOnPhoneScreen(app, nowMs) else openDexApp(app, dexApps.ownWindow, nowMs)
                    dexApps.visible = false
                }
            }
            pcPicker -> when {
                id == "pc.all" -> { addAllMonitors(nowMs); pcPicker.visible = false }
                id == "pc.vless" || id == "pc.vmore" -> {
                    val cur = pcInfo?.virtualCount ?: 0
                    val n = if (id == "pc.vmore") (if (cur == 0) 3 else cur + 1) else cur - 1
                    if (n < 1 || n > 8) { showMessage(if (n < 1) "Use Remove virtual monitors in the PC app to remove the last one" else "8 virtual monitors is the most", nowMs, icon = "alert"); return }
                    pcBackground("Asking the PC for $n virtual monitor(s)…", nowMs) { pcApi.requestVirtualCount(n) +
                        " You may need to lift the headset: Windows shows its permission prompt on a screen DeskVR can't stream." }
                }
                id == "pc.grid" || id == "pc.arc" -> {
                    val preset = if (id == "pc.grid") SnapLayout.DESK_GRID_2X3 else SnapLayout.DESK_ARC
                    updateSettings(settings.copy(desktopLayoutPreset = preset.name), persist = true)
                    pcPicker.gridLayout = preset == SnapLayout.DESK_GRID_2X3
                    applyDeskLayout()
                }
                id.startsWith("src:") -> {
                    val info = pcInfo ?: return
                    val src = id.removePrefix("src:")
                    val existing = screens.firstOrNull { it.state.kind == ScreenKind.PC_MONITOR && PcInfo.normalizeSource(it.state.source) == src }
                    if (existing != null) closeScreen(existing) else openPcSource(info, src)
                    fillPcPicker(info)
                }
            }
            quick -> when (id) {
                "tile.passthrough" -> setPassthrough(!settings.passthroughEnabled, nowMs)
                "tile.lowpower" -> setLowPower(!settings.lowPowerMode, nowMs)
                "tile.keyboard" -> showMessage(if (sysStatus.keyboardConnected) "Bluetooth keyboard connected" else "Pair a Bluetooth keyboard in the phone's Bluetooth settings", nowMs, icon = "bluetooth")
                "tile.pc" -> if (pcApi.configured) { showMessage("Checking the PC…", nowMs, icon = "pcLink"); refreshPcInfo { info, err ->
                    showMessage(if (info != null) "PC connected: ${info.monitors.size} monitor(s)" else (err ?: "Couldn't reach the PC"), SystemClock.uptimeMillis(), icon = if (info != null) "check" else "alert") }
                } else showMessage("Set your PC's address in Settings first", nowMs, icon = "pc")
                "hz60" -> updateSettings(settings.copy(refreshHz = 60), persist = true).also { applyEffectiveSettings() }
                "hz120" -> updateSettings(settings.copy(refreshHz = 120), persist = true).also { applyEffectiveSettings() }
                "settings" -> { saveLayoutNow(); host.openSettings() }
                "exit" -> confirmExit()
                "lenscheck" -> setLensCheck(!lensCheck, nowMs)
            }
            keyboardPanel -> when {
                id == "kbclose" -> showKeyboard(false)
                id.startsWith("sugg") -> {
                    val word = keyboardPanel.suggestions.getOrNull(id.removePrefix("sugg").toIntOrNull() ?: -1) ?: return
                    val rest = word.removePrefix(typedWord.lowercase())
                    if (rest.isNotEmpty() && word.startsWith(typedWord.lowercase())) typeText(rest, nowMs)
                    typeText(" ", nowMs)
                    typedWord = ""; keyboardPanel.suggestions = emptyList()
                }
            }
            dialog -> {
                dialog.visible = false
                if (id == "dlg.ok") dialog.onOk?.invoke()
                feedback.panelClosed()
            }
        }
    }

    // ------------------------------------------------------------------ scenes (18 Dec)

    /** Reads every slot's name and contents, and updates the panels and Jarvis's list of scene names. */
    private fun refreshSceneList() {
        val before = sceneNames.toList()
        for (i in 0 until Scenes.SLOTS) {
            val scene = SceneCodec.decode(host.loadWorkspace(i), i)
            sceneNames[i] = scene.name
            sceneEmpty[i] = scene.screens.isEmpty()
            sceneSummaries[i] = Scenes.summary(scene)
        }
        layoutsPanel.names = sceneNames.toList(); layoutsPanel.summaries = sceneSummaries.toList(); layoutsPanel.active = activeScene
        tabletopPanel.names = sceneNames.toList(); tabletopPanel.summaries = sceneSummaries.toList(); tabletopPanel.active = activeScene
        if (sceneNames.toList() != before || !sceneNamesSent) { sceneNamesSent = true; jarvis.setSceneNames(sceneNames.toList()) }
    }
    private var sceneNamesSent = false

    private fun firstEmptyScene(): Int? = sceneEmpty.indexOfFirst { it }.takeIf { it >= 0 }

    /**
     * Saves the whole world into [slot]: every screen (where, how big, what it shows) and the environment.
     * [name] renames the slot ("save this as Study"). Returns what was said.
     */
    private fun saveScene(slot: Int, nowMs: Long, name: String? = null): String {
        if (slot !in 0 until Scenes.SLOTS) return "There's no scene slot ${slot + 1}."
        if (screens.isEmpty()) {
            val msg = "Open some screens first, then save them as a scene."
            showMessage(msg, nowMs, icon = "alert"); return msg
        }
        finishSceneMoves()
        // Cinema mode moves screens about: save where they really live.
        if (cinema.active) leaveCinema(nowMs)
        val n = Scenes.cleanName(name ?: sceneNames[slot]).ifEmpty { Scenes.defaultName(slot) }
        val scene = Scene(n, screens.map { it.state.copy(source = sourceFor(it)) }, roomFade.environment)
        host.saveWorkspace(slot, SceneCodec.encode(scene))
        // The host saves in the background: show the new state now instead of reading it back.
        sceneNames[slot] = n; sceneEmpty[slot] = false; sceneSummaries[slot] = Scenes.summary(scene)
        activeScene = slot
        layoutsPanel.names = sceneNames.toList(); layoutsPanel.summaries = sceneSummaries.toList(); layoutsPanel.active = slot
        tabletopPanel.names = sceneNames.toList(); tabletopPanel.summaries = sceneSummaries.toList(); tabletopPanel.active = slot
        jarvis.setSceneNames(sceneNames.toList())
        Log.i(TAG, "Scene saved: slot $slot \"$n\" (${scene.screens.size} screens, ${scene.environment})")
        val msg = "Saved as the $n scene."
        showMessage(msg, nowMs, icon = "save")
        return msg
    }

    /**
     * Switches to the scene in [slot]: screens showing the same thing glide to their new place and size,
     * the rest close or open, and the scene's environment fades in. Returns false if the slot is empty.
     */
    private fun switchScene(slot: Int, nowMs: Long): Boolean {
        if (slot !in 0 until Scenes.SLOTS) return false
        val scene = SceneCodec.decode(host.loadWorkspace(slot), slot, nextId)
        val target = scene.screens
        if (target.isEmpty()) {
            showMessage("The ${scene.name} scene is empty. Arrange your screens, then save it.", nowMs, icon = "alert")
            return false
        }
        home.close()
        if (cinema.active) leaveCinema(nowMs)
        finishSceneMoves()
        maximizedFrom.clear()
        fun key(st: ScreenState) = if (st.kind == ScreenKind.PC_MONITOR) PcInfo.normalizeSource(st.source) else st.source
        val plan = SceneTransition.plan(screens.map { it.state.copy(source = sourceFor(it)) }, target) { key(it) }
        for (id in plan.close) screens.firstOrNull { it.id == id }?.let { closeScreen(it) }
        for (m in plan.moves) {
            val e = screens.firstOrNull { it.id == m.id } ?: continue
            for (hand in Hand.entries) if (grabs.held(hand) == e.id) grabs.machine(hand).cancel()
            // A pinned screen leaves its spot for the scene's place (the scene's own pin comes back at the end).
            if (e.state.pinned) { roomPins.forget(e.id); e.state = e.state.copy(pinned = false, roomPos = null) }
            if (SceneTransition.same(e.state, m.to.copy(id = e.id))) applySceneTarget(e, m.to)
            else sceneMoves[e.id] = SceneTransition.Move(e.id, e.state, m.to)
        }
        sceneMoveStartMs = nowMs
        for (st in plan.open) addEntity(st.copy(id = nextId++), animate = true)
        focusedId = screens.firstOrNull { !it.state.minimized }?.id
        scene.environment?.let { env -> if (env != roomFade.environment || roomFade.peek) chooseEnvironment(env, nowMs) }
        activeScene = slot
        layoutsPanel.active = slot; tabletopPanel.active = slot
        layoutDirty = true
        feedback.panelOpened()
        Log.i(TAG, "Scene: \"${scene.name}\" (slot $slot): ${plan.moves.size} moved, ${plan.open.size} opened, ${plan.close.size} closed")
        showMessage("${scene.name} scene", nowMs, icon = "layouts")
        return true
    }

    /** Palm swipe or "next scene": the next saved scene to the right (+1) or left (-1). */
    private fun cycleScene(step: Int, nowMs: Long): String {
        val slot = Scenes.cycle(activeScene, step, sceneEmpty.toList())
        if (slot == null) {
            val msg = "No scenes saved yet. Arrange your screens and say \"Jarvis, save this as Work\", or use Layouts > Save."
            showMessage(msg, nowMs, icon = "alert"); return msg
        }
        if (slot == activeScene && sceneEmpty.count { !it } == 1) {
            val msg = "${sceneNames[slot]} is your only scene."
            showMessage(msg, nowMs, icon = "layouts"); return msg
        }
        return if (switchScene(slot, nowMs)) "${sceneNames[slot]}." else "That scene is empty."
    }

    /** Puts [e] exactly where the scene says (end of the glide, or straight away). */
    private fun applySceneTarget(e: ScreenEntity, to: ScreenState) {
        val sizeChanged = e.state.size != to.size
        e.state = to.copy(id = e.id, source = e.state.source, resolution = e.state.resolution,
            roomPos = if (to.pinned) to.roomPos else null)
        if (sizeChanged) applyResolutionAfterResize(e)
        layoutDirty = true
    }

    /** Once a frame: screens glide toward their places. A screen you grab mid-glide stays in your hand. */
    private fun updateSceneMoves(nowMs: Long) {
        if (sceneMoves.isEmpty()) return
        val t = ((nowMs - sceneMoveStartMs).toFloat() / SceneTransition.DURATION_MS).coerceIn(0f, 1f)
        for (m in sceneMoves.values.toList()) {
            val e = screens.firstOrNull { it.id == m.id }
            if (e == null || grabs.isHeld(m.id)) { sceneMoves.remove(m.id); continue }
            if (t >= 1f) { applySceneTarget(e, m.to); sceneMoves.remove(m.id) }
            else e.state = SceneTransition.at(m.from, m.to, t)
        }
    }

    private fun finishSceneMoves() {
        for (m in sceneMoves.values.toList()) screens.firstOrNull { it.id == m.id }?.let { applySceneTarget(it, m.to) }
        sceneMoves.clear()
    }

    // ------------------------------------------------------------------ Jarvis (18 Dec)

    /** Opens Jarvis's screen in front of you, or brings the open one back. Returns what to say. */
    private fun nowJarvisMs(): Long = SystemClock.uptimeMillis()

    private fun openJarvisScreen(nowMs: Long): String {
        screens.firstOrNull { it.state.kind == ScreenKind.JARVIS }?.let { e ->
            if (e.state.minimized) e.state = e.state.copy(minimized = false)
            focus(e)
            return if (e.inView) "I'm right here." else "I'm ${whereIs(e)}."
        }
        val size = ScreenSize.fromDiagonal(26f, 16f / 9f)
        val e = spawnScreen(ScreenKind.JARVIS, "", size, "") ?: return "I couldn't open my screen."
        // A little to the left and low, so it sits beside your work instead of over it.
        e.state = e.state.copy(pose = e.state.pose.copy(yaw = e.state.pose.yaw + 0.5f, pitch = e.state.pose.pitch - 0.15f).clamped())
        if (!jarvis.enabled) showMessage("Jarvis is off: turn it on in Settings > Jarvis and scenes", nowMs, icon = "alert")
        return "At your service."
    }

    /** VR resumed: Jarvis listens (if switched on). */
    private fun startJarvis() = post {
        refreshSceneList() // scene names first, so "switch to Film" is understood from the first sentence
        jarvis.speaks = settings.jarvisSpeaks
        jarvis.setVoice(settings.jarvisGeminiVoice, settings.jarvisGeminiModel, settings.jarvisVoiceName)
        // Vosk's ARM code uses instructions the CI emulator's ARM translation doesn't have (SIGILL); phones have them.
        jarvis.setEnabled(settings.jarvisEnabled && !ciMode)
    }

    /** Jarvis said [text]: shown as a notice unless its screen is in front of you. GL thread. */
    private fun onJarvisSaid(text: String) {
        val screenShown = screens.any { it.state.kind == ScreenKind.JARVIS && it.inView && !it.state.minimized }
        if (!screenShown) showMessage("Jarvis: $text", SystemClock.uptimeMillis(), icon = "mic")
    }

    /** A line for Jarvis from another program on the PC (the plugin door, "jarvis:" events). Any thread. */
    fun jarvisTyped(text: String) = post { jarvis.typed(text) }

    /** Where [e] is from where you look now: "in front of you", "to your left", "behind you". */
    private fun whereIs(e: ScreenEntity): String {
        if (e.state.minimized) return "minimized"
        val d = PositionFusion.wrap(e.state.pose.yaw - headYaw)
        val up = e.state.pose.pitch - headPitch
        return when {
            kotlin.math.abs(d) > 2.4f -> "behind you"
            d > 0.6f -> "to your left"
            d < -0.6f -> "to your right"
            up > 0.45f -> "above you"
            up < -0.45f -> "below you"
            else -> "in front of you"
        }
    }

    private fun nameOf(e: ScreenEntity): String = when (e.state.kind) {
        ScreenKind.JARVIS -> "my screen"
        ScreenKind.PC_MONITOR -> e.content.title.ifBlank { "the PC screen" }
        else -> JarvisApp.entries.firstOrNull { it.matches(sourceFor(e)) }?.label ?: e.content.title.ifBlank { "that screen" }
    }

    /** The screen a command names: the one you look at, or the one showing an app. */
    private fun jarvisScreen(t: JarvisTarget, nowMs: Long): ScreenEntity? = when (t) {
        JarvisTarget.Focused -> commandTarget(nowMs)?.takeIf { !it.state.minimized } ?: commandTarget(nowMs)
        JarvisTarget.Jarvis -> screens.firstOrNull { it.state.kind == ScreenKind.JARVIS }
        JarvisTarget.PcScreen -> screens.firstOrNull { it.id == focusedId && it.state.kind == ScreenKind.PC_MONITOR }
            ?: screens.firstOrNull { it.state.kind == ScreenKind.PC_MONITOR }
        JarvisTarget.Phone -> phoneScreen()
        is JarvisTarget.App -> screens.firstOrNull { t.app.matches(sourceFor(it)) }
            ?: if (t.app.kind != ScreenKind.BROWSER) screens.firstOrNull { it.state.kind == t.app.kind } else null
    }

    private fun noScreen(t: JarvisTarget): String = when (t) {
        is JarvisTarget.App -> "I don't see ${t.app.label} on its own screen." + if (settings.appsOnPc) " It may be open inside a PC screen." else ""
        JarvisTarget.Jarvis -> "My screen isn't open. Say \"Jarvis, show yourself\"."
        JarvisTarget.PcScreen -> "No PC screen is open."
        JarvisTarget.Phone -> "Your phone screen isn't open. Say \"Jarvis, show my phone\"."
        JarvisTarget.Focused -> "Look at a screen first, then tell me."
    }

    /** Runs [action] on the screen [t] names, or says why it can't. */
    private inline fun onScreen(t: JarvisTarget, nowMs: Long, action: (ScreenEntity) -> String): String {
        val e = jarvisScreen(t, nowMs) ?: return noScreen(t)
        focus(e)
        return action(e)
    }

    private fun resize(e: ScreenEntity, size: ScreenSize) {
        maximizedFrom.remove(e.id)
        e.state = e.state.copy(size = ScreenSize.clamp(size, lockAspect = true), minimized = false)
        applyResolutionAfterResize(e)
    }

    private fun movePose(e: ScreenEntity, pose: ScreenPose) {
        e.state = e.state.copy(pose = pose.clamped(), minimized = false)
        if (e.state.pinned) roomPins.moved(arCamera, positionFusion, e)
        layoutDirty = true
    }

    /**
     * "Jarvis, open <anything>" (20 Dec). With the PC there: its program by that name, else the phone's app, else
     * the website in the PC's own signed-in browser on a headset screen. Without: the phone's app, else the
     * website on a web screen. The website is a known web app ("google slides") or the web's top
     * result for the name, opened straight away.
     */
    private fun openAnything(name: String, nowMs: Long): String {
        val label = OpenTargets.label(name)
        val site = OpenTargets.site(name)
        val url = OpenTargets.webUrl(name)
        Log.i(TAG, "Jarvis: open \"$name\" -> ${site?.label ?: "program or top result"} ($url)")
        when {
            settings.appsOnPc && pcApi.configured -> openWebOnPc(label, url, nowMs, programName = name) { openNamedOnPhone(name, label, url) }
            else -> openNamedOnPhone(name, label, url)
        }
        return "Opening $label."
    }

    private fun openNamedOnPhone(name: String, label: String, url: String) {
        if (DexBridge.service == null) { spawnScreen(ScreenKind.BROWSER, url); return }
        val site = OpenTargets.site(name)
        Thread({
            val app = site?.androidPackage?.takeIf { it.isNotEmpty() }?.let { p -> try { DexApps.launcherFor(context, p, site.label) } catch (e: Exception) { null } }
                ?: phoneAppNamed(name)
            post {
                if (app != null) { Log.i(TAG, "Jarvis: $label is the phone app ${app.component}"); openDexApp(app, ownWindow = true, SystemClock.uptimeMillis()) }
                else spawnScreen(ScreenKind.BROWSER, url)
            }
        }, "deskvr-open-anything").apply { isDaemon = true }.start()
    }

    private fun item(app: JarvisApp, url: String = app.url) =
        MenuItem(app.label, app.kind, url, "browser", app.androidPackage)

    /**
     * Carries out one Jarvis command (GL thread) and returns what Jarvis says. Every command goes through
     * the same functions the hands, dock and menu use, so voice can never do something the hands can't undo.
     */
    private fun runJarvis(cmd: JarvisCommand): String? {
        val nowMs = SystemClock.uptimeMillis()
        Log.i(TAG, "Jarvis: $cmd")
        if (home.open && !worksOverHome(cmd)) home.close()
        return when (cmd) {
            is JarvisCommand.Home -> when {
                cmd.open == home.open -> if (cmd.open) "You're on Home." else "Home is already closed."
                calib.active || lensCheck -> "Finish the check in front of you first."
                else -> { toggleHome(nowMs); if (cmd.open) "Here are your apps." else "Home closed." }
            }

            // ---- opening things
            is JarvisCommand.OpenApp -> {
                val open = jarvisScreen(JarvisTarget.App(cmd.app), nowMs)
                if (open != null) {
                    if (open.state.minimized) open.state = open.state.copy(minimized = false)
                    focus(open); layoutDirty = true
                    "${cmd.app.label} is ${whereIs(open)}."
                } else { openItem(item(cmd.app), nowMs); "Opening ${cmd.app.label}." }
            }
            JarvisCommand.OpenPcScreen -> { spawnPcScreen(nowMs); "Here's what your PC can show. Pick one, or say \"open all monitors\"." }
            JarvisCommand.OpenAllMonitors -> when {
                !pcApi.configured -> "Pair with your PC in Settings first."
                else -> { refreshPcInfo { info, err -> if (info != null) addAllMonitors(SystemClock.uptimeMillis()) else jarvis.say("I can't reach the PC: ${err ?: "no answer"}.") }; "Opening all your monitors." }
            }
            JarvisCommand.OpenJarvis -> openJarvisScreen(nowMs)
            JarvisCommand.OpenPhoneScreen -> { val had = phoneScreen() != null; openPhoneScreen(nowMs); if (had) "Here's your phone." else "Opening your phone screen." }
            is JarvisCommand.Search -> {
                val q = java.net.URLEncoder.encode(cmd.query, "UTF-8")
                if (cmd.onYouTube) {
                    val url = "https://m.youtube.com/results?search_query=$q"
                    val yt = jarvisScreen(JarvisTarget.App(JarvisApp.YOUTUBE), nowMs)?.takeIf { it.state.isWeb || it.state.isDex }
                    if (yt != null) { focus(yt); yt.content.navigate(url) } else openItem(item(JarvisApp.YOUTUBE, url), nowMs)
                    "Looking for ${cmd.query} on YouTube."
                } else {
                    val url = "https://www.google.com/search?q=$q"
                    val web = jarvisScreen(JarvisTarget.Focused, nowMs)?.takeIf { it.state.isWeb }
                    if (web != null) web.content.navigate(url) else openItem(item(JarvisApp.BROWSER, url), nowMs)
                    "Searching for ${cmd.query}."
                }
            }
            is JarvisCommand.OpenAnything -> openAnything(cmd.name, nowMs)
            is JarvisCommand.GoTo -> {
                val address = JarvisCatalog.spokenAddress(cmd.address)
                val url = com.deskvr.content.UrlInput.toUrl(address)
                val web = jarvisScreen(JarvisTarget.Focused, nowMs)?.takeIf { it.state.isWeb }
                if (web != null) web.content.navigate(url) else openItem(item(JarvisApp.BROWSER, url), nowMs)
                "Going to $address."
            }

            // ---- one screen
            is JarvisCommand.Bigger -> onScreen(cmd.target, nowMs) { e -> resize(e, ScreenSize(e.state.size.widthIn * 1.25f, e.state.size.heightIn * 1.25f)); "Bigger: ${e.state.size.diagonalIn.toInt()} inches." }
            is JarvisCommand.Smaller -> onScreen(cmd.target, nowMs) { e -> resize(e, ScreenSize(e.state.size.widthIn / 1.25f, e.state.size.heightIn / 1.25f)); "Smaller: ${e.state.size.diagonalIn.toInt()} inches." }
            is JarvisCommand.SetSize -> onScreen(cmd.target, nowMs) { e ->
                resize(e, ScreenSize.fromDiagonal(cmd.diagonalIn.toFloat(), e.state.size.aspect))
                val got = e.state.size.diagonalIn.toInt()
                if (kotlin.math.abs(got - cmd.diagonalIn) > 1) "That's as far as it goes: $got inches." else "$got inches."
            }
            is JarvisCommand.Move -> onScreen(cmd.target, nowMs) { e ->
                val p = e.state.pose
                val turn = Math.toRadians(15.0).toFloat(); val lift = Math.toRadians(8.0).toFloat()
                movePose(e, when (cmd.direction) {
                    JDirection.LEFT -> p.copy(yaw = p.yaw + turn); JDirection.RIGHT -> p.copy(yaw = p.yaw - turn)
                    JDirection.UP -> p.copy(pitch = p.pitch + lift); JDirection.DOWN -> p.copy(pitch = p.pitch - lift)
                })
                "Moved ${cmd.direction.name.lowercase()}."
            }
            is JarvisCommand.Nearer -> onScreen(cmd.target, nowMs) { e -> movePose(e, e.state.pose.copy(distance = e.state.pose.distance / 1.25f)); "Closer." }
            is JarvisCommand.Further -> onScreen(cmd.target, nowMs) { e -> movePose(e, e.state.pose.copy(distance = e.state.pose.distance * 1.25f)); "Further away." }
            is JarvisCommand.BringHere -> onScreen(cmd.target, nowMs) { e ->
                movePose(e, LayoutEngine.spawnPose(headYaw, headPitch, settings.defaultDistanceM)); "Here it is."
            }
            is JarvisCommand.Maximize -> onScreen(cmd.target, nowMs) { e -> onScreenButton(e, "max", nowMs); if (WindowOps.isMaximized(e.state)) "Maximized." else "Back to its size." }
            is JarvisCommand.Minimize -> onScreen(cmd.target, nowMs) { e -> val n = nameOf(e); onScreenButton(e, "min", nowMs); "Minimized $n." }
            is JarvisCommand.Close -> onScreen(cmd.target, nowMs) { e -> val n = nameOf(e); closeScreen(e); "Closed $n." }
            is JarvisCommand.Focus -> onScreen(cmd.target, nowMs) { e ->
                if (e.state.minimized) { e.state = e.state.copy(minimized = false); layoutDirty = true }
                "${nameOf(e).replaceFirstChar { it.uppercaseChar() }} is ${whereIs(e)}."
            }
            is JarvisCommand.Curve -> "Screens always stay flat now, so they never bend."
            is JarvisCommand.Pin -> onScreen(cmd.target, nowMs) { e ->
                if (e.state.pinned == cmd.on) (if (cmd.on) "It's already pinned." else "It isn't pinned.")
                else { val (msg, icon) = roomPins.toggle(arCamera, positionFusion, e, screens); showMessage(msg, nowMs, icon = icon); layoutDirty = true; msg }
            }
            is JarvisCommand.Cinema -> when {
                cmd.on && !cinema.active -> { onPanelButton(dock, "cinema", nowMs); if (cinema.active) "Enjoy the show." else "Open a screen first." }
                !cmd.on && cinema.active -> { leaveCinema(nowMs); "Lights up." }
                else -> if (cmd.on) "Already in cinema mode." else "Cinema mode is already off."
            }
            JarvisCommand.NextScreen -> {
                val shown = screens.filter { !it.state.minimized }.sortedByDescending { it.state.pose.yaw }
                if (shown.isEmpty()) "No screens are open." else {
                    val i = shown.indexOfFirst { it.id == focusedId }
                    val next = shown[(i + 1) % shown.size]
                    focus(next)
                    "${nameOf(next).replaceFirstChar { it.uppercaseChar() }}, ${whereIs(next)}."
                }
            }
            JarvisCommand.WhereIs -> {
                if (screens.isEmpty()) "No screens are open." else
                    screens.take(6).joinToString("; ") { "${nameOf(it)} ${whereIs(it)}" }.replaceFirstChar { it.uppercaseChar() } + "."
            }

            // ---- the page you're looking at
            is JarvisCommand.Scroll -> {
                val e = jarvisScreen(JarvisTarget.Focused, nowMs)?.takeIf { it.state.kind != ScreenKind.JARVIS && it.state.kind != ScreenKind.TEST_PATTERN }
                if (e == null) "Look at a page first, then tell me to scroll." else {
                    focus(e)
                    if (cmd.amount == ScrollAmount.END) {
                        typeKey(if (cmd.direction == JDirection.UP) KeyEvent.KEYCODE_MOVE_HOME else KeyEvent.KEYCODE_MOVE_END, nowMs)
                        if (cmd.direction == JDirection.UP) "Top of the page." else "Bottom of the page."
                    } else {
                        val f = when (cmd.amount) { ScrollAmount.LITTLE -> 0.12f; ScrollAmount.PAGE -> 0.6f; else -> 0.3f }
                        startVoiceScroll(e, cmd.direction, f, nowMs)
                        "Scrolling ${cmd.direction.name.lowercase()}."
                    }
                }
            }
            is JarvisCommand.AutoScroll -> if (!cmd.on) { if (autoScrollId != null) { stopAutoScroll(); "Stopped scrolling." } else "I wasn't scrolling." } else {
                val e = jarvisScreen(JarvisTarget.Focused, nowMs)?.takeIf { it.state.kind != ScreenKind.JARVIS && it.state.kind != ScreenKind.TEST_PATTERN }
                if (e == null) "Look at a page first." else { focus(e); autoScrollId = e.id; autoScroll = null; "Scrolling slowly. Say \"stop\" when you want me to stop." }
            }
            JarvisCommand.Click -> jarvisClick(nowMs)
            JarvisCommand.Back -> onScreen(JarvisTarget.Focused, nowMs) { e -> if (e.state.isWeb) e.content.goBack() else typeKeyWith(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON, nowMs); "Back." }
            JarvisCommand.Forward -> onScreen(JarvisTarget.Focused, nowMs) { _ -> typeKeyWith(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON, nowMs); "Forward." }
            JarvisCommand.Reload -> onScreen(JarvisTarget.Focused, nowMs) { e -> if (e.state.isWeb) e.content.reload() else typeKey(KeyEvent.KEYCODE_F5, nowMs); "Reloading." }
            JarvisCommand.PlayPause -> if (home.open) { home.data.media("toggle"); "Okay." } else onScreen(JarvisTarget.Focused, nowMs) { e ->
                // PC: the media key (Windows hands it to whatever plays). Web: the space bar, which toggles most players.
                typeKey(if (e.state.kind == ScreenKind.PC_MONITOR || e.state.isDex) KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE else KeyEvent.KEYCODE_SPACE, nowMs)
                "Okay."
            }
            // The VR screen fills your view. (A key like F would type into a text box, so the page is left alone.)
            JarvisCommand.FullScreen -> onScreen(JarvisTarget.Focused, nowMs) { e ->
                if (!WindowOps.isMaximized(e.state)) onScreenButton(e, "max", nowMs)
                "Full screen."
            }
            is JarvisCommand.Type -> {
                val e = focused()
                if (home.open) { typeText(cmd.text, nowMs); "Looking for ${cmd.text}." }
                else if (e == null || e.state.kind == ScreenKind.JARVIS) "Pinch the box you want to type in first." else { typeText(cmd.text, nowMs); "Typed." }
            }
            is JarvisCommand.Dictate -> dictate(cmd.on, nowMs, byVoice = true)
            JarvisCommand.Enter -> { typeKey(KeyEvent.KEYCODE_ENTER, nowMs); "Enter." }
            JarvisCommand.DeleteWord -> { typeKeyWith(KeyEvent.KEYCODE_DEL, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON, nowMs); "Deleted." }

            // ---- every screen
            JarvisCommand.CloseAll -> {
                val n = screens.count { it.state.kind != ScreenKind.JARVIS }
                for (e in screens.filter { it.state.kind != ScreenKind.JARVIS }) closeScreen(e)
                if (n == 0) "Nothing to close." else "Closed $n screen${if (n == 1) "" else "s"}."
            }
            JarvisCommand.ShowAll -> { showAllScreens(); "Everything's back." }
            JarvisCommand.Gather -> { applyLayout("gather"); "Here they are." }
            is JarvisCommand.Layout -> { applyLayout(cmd.layout.name); cmd.layout.label + "." }
            JarvisCommand.Recenter -> { recenter(nowMs); "Recentered." }
            JarvisCommand.Tidy -> { finishSceneMoves(); keepPinned { tidyNow() }; "All tidy." }
            is JarvisCommand.PinAll -> {
                val pinned = screens.count { it.state.pinned }
                val open = screens.count { !it.state.minimized }
                when {
                    cmd.on && open == 0 -> "Open a screen first, then I'll pin it."
                    cmd.on && pinned >= open -> "Everything's already pinned."
                    !cmd.on && pinned == 0 -> "Nothing is pinned."
                    else -> {
                        // The dock's Pin button toggles all: with some pinned it releases them, so pinning the
                        // rest goes screen by screen instead.
                        if (cmd.on && pinned > 0) for (e in screens.filter { !it.state.minimized && !it.state.pinned }) roomPins.toggle(arCamera, positionFusion, e, screens)
                        else toggleAllRoomPins(nowMs)
                        dock.roomPinsOn = screens.any { it.state.pinned }
                        layoutDirty = true
                        val now = screens.count { it.state.pinned }
                        if (cmd.on) (if (now >= open) "Pinned everything to the room." else "Pinned $now of $open. The phone couldn't find a spot for the rest.")
                        else "Released everything. Screens move with layouts again."
                    }
                }
            }

            // ---- scenes
            is JarvisCommand.SwitchScene -> {
                val slot = Scenes.slotNamed(cmd.name, sceneNames.toList())
                when {
                    slot == null -> "I don't have a scene called ${cmd.name}."
                    sceneEmpty[slot] -> "The ${sceneNames[slot]} scene is empty. Set it up and say \"Jarvis, save this as ${sceneNames[slot]}\"."
                    switchScene(slot, nowMs) -> "${sceneNames[slot]} scene."
                    else -> "I couldn't open that scene."
                }
            }
            is JarvisCommand.SaveScene -> {
                val name = cmd.name
                if (name == null) saveScene(if (activeScene >= 0) activeScene else firstEmptyScene() ?: 0, nowMs)
                else {
                    val slot = Scenes.slotForNewName(name, sceneNames.toList(), sceneEmpty.toList())
                    if (slot == null) "All ${Scenes.SLOTS} scene slots are full. Say \"save this as\" and the name of one to replace."
                    else saveScene(slot, nowMs, name)
                }
            }
            JarvisCommand.NextScene -> cycleScene(1, nowMs)
            JarvisCommand.PreviousScene -> cycleScene(-1, nowMs)
            JarvisCommand.ListScenes -> {
                refreshSceneList()
                if (!layoutsPanel.visible) togglePopover(layoutsPanel)
                val saved = (0 until Scenes.SLOTS).filter { !sceneEmpty[it] }.map { sceneNames[it] }
                if (saved.isEmpty()) "No scenes saved yet." else "Your scenes: ${saved.joinToString(", ")}."
            }

            // ---- the world around you
            is JarvisCommand.SetEnvironment -> {
                chooseEnvironment(cmd.environment, nowMs)
                if (cmd.environment.isVirtual) "Welcome to ${cmd.environment.label}." else "Back in your room."
            }
            is JarvisCommand.PeekRoom -> when {
                home.open && !roomFade.environment.isVirtual -> { if (cmd.on != home.roomBehind) roomBehindHome(nowMs); if (cmd.on) "Here's your room." else "Your room is hidden." }
                !roomFade.environment.isVirtual -> "You're already in your room."
                cmd.on == roomFade.peek -> if (cmd.on) "Your room is showing." else "Your room is already hidden."
                else -> { roomFade.togglePeek(); if (roomFade.peek) "Here's your room." else roomFade.environment.label + "." }
            }
            is JarvisCommand.Passthrough -> { setPassthrough(cmd.on, nowMs); if (cmd.on) "Camera view on." else "Camera view off." }
            is JarvisCommand.Tabletop -> when {
                cmd.on && !tabletop.open -> { openTabletop(null, nowMs); if (tabletop.open) "Here's your setup on the table." else "Open a screen first." }
                !cmd.on && tabletop.open -> { closeTabletop(commit = true, nowMs = nowMs); "Closed the tabletop." }
                else -> "Okay."
            }
            is JarvisCommand.Keyboard -> { showKeyboard(cmd.on); if (cmd.on) "Keyboard's up." else "Keyboard away." }
            is JarvisCommand.Hands -> {
                if (cmd.shown && settings.handLook == HandLook.OFF) updateSettings(settings.copy(handLook = lookBeforeHiding), persist = true)
                else if (!cmd.shown && settings.handLook != HandLook.OFF) { lookBeforeHiding = settings.handLook; updateSettings(settings.copy(handLook = HandLook.OFF), persist = true) }
                if (cmd.shown) "Hands shown." else "Hands hidden. They still work."
            }
            is JarvisCommand.LowPower -> { setLowPower(cmd.on, nowMs); if (cmd.on) "Low power mode on." else "Low power mode off." }

            // ---- recording and the laptop view
            is JarvisCommand.Record -> {
                val running = recorder?.isStopping == false
                when {
                    cmd.on && running -> "Already recording."
                    !cmd.on && !running -> "Nothing is recording."
                    else -> { toggleRecording(nowMs, thirdPerson = if (running) recordThirdPerson else false); if (cmd.on) (if (recorder != null) "Recording." else "I couldn't start recording.") else "Stopped. It's in your Gallery under Movies, DeskVR." }
                }
            }
            is JarvisCommand.ThirdPersonCamera -> when {
                cmd.on && !tpCam.placed -> { placeCamera(nowMs); "Camera's behind your right shoulder. Say \"start recording\" to film from your eyes, or press its Record." }
                !cmd.on && tpCam.placed -> { removeCamera(nowMs); "Camera removed." }
                else -> "Okay."
            }
            is JarvisCommand.ShowVrView -> when {
                mirror.requestWindow(cmd.on) -> if (cmd.on) "Showing your view on the PC." else "Closed the view on the PC."
                else -> "I can't reach the PC app. Is it running, with the cable in?"
            }

            // ---- sound and status
            is JarvisCommand.Volume -> {
                val v = host.mediaVolume()
                val next = when (cmd.change) {
                    VolumeChange.UP -> (v + 0.15f).coerceAtMost(1f); VolumeChange.DOWN -> (v - 0.15f).coerceAtLeast(0f)
                    VolumeChange.MUTE -> { volumeBeforeMute = v; 0f }; VolumeChange.UNMUTE -> volumeBeforeMute.coerceAtLeast(0.3f); VolumeChange.MAX -> 1f
                }
                host.setMediaVolume(next)
                quick.set("volume", next)
                // PC screens play their sound on the PC: its volume follows (media keys), if one is open.
                screens.firstOrNull { it.state.kind == ScreenKind.PC_MONITOR }?.let { pc ->
                    val key = when (cmd.change) { VolumeChange.UP, VolumeChange.MAX -> KeyEvent.KEYCODE_VOLUME_UP; VolumeChange.DOWN -> KeyEvent.KEYCODE_VOLUME_DOWN; else -> KeyEvent.KEYCODE_VOLUME_MUTE }
                    val t = SystemClock.uptimeMillis()
                    repeat(if (cmd.change == VolumeChange.MAX) 10 else if (key == KeyEvent.KEYCODE_VOLUME_MUTE) 1 else 3) {
                        pc.content.key(KeyEvent(t, t, KeyEvent.ACTION_DOWN, key, 0)); pc.content.key(KeyEvent(t, t, KeyEvent.ACTION_UP, key, 0))
                    }
                }
                if (next <= 0f) "Muted." else "Volume ${(next * 100).toInt()} percent."
            }
            JarvisCommand.Time -> "It's " + android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date()) + "."
            JarvisCommand.Battery -> {
                val (pct, charging) = host.battery()
                if (pct < 0) "I can't read the battery." else "$pct percent${if (charging) ", charging" else ""}."
            }
            JarvisCommand.Status -> {
                val (pct, _) = host.battery()
                val pc = if (pcInfo != null) "PC connected" else if (pcApi.configured) "PC not answering" else "no PC paired"
                "${screens.size} screen${if (screens.size == 1) "" else "s"}, $pc, battery ${if (pct >= 0) "$pct percent" else "unknown"}, phone ${ThermalStatus.name(lastThermal).lowercase()}" +
                    (if (recorder != null) ", recording" else "") + "."
            }
            is JarvisCommand.Timer -> { jarvis.startTimer(cmd.minutes, nowMs); "Timer set for ${cmd.minutes} minute${if (cmd.minutes == 1) "" else "s"}." }
            JarvisCommand.CancelTimer -> if (jarvis.cancelTimer()) "Timer cancelled." else "There's no timer running."

            // ---- Jarvis itself
            JarvisCommand.Help -> { openJarvisScreen(nowMs); "Here's what I can do. Say \"Jarvis\" and then: open an app, move or resize a screen, scroll, switch scenes or places, record, and more." }
            JarvisCommand.Hello -> "Hello. What can I do for you?"
            JarvisCommand.Thanks -> "Anytime."
            JarvisCommand.Cancel -> { val was = autoScrollId != null; stopAutoScroll(); voiceScroll = null; if (was) "Stopped." else "Okay." }
            JarvisCommand.ExitVr -> { confirmExit(); "Press Exit VR to leave." }
            // Handled by the conversation itself (JarvisSession): never reach here.
            JarvisCommand.Sleep, JarvisCommand.Wake, JarvisCommand.Repeat -> null
        }
    }
    private var volumeBeforeMute = 0.5f

    /** Commands that make sense with Home in front of you; anything about screens closes it first. */
    private fun worksOverHome(cmd: JarvisCommand): Boolean = when (cmd) {
        is JarvisCommand.Home, is JarvisCommand.Volume, is JarvisCommand.Timer, is JarvisCommand.LowPower, is JarvisCommand.Passthrough,
        is JarvisCommand.SetEnvironment, is JarvisCommand.PeekRoom, is JarvisCommand.Record, is JarvisCommand.Hands, is JarvisCommand.Keyboard,
        is JarvisCommand.Type, is JarvisCommand.ShowVrView, JarvisCommand.PlayPause, JarvisCommand.Click, JarvisCommand.Enter,
        JarvisCommand.DeleteWord, JarvisCommand.Recenter, JarvisCommand.Time, JarvisCommand.Battery, JarvisCommand.Status,
        JarvisCommand.CancelTimer, JarvisCommand.Hello, JarvisCommand.Thanks, JarvisCommand.Cancel, JarvisCommand.ExitVr,
        JarvisCommand.Sleep, JarvisCommand.Wake, JarvisCommand.Repeat -> true
        else -> false
    }

    // ------------------------------------------------------------------ dictation (Wispr Flow, 18 Dec)

    /** Wispr Flow is listening on the PC, started by us, for this screen. */
    private var wisprDictating = false
    private var wisprScreenId: Int? = null

    /**
     * Dictate into the screen you're looking at. On a PC screen (with "Dictate with Wispr Flow" on), DeskVR
     * taps Wispr Flow's hands-free shortcut on the PC: Flow listens through the PC's microphone and types into
     * that window; the same shortcut again stops it. Elsewhere (web, phone apps, DeX, no PC), Jarvis types the
     * next sentence you say. Returns what Jarvis says ("" = stay quiet: the PC microphone would hear it).
     */
    private fun dictate(on: Boolean, nowMs: Long, byVoice: Boolean): String? {
        if (!on) {
            if (!wisprDictating) return "I wasn't dictating."
            val e = screens.firstOrNull { it.id == wisprScreenId }
            val pc = e?.content as? com.deskvr.content.PcScreenContent
            val h = com.deskvr.core.input.Hotkey.parse(settings.wisprHotkey)
            wisprDictating = false; wisprScreenId = null
            if (pc == null || h == null || !pc.hotkey(h)) return "I couldn't reach the PC. Press Wispr Flow's shortcut there to stop it."
            showMessage("Wispr Flow stopped: your words are going in", nowMs, icon = "mic")
            return if (byVoice) "Done. Wispr Flow may have typed my name and \"stop dictating\" too: say \"delete that\" to remove the last word." else ""
        }
        val e = jarvisScreen(JarvisTarget.Focused, nowMs)?.takeIf { it.state.kind != ScreenKind.JARVIS && !it.state.minimized }
            ?: return "Look at the box you want to type in first, then say dictate."
        focus(e)
        val pc = e.content as? com.deskvr.content.PcScreenContent
        if (pc != null && settings.wisprFlow) {
            val h = com.deskvr.core.input.Hotkey.parse(settings.wisprHotkey)
                ?: return "Your Wispr Flow shortcut \"${settings.wisprHotkey}\" isn't one I can press. Set its hands-free shortcut in Settings, like ctrl+win+space."
            if (!pc.hotkey(h)) return "I can't reach the PC to start Wispr Flow. Is the DeskVR PC app running, with mouse and keyboard control allowed?"
            wisprDictating = true; wisprScreenId = e.id
            feedback.click()
            Log.i(TAG, "Dictate: Wispr Flow shortcut ${settings.wisprHotkey} on PC screen ${e.id}")
            showMessage("Wispr Flow is listening on your PC. Talk, then press Dictate again to finish.", nowMs, icon = "mic")
            return ""
        }
        // Jarvis's own dictation: the next sentence is typed into this screen.
        if (!jarvis.enabled) { showKeyboard(true); return "Jarvis is off, so here's the keyboard." }
        jarvis.ask(com.deskvr.core.jarvis.TextSlot.TYPE)
        return com.deskvr.core.jarvis.TextSlot.TYPE.question
    }

    /** "Jarvis, click": a tap where you are looking, as if you pinched there; buttons and keys press too. */
    private fun jarvisClick(nowMs: Long): String {
        val ray = gazeRay()
        val hit = findHit(null, ray, nowMs) ?: return "Look at what you want me to click."
        val t = hit.target
        if (t is Target.ScreenPart && t.part is ChromeHit.Content && t.entity.state.kind != ScreenKind.JARVIS) {
            val e = t.entity
            val h = (t.part as ChromeHit.Content).hit
            focus(e)
            feedback.click()
            ripples += Ripple(h.point, e.rect.normal, nowMs, strong = true)
            e.content.touch(TouchEvent.Click(TouchPoint(h.u, h.v)))
            return "Clicked."
        }
        gazeSelect(nowMs)
        return "Okay."
    }

    private fun typeKeyWith(code: Int, meta: Int, nowMs: Long) {
        val now = SystemClock.uptimeMillis()
        onKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, meta))
        onKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, meta))
    }

    // ------------------------------------------------------------------ voice scrolling

    /**
     * A scroll made by voice: an eased drag across the screen's middle, then a still moment before letting
     * go, so the page moves smoothly and doesn't fling on. PC screens get the mouse wheel directly.
     */
    private class VoiceScroll(val id: Int, val du: Float, val dv: Float, val startMs: Long, val durationMs: Long) {
        var started = false
        var lastU = 0.5f - du / 2f
        var lastV = 0.5f - dv / 2f
    }

    private fun startVoiceScroll(e: ScreenEntity, dir: JDirection, fraction: Float, nowMs: Long) {
        voiceScroll?.let { endVoiceDrag(it) }
        // "Scroll down" moves the page up under a finger dragging up (like a touchscreen), so the drag goes the other way.
        val (du, dv) = when (dir) { JDirection.DOWN -> 0f to -fraction; JDirection.UP -> 0f to fraction; JDirection.RIGHT -> -fraction to 0f; JDirection.LEFT -> fraction to 0f }
        voiceScroll = VoiceScroll(e.id, du, dv, nowMs, VOICE_SCROLL_MS)
    }

    /** Once a frame: moves a voice scroll and the slow "keep scrolling". */
    private fun updateVoiceScroll(nowMs: Long) {
        voiceScroll?.let { vs -> if (stepVoiceScroll(vs, nowMs)) voiceScroll = null }
        val id = autoScrollId ?: return
        val e = screens.firstOrNull { it.id == id }
        // Your hand takes over: a pinch or two-finger scroll on that screen stops the slow scroll.
        if (e == null || e.state.minimized || hands.values.any { (it.touching?.target as? Target.ScreenPart)?.entity === e || (it.scrolling?.target as? Target.ScreenPart)?.entity === e }) {
            stopAutoScroll(); return
        }
        val a = autoScroll
        if (a == null || stepVoiceScroll(a, nowMs)) autoScroll = VoiceScroll(id, 0f, -AUTO_SCROLL_STEP, nowMs, AUTO_SCROLL_MS)
    }

    /** Returns true when [vs] has finished. */
    private fun stepVoiceScroll(vs: VoiceScroll, nowMs: Long): Boolean {
        val e = screens.firstOrNull { it.id == vs.id } ?: return true
        val pc = e.content as? PcScreen
        val t = ((nowMs - vs.startMs).toFloat() / vs.durationMs).coerceIn(0f, 1f)
        val k = SceneTransition.ease(t)
        val u = 0.5f - vs.du / 2f + vs.du * k
        val v = 0.5f - vs.dv / 2f + vs.dv * k
        if (pc != null) {
            if (u != vs.lastU || v != vs.lastV) pc.scrollDrag(u, v, u - vs.lastU, v - vs.lastV)
            vs.lastU = u; vs.lastV = v
            if (t >= 1f) { pc.endScroll(); return true }
            return false
        }
        if (!vs.started) {
            vs.started = true
            e.content.touch(TouchEvent.DragStart(TouchPoint(vs.lastU, vs.lastV), afterLongPress = false))
        }
        if (t < 1f) {
            if (u != vs.lastU || v != vs.lastV) e.content.touch(TouchEvent.DragMove(TouchPoint(u, v)))
            vs.lastU = u; vs.lastV = v
            return false
        }
        // Hold still a moment at the end so the page stops instead of flinging, then let go.
        if (nowMs - vs.startMs < vs.durationMs + VOICE_SCROLL_HOLD_MS) { e.content.touch(TouchEvent.DragMove(TouchPoint(u, v))); return false }
        e.content.touch(TouchEvent.DragEnd(TouchPoint(u, v)))
        return true
    }

    private fun endVoiceDrag(vs: VoiceScroll) {
        val e = screens.firstOrNull { it.id == vs.id } ?: return
        val pc = e.content as? PcScreen
        if (pc != null) pc.endScroll() else if (vs.started) e.content.touch(TouchEvent.DragEnd(TouchPoint(vs.lastU, vs.lastV)))
    }

    private fun stopAutoScroll() {
        autoScroll?.let { endVoiceDrag(it) }
        autoScroll = null
        autoScrollId = null
    }

    private fun confirmExit() {
        quick.visible = false
        dialog.placeAt(headYaw, -0.05f, GlassTokens.Layout.dialogDistanceM)
        dialog.show("Exit VR?", "Your screens and layout are saved. You can come back to them next time.", "Exit VR", danger = true) {
            saveLayoutNow(); host.exit()
        }
        feedback.panelOpened()
    }

    /** Environments popover: go to a virtual place (or back to your room). Fades smoothly once it is ready. */
    /**
     * The dock's "Pin screens to room" switch (16 Dec, Dylan wants both new features on the bar as easy
     * on/off): on pins every open screen where it is now; off unpins them all. The per-screen pin stays.
     */
    private fun toggleAllRoomPins(nowMs: Long) {
        val pinned = screens.filter { it.state.pinned }
        if (pinned.isNotEmpty()) {
            for (e in pinned) roomPins.toggle(arCamera, positionFusion, e, screens)
            showMessage("Room pins off: screens move with layouts and recenter again", nowMs, icon = "pinOff")
        } else {
            val open = screens.filter { !it.state.minimized }
            if (open.isEmpty()) { showMessage("Open a screen first, then pin it to your room", nowMs, icon = "alert"); return }
            var last: Pair<String, String>? = null
            var ok = 0
            for (e in open) { val r = roomPins.toggle(arCamera, positionFusion, e, screens); last = r; if (e.state.pinned) ok++ }
            if (ok == open.size) showMessage("Room pins on: your screens stay where they are when you walk around", nowMs, icon = "pin")
            else last?.let { (msg, icon) -> showMessage(msg, nowMs, icon = icon) }
        }
        dock.roomPinsOn = screens.any { it.state.pinned }
        Log.i(TAG, "Room pins: ${if (dock.roomPinsOn) "on" else "off"} (${screens.count { it.state.pinned }} pinned)")
        layoutDirty = true
    }

    private fun chooseEnvironment(env: com.deskvr.core.env.Environment, nowMs: Long) {
        environmentsPanel.chosen = env.name
        if (env == roomFade.environment && !roomFade.peek && roomFade.pending == null) return
        roomFade.choose(env)
        // A place that is still on screen waves out first; the next one is prepared when it has gone (see frame()).
        if (roomFade.pending == null && !prepareEnvironment(env, nowMs)) return
        updateSettings(settings.copy(environment = env.name), persist = true)
        Log.i(TAG, "Environment: $env${roomFade.pending?.let { " (after the current place waves out)" } ?: ""}")
        showMessage(if (env.isVirtual) "${env.label}. Double-tap your goggles to see your room." else "Back in your room",
            nowMs, icon = env.icon)
        // Jarvis's own place brings Jarvis's screen (Jarvis also stays reachable from every other place).
        if (env == com.deskvr.core.env.Environment.JARVIS) openJarvisScreen(nowMs)
    }

    /** Bakes [env] (or frees the old place for ROOM). False, back in the room and said so, if the phone refused it. */
    private fun prepareEnvironment(env: com.deskvr.core.env.Environment, nowMs: Long): Boolean {
        val r = envRenderer
        r?.prepare(env)
        if (env.isVirtual && r?.baked != env) {
            // The phone's graphics refused the place (logged as DeskVR-Env): stay in the room and say so.
            roomFade.choose(com.deskvr.core.env.Environment.ROOM, instant = true)
            environmentsPanel.chosen = com.deskvr.core.env.Environment.ROOM.name
            environmentsPanel.preparing = null
            updateSettings(settings.copy(environment = com.deskvr.core.env.Environment.ROOM.name), persist = true)
            showMessage("Couldn't prepare ${env.label} on this phone", nowMs, icon = "alert")
            return false
        }
        environmentsPanel.preparing = if (env.isVirtual && r?.ready != true) env.name else null
        return true
    }

    /** Double-tap on the goggles (sensor thread -> GL thread): fade your real room in, or back out to the place. */
    fun onHeadsetDoubleTap() {
        val nowMs = SystemClock.uptimeMillis()
        if (!settings.doubleTapRoom) return
        if (home.open) { roomBehindHome(nowMs); return }
        if (!roomFade.togglePeek()) {
            Log.i(TAG, "Double tap: no environment chosen, nothing to do")
            return
        }
        feedback.click()
        showMessage(if (roomFade.peek) "Your room" else roomFade.environment.label, nowMs,
            icon = if (roomFade.peek) "passthrough" else roomFade.environment.icon)
    }

    /** Home open: your real room instead of what is behind Home, or back. */
    private fun roomBehindHome(nowMs: Long) {
        // In a place the room comes through both, so Home's background and the place give way together.
        val on = if (roomFade.environment.isVirtual) { if (!roomFade.togglePeek()) return; roomFade.peek }
            else { home.roomBehind = !home.roomBehind; home.roomBehind }
        if (on && !settings.passthroughEnabled) updateSettings(settings.copy(passthroughEnabled = true), persist = true)
        feedback.click()
        showMessage(if (on) "Your room" else "Home", nowMs, icon = if (on) "passthrough" else "home")
    }

    private fun setPassthrough(on: Boolean, nowMs: Long) {
        updateSettings(settings.copy(passthroughEnabled = on), persist = true)
        showMessage(if (on) "Passthrough on" else "Passthrough off", nowMs, icon = if (on) "passthrough" else "passthroughOff")
    }

    private fun showAllScreens() {
        for (e in screens) if (e.state.minimized) e.state = e.state.copy(minimized = false)
        layoutDirty = true
    }

    private fun applyLayout(id: String) = keepPinned {
        if (cinema.active) leaveCinema(SystemClock.uptimeMillis())
        applyLayoutAll(id)
        if (screens.any { it.state.pinned }) showMessage("Pinned screens stay where you pinned them", SystemClock.uptimeMillis(), icon = "pin")
    }

    private fun applyLayoutAll(id: String) {
        if (id == "gather") showAllScreens()
        val states = screens.map { it.state }
        val laid: List<ScreenState>? = when (id) {
            "gather" -> LayoutEngine.gather(states, headYaw, settings.defaultDistanceM)
            "test" -> { spawnScreen(ScreenKind.TEST_PATTERN, ""); null }
            else -> SnapLayout.entries.firstOrNull { it.name == id }?.let { LayoutEngine.snap(states, it, headYaw, settings.defaultDistanceM) }
        }
        if (laid != null) {
            for (s in laid) screens.firstOrNull { it.id == s.id }?.let { e ->
                val sizeChanged = e.state.size != s.size
                e.state = s.copy(resolution = e.state.resolution)
                if (sizeChanged) applyResolutionAfterResize(e)
            }
            layoutDirty = true
        }
    }

    /** Dock: world-locked below the screens, tilted toward the user. */
    private fun placeDock(yaw: Float) {
        dock.placeAt(yaw, Math.toRadians(GlassTokens.Layout.dockPitchDeg.toDouble()).toFloat(), GlassTokens.Layout.dockDistanceM,
            Math.toRadians(GlassTokens.Layout.dockTiltDeg.toDouble()).toFloat())
    }

    /** Popovers open just above the dock, facing the user. */
    private fun togglePopover(p: Panel) {
        if (p.visible) { p.visible = false; feedback.panelClosed(); return }
        for (o in listOf(quick, layoutsPanel, environmentsPanel, pcPicker, dexApps)) if (o !== p) o.visible = false
        val pitch = dock.placement.pitch + Math.toRadians(14.0).toFloat()
        // Never behind a screen: a screen pulled closer than the usual panel distance would hide the popover.
        val nearest = screens.filter { !it.state.minimized }.minOfOrNull { it.state.pose.distance } ?: Float.MAX_VALUE
        val dist = minOf(GlassTokens.Layout.panelDistanceM, nearest - 0.15f).coerceAtLeast(0.45f)
        p.placeAt(dock.placement.yaw, pitch, dist)
        Log.i(TAG, "Popover ${p.javaClass.simpleName} open at %.2f m".format(dist))
        p.visible = true
        feedback.panelOpened()
    }

    private fun showKeyboard(show: Boolean) {
        if (keyboardPanel.visible == show) return
        keyboardPanel.visible = show
        if (show) {
            keyboardPanel.placeAt(headYaw, Math.toRadians(GlassTokens.Layout.keyboardPitchDeg.toDouble()).toFloat(), GlassTokens.Layout.keyboardDistanceM,
                Math.toRadians(25.0).toFloat())
            feedback.panelOpened()
        } else { feedback.panelClosed(); home.keyboardClosed() }
    }

    private fun onKeyboardKey(key: com.deskvr.core.input.Key, nowMs: Long) {
        when (key.type) {
            KeyType.CLOSE -> { showKeyboard(false); return }
            KeyType.MIC -> { host.toggleDictation(); return }
            else -> Unit
        }
        val out = keyboardPanel.state.press(key)
        when (out) {
            is KeyOutput.Text -> { typeText(out.text, nowMs); typedWord = WordSuggestions.currentWord(typedWord + out.text) }
            KeyOutput.Backspace -> { typeKey(KeyEvent.KEYCODE_DEL, nowMs); typedWord = typedWord.dropLast(1) }
            KeyOutput.Enter -> { typeKey(KeyEvent.KEYCODE_ENTER, nowMs); typedWord = "" }
            KeyOutput.None -> Unit
        }
        keyboardPanel.suggestions = if (typedWord.length >= 2) WordSuggestions.suggest(typedWord.lowercase()) else emptyList()
    }

    private fun focused(): ScreenEntity? = screens.firstOrNull { it.id == focusedId }

    /** Text from the virtual keyboard or dictation into the focused field. */
    fun typeText(text: String, nowMs: Long = SystemClock.uptimeMillis()) {
        if (home.open) { home.type(text); return }
        val e = focused() ?: run { showMessage("Pinch a screen first to type into it", nowMs); return }
        if (e.addressEditing) { e.addressBuffer += text; return }
        e.content.text(text)
    }

    private fun typeKey(code: Int, nowMs: Long) {
        val now = SystemClock.uptimeMillis()
        onKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        onKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
    }

    /** Hardware (Bluetooth) or synthesized key events -> Home while it is open, else the focused screen or address bar. */
    fun onKeyEvent(event: KeyEvent) {
        if (home.open) { home.key(event, SystemClock.uptimeMillis()); return }
        val e = focused() ?: return
        if (e.addressEditing) {
            if (event.action != KeyEvent.ACTION_DOWN) return
            when (event.keyCode) {
                KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (e.addressBuffer.isNotBlank()) e.content.navigate(e.addressBuffer)
                    e.addressEditing = false
                }
                KeyEvent.KEYCODE_DEL -> e.addressBuffer = e.addressBuffer.dropLast(1)
                KeyEvent.KEYCODE_ESCAPE -> e.addressEditing = false
                else -> {
                    val c = event.unicodeChar
                    if (c != 0) e.addressBuffer += String(Character.toChars(c))
                }
            }
            return
        }
        e.content.key(event)
    }

    @Volatile private var listening = false

    fun setListening(listening: Boolean, message: String?) {
        this.listening = listening
        // Android dictation needs the microphone: Jarvis lets go of it meanwhile.
        jarvis.setMicPaused(listening)
        if (message != null) showMessage(message, SystemClock.uptimeMillis(), icon = if (listening) "mic" else null)
    }

    // ------------------------------------------------------------------ settings

    // ------------------------------------------------------------------ lens check (DECISIONS 141)

    /** The straight-line grid fills the view (screens hidden) while you slide Lens shape. */
    private var lensCheck = false

    private fun setLensCheck(on: Boolean, nowMs: Long) {
        lensCheck = on
        quick.lensCheck = on
        if (on) { lensGridYaw = headYaw; lensGridOrigin = headPos }
        Log.i(TAG, "Lens check: ${if (on) "on" else "off"} (k1 %.2f, k2 %.2f, view width %.0f)".format(settings.k1, settings.k2, settings.fovDeg))
        if (on) showMessage("Turn your head: slide View width until the grid stays still, then Lens shape until its lines look straight.", nowMs, icon = "lens")
        else showMessage("Saved: view width %.0f°, lens shape %.2f".format(settings.fovDeg, settings.k1), nowMs, icon = "check")
    }

    /**
     * [camLockedVP] = projection x eye x view (sensor) x the camera's orientation: draws something given in the
     * camera's own space (the camera picture, camera-space hand shapes) where the camera saw it (DECISIONS 143).
     * Without position tracking camQ == headQ and this equals the plain head-locked matrix.
     */
    private fun setCamLocked(projection: FloatArray) {
        Matrix.multiplyMM(camTmp, 0, eyeT, 0, rot, 0)
        camQ.toMatrix(camModel)
        Matrix.multiplyMM(view, 0, camTmp, 0, camModel, 0)
        Matrix.multiplyMM(camLockedVP, 0, projection, 0, view, 0)
        // Leave [view] as the world view for anything after this.
        Matrix.multiplyMM(view, 0, eyeT, 0, rot, 0)
        if (headPos != Vec3.ZERO) Matrix.translateM(view, 0, -headPos.x, -headPos.y, -headPos.z)
    }

    /** Evidence, every 5 s: how far the camera's orientation trails the motion sensor (the old view lag). */
    private fun noteViewLag(nowMs: Long) {
        val deg = Math.toDegrees(com.deskvr.core.render.FrameGate.angle(headQ, camQ).toDouble()).toFloat()
        if (deg.isFinite() && deg > viewLagMaxDeg) viewLagMaxDeg = deg
        if (nowMs - viewLagLogMs >= 5000L) {
            if (viewLagLogMs > 0L && arCamera?.running == true) Log.i(TAG, "View lag: camera orientation up to %.1f deg behind the motion sensor (view follows the sensor)".format(viewLagMaxDeg))
            viewLagLogMs = nowMs; viewLagMaxDeg = 0f
        }
    }

    /** Where the lens-check grid was put: straight ahead (level) when it was turned on. */
    private var lensGridYaw = 0f
    private var lensGridOrigin = Vec3.ZERO

    /**
     * Grid fixed in the room (DECISIONS 142): dark backing, then the lines, brighter every few and brightest through
     * the middle. Fixed in the room, not to the head, so turning shows a View width mismatch (the grid slides or
     * stretches against the head) as well as a Lens shape mismatch (lines bow toward the edges).
     */
    private fun drawLensGrid() {
        val lc = com.deskvr.core.render.LensCheck
        val q = com.deskvr.core.math.Quat.fromYaw(lensGridYaw)
        val fwd = q.rotate(Vec3(0f, 0f, -1f)); val right = q.rotate(Vec3.RIGHT)
        val c = lensGridOrigin + fwd * lc.DISTANCE_M
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        draw.solidRect(WorldRect(c + fwd * 0.01f, right, Vec3.UP, lc.EXTENT_M * 2f, lc.EXTENT_M * 2f), LENS_BACK)
        for (l in lc.lines()) {
            val col = when (l.weight) { 2 -> LENS_CENTRE; 1 -> LENS_MAJOR; else -> LENS_MINOR }
            val half = lc.LINE_HALF_M * (if (l.weight == 2) 1.6f else 1f)
            val rect = if (l.vertical) WorldRect(c + right * l.offset, right, Vec3.UP, half, lc.EXTENT_M)
                else WorldRect(c + Vec3.UP * l.offset, right, Vec3.UP, lc.EXTENT_M, half)
            draw.solidRect(rect, col)
        }
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    private fun syncSliders() {
        quick.set("volume", host.mediaVolume())
        quick.set("ipd", settings.ipdMm)
        quick.set("lens", com.deskvr.core.render.LensCheck.shapeOf(settings.k1))
        quick.set("fov", settings.fovDeg)
        quick.set("opacity", settings.passthroughOpacity)
        quick.set("renderScale", settings.renderScale)
    }

    private fun setSlider(id: String, value: Float, persist: Boolean) {
        quick.set(id, value)
        val s = when (id) {
            "volume" -> { host.setMediaVolume(value); settings }
            "ipd" -> settings.copy(ipdMm = value)
            "fov" -> settings.copy(fovDeg = value)
            "lens" -> com.deskvr.core.render.LensCheck.corrections(value).let { c -> settings.copy(k1 = c.k1, k2 = c.k2) }
            "opacity" -> settings.copy(passthroughOpacity = value)
            // Render scale re-creates the eye buffers, so it is only applied on release.
            "renderScale" -> if (persist) settings.copy(renderScale = value) else settings
            else -> settings
        }
        updateSettings(s, persist)
    }

    private fun updateSettings(s: DeskVrSettings, persist: Boolean) {
        val old = settings
        settings = s.clamped()
        if (persist) host.saveSettings(settings)
        if (old.effective().renderScale != settings.effective().renderScale) createEyeTargets()
        if (old.lowPowerMode != settings.lowPowerMode) applyEffectiveSettings()
    }

    private fun applyEffectiveSettings() {
        val eff = settings.effective()
        handTracker.enabled = settings.handTrackingEnabled
        handTracker.targetFps = eff.handTrackingFps
        handTracker.filterMinCutoff = settings.gestures.oneEuroMinCutoff
        handTracker.filterBeta = settings.gestures.oneEuroBeta
        handTracker.filterDCutoff = settings.gestures.oneEuroDCutoff
        hands.values.forEach { it.configure(settings.gestures) }
        grabs.config = settings.gestures
        host.setRefreshRate(eff.refreshHz)
        for (e in screens) applyResolutionAfterResize(e)
    }

    private fun setLowPower(on: Boolean, nowMs: Long) {
        updateSettings(settings.copy(lowPowerMode = on), persist = true)
        createEyeTargets()
        showMessage(if (on) "Low-power mode on" else "Low-power mode off", nowMs)
    }

    // ------------------------------------------------------------------ housekeeping

    /**
     * Short notices become glass toasts low in view. A notice with an action becomes a dialog
     * (two pill buttons) so the action is a big, deliberate target.
     */
    private fun showMessage(text: String, nowMs: Long, actionLabel: String? = null, icon: String? = null, action: (() -> Unit)? = null) {
        if (actionLabel != null && action != null) {
            dialog.placeAt(headYaw, -0.05f, GlassTokens.Layout.dialogDistanceM)
            dialog.show(actionLabel, text, actionLabel, danger = false, cancelLabel = "Not now", onOk = action)
            feedback.panelOpened()
            return
        }
        toasts.show(text, nowMs, icon)
        feedback.toast()
    }

    private fun sourceFor(e: ScreenEntity): String = when {
        e.state.isWeb || e.state.kind == ScreenKind.MEDIA -> e.content.currentUrl.ifBlank { e.state.source }
        else -> e.state.source
    }

    private fun saveLayoutNow() {
        val states = screens.map { it.state.copy(source = sourceFor(it)) }
        host.saveLayout(LayoutCodec.encode(states + parkedPc))
        layoutDirty = false
        lastLayoutSaveMs = SystemClock.uptimeMillis()
    }

    /** One sample of every measured number; called once a second from the GL thread. */
    private fun samplePerf(nowMs: Long) {
        if (nowMs - lastPerfBatteryMs >= 30_000 || lastPerfBatteryMs == 0L) {
            lastPerfBatteryMs = nowMs
            perfBattery = host.battery(); perfTempC = host.batteryTempC()
        }
        perf.tick(nowMs, perfBattery.first, perfBattery.second)
        perf.add("frame rate (fps)", fps.fps)
        perf.add("CPU time per frame (ms)", frameMsAvg)
        if (lastEyesMs > 0L && nowMs > lastEyesMs) {
            eyesPerSec = eyesDrawn * 1000f / (nowMs - lastEyesMs)
            perf.add("eye pictures drawn per second", eyesPerSec)
        }
        lastEyesMs = nowMs; eyesDrawn = 0
        val gpuBusy = phoneLoad.gpuPercent()
        val shownHz = host.displayRefreshHz().let { if (it > 1f) minOf(it, settings.effective().refreshHz.toFloat()) else settings.effective().refreshHz.toFloat() }
        if (!settings.lowPowerMode && dynRes.onSample(nowMs, fps.fps, shownHz.toInt(), gpuBusy, host.thermalStatus())) {
            Log.i(TAG, "Render scale -> ${dynRes.scale} (fps ${fps.fps}, gpu $gpuBusy%, thermal ${host.thermalStatus()})")
            createEyeTargets()
        }
        leftEye?.let { perf.add("eye picture per eye, width (px)", it.width.toFloat()); perf.add("eye picture per eye, height (px)", it.height.toFloat()) }
        perf.add("render scale (%)", currentRenderScale() * 100f)
        if (passthrough.hasFrame) perf.add("camera picture width (px)", passthrough.bufferWidth.toFloat())
        if (screens.any { it.content is PcScreen }) perf.add("PC screens decode budget (Mpix/s)", streamPlanner.budgetPixelsPerSec / 1e6f)
        decoder?.let { perf.add("H.264 decoder capacity reported by the phone (Mpix/s)", it.pixelsPerSec / 1e6f) }
        if (passthrough.hasFrame) perf.add("camera picture age on screen (ms)",
            (SystemClock.elapsedRealtimeNanos() - passthrough.frameTimestampNs) / 1e6f)
        if (handLatencyCount > 0) {
            perf.add("hand tracking, capture to result (ms)", handLatencySumMs / handLatencyCount)
            handLatencySumMs = 0f; handLatencyCount = 0
        }
        if (settings.handTrackingEnabled) perf.add("hand results per second", handTracker.resultFps)
        if (settings.handTrackingEnabled) perf.add("hand model rate allowed now (per second)", handTracker.currentFps(nowMs).toFloat())
        lastHandFrame?.let { perf.add("hand model inference (ms)", it.inferenceMs.toFloat()) }
        perf.add("head sensor rate (Hz)", head.sampleRateHz)
        if (head.lastSampleNs > 0) perf.add("head sample age at sampling (ms)",
            (SystemClock.elapsedRealtimeNanos() - head.lastSampleNs) / 1e6f)
        perf.add("phone CPU use by DeskVR (%)", phoneLoad.cpuPercent())
        perf.add("phone GPU busy (%)", phoneLoad.gpuPercent())
        if (pcApi.configured) {
            pcApi.clock.errorUs?.let { perf.add("network round trip, best (ms)", it * 2 / 1000f) }
            for ((k, v) in pcLoad) perf.add(k, v)
            if (nowMs - lastPcLoadMs >= 5000 && !pcLoadFetching && screens.any { it.content is PcScreen }) {
                lastPcLoadMs = nowMs; pcLoadFetching = true
                Thread {
                    try { pcLoad = pcApi.fetchLoad() } catch (e: Exception) { Log.d(TAG, "PC load: ${e.message}") }
                    finally { pcLoadFetching = false }
                }.start()
            }
        }
        val rt = Runtime.getRuntime()
        perf.add("app memory, Java + native (MB)",
            ((rt.totalMemory() - rt.freeMemory()) + android.os.Debug.getNativeHeapAllocatedSize()) / 1_048_576f)
        perf.add("thermal status (0 none .. 6 shutdown)", lastThermal.toFloat())
        if (!perfTempC.isNaN()) perf.add("battery temperature (C)", perfTempC)
        for (sc in screens) {
            val pc = sc.content as? PcScreen ?: continue
            perf.add("display ${pc.monitor} PC capture to decoded (ms)", pc.videoLatencyMs)
            perf.add("display ${pc.monitor} decode (ms)", pc.videoDecodeMs)
            perf.add("display ${pc.monitor} video fps", pc.videoFps)
            perf.add("display ${pc.monitor} bandwidth (Mbit/s)", pc.videoMbit)
        }
    }

    private fun perfHudLine(): String {
        val mb = perf.stats("app memory, Java + native (MB)")?.max ?: 0f
        val t = if (perfTempC.isNaN()) "-" else String.format(Locale.US, "%.0f C", perfTempC)
        val cam = if (passthrough.hasFrame) String.format(Locale.US, "%.0f",
            (SystemClock.elapsedRealtimeNanos() - passthrough.frameTimestampNs) / 1e6f) else "-"
        val hand = perf.stats("hand tracking, capture to result (ms)")?.median
        return String.format(Locale.US, "camera %s ms  hand e2e %s ms  mem %.0f MB  batt %d%% %s",
            cam, hand?.let { String.format(Locale.US, "%.0f", it) } ?: "-", mb, perfBattery.first, t)
    }

    /**
     * This session's measured performance, as text. Call it only while the GL thread is paused
     * (after GLSurfaceView.onPause), since the numbers are written on that thread.
     */
    fun perfReport(): String = perf.report("DeskVR VR session, ended ${java.util.Date()}")

    // CI only (debug builds, emulator launch check): drives cinema mode, the tabletop and the third-person
    // camera through the dock's own code paths, so a crash in any of them fails the check.
    private var ciFeaturesAtMs = 0L
    private var ciFeatureStep = 0

    @Volatile private var ciMode = false

    fun ciExerciseNewFeatures() {
        ciMode = true
        post { ciFeaturesAtMs = SystemClock.uptimeMillis() + 12_000L; Log.i(TAG, "CI: feature run queued") }
    }

    private fun ciFeatures(nowMs: Long) {
        if (ciFeaturesAtMs == 0L || nowMs < ciFeaturesAtMs) return
        // Home's steps wait longer, so the check has time to photograph each one.
        ciFeaturesAtMs = nowMs + if (ciFeatureStep >= 13) 9000L else 2500L
        Log.i(TAG, "CI: feature step $ciFeatureStep")
        when (ciFeatureStep++) {
            0 -> { recenter(nowMs); if (screens.isEmpty()) spawnScreen(ScreenKind.TEST_PATTERN, "") }
            1 -> onPanelButton(dock, "cinema", nowMs)
            2 -> onPanelButton(dock, "cinema", nowMs)
            3 -> onPanelButton(dock, "tabletop", nowMs)
            4 -> {
                val e = screens.firstOrNull()
                if (e != null && tabletop.open) {
                    val m = tabletop.miniature(e.state).center
                    val ray = Ray(headPos, (m - headPos).normalized())
                    tabletop.hit(ray, screens.map { it.state })?.let { (id, t) ->
                        tabletop.beginDrag(id, ray, t, screens.map { it.state })
                        dragMiniature(Ray(headPos, (m + Vec3(-0.03f, 0f, 0f) - headPos).normalized()))
                        tabletop.endDrag()
                        Log.i(TAG, "CI: tabletop drag moved screen $id to yaw %.2f".format(screens.first { it.id == id }.state.pose.yaw))
                    }
                }
            }
            5 -> onPanelButton(tabletopPanel, "tt.cancel", nowMs)
            6 -> onPanelButton(tabletopPanel, "tt.done", nowMs)
            7 -> onPanelButton(dock, "camera", nowMs)
            8 -> onPanelButton(cameraPanel, "cam.rec", nowMs)
            9, 10 -> Unit
            11 -> onPanelButton(cameraPanel, "cam.rec", nowMs)
            12 -> onPanelButton(dock, "camera", nowMs)
            13 -> onPanelButton(dock, "home", nowMs)
            14 -> onPanelButton(home.bar, "tab.ALL", nowMs)
            15 -> { onPanelButton(home.bar, "next", nowMs); typeText("cam", nowMs) }
            16 -> onPanelButton(home.bar, "tab.OPEN", nowMs)
            17 -> onPanelButton(home.bar, "tab.FILES", nowMs)
            18 -> home.activate(Target.HomeTile(0, false), nowMs) // the first folder: photos
            19 -> home.activate(Target.HomeTile(0, false), nowMs) // its first photo, on a screen of its own
            20 -> { if (!home.open) toggleHome(nowMs); onPanelButton(home.bar, "tab.SETTINGS", nowMs) }
            21 -> onPanelButton(home.panel, "sec.1", nowMs)
            22 -> onPanelButton(home.bar, "tab.OPEN", nowMs)
            23 -> onPanelButton(dock, "home", nowMs)
            else -> { ciFeaturesAtMs = 0L; Log.i(TAG, "CI: feature run done") }
        }
    }

    private fun housekeeping(nowMs: Long) {
        ciFeatures(nowMs)
        if (nowMs - lastPerfMs >= 1000) { lastPerfMs = nowMs; samplePerf(nowMs) }
        if (layoutDirty && nowMs - lastLayoutSaveMs > 3000) saveLayoutNow()
        if (nowMs - lastThermalCheckMs > 1000) {
            lastThermalCheckMs = nowMs
            val status = host.thermalStatus()
            lastThermal = status
            when (ThermalPolicy.actionFor(status, settings.lowPowerMode)) {
                ThermalAction.OFFER_LOW_POWER -> if (lastThermalOffer < status) {
                    lastThermalOffer = status
                    showMessage("Phone is getting hot (${ThermalStatus.name(status)}). Low-power mode lowers the frame rate and turns off glass blur.", nowMs, "Switch to low power") { setLowPower(true, SystemClock.uptimeMillis()) }
                }
                ThermalAction.FORCE_LOW_POWER -> { setLowPower(true, nowMs); showMessage("Phone is very hot. Low-power mode turned on. Consider a break.", nowMs) }
                else -> Unit
            }
        }
        if (settings.perfHud && nowMs - lastHudMs > 500) {
            lastHudMs = nowMs
            val f = lastHandFrame
            hud.warning = lastThermal >= ThermalStatus.MODERATE
            hud.lines = listOf(
                String.format(Locale.US, "%.0f fps  %.0f drawn  %.1f ms cpu", fps.fps, eyesPerSec, frameMsAvg),
                perfHudLine(),
                String.format(Locale.US, "hands %.0f/s  %s ms  %s", handTracker.resultFps, f?.inferenceMs ?: "-", handTracker.source),
                String.format(Locale.US, "head %.0f Hz  %s  thermal %s", head.sampleRateHz, positionLine(), ThermalStatus.name(lastThermal)),
            ) + screens.mapNotNull { (it.content as? PcScreen)?.diagnostics() }
            hud.visible = true
        } else if (!settings.perfHud) hud.visible = false
        if (!settings.perfHud && lastThermal >= ThermalStatus.SEVERE) {
            // Even without the HUD, show a small warning.
            hud.warning = true
            hud.lines = listOf("Phone hot: ${ThermalStatus.name(lastThermal)}")
            hud.visible = true
        }
    }

    // ------------------------------------------------------------------ UI composition (once per frame)

    private fun composeUi(nowMs: Long, dt: Float) {
        val ctx = ui ?: return
        val g = glass ?: return
        val eff = settings.effective()
        ctx.nowMs = nowMs; ctx.dtMs = dt * 1000f
        ctx.uiScale = settings.uiScale; ctx.reduceMotion = settings.reduceMotion; ctx.highContrast = settings.highContrast
        // Blur: off in low power, by setting, or while frames are slow (it comes back after a calm second).
        slowFrames = if (frameMsAvg > 1000f / eff.refreshHz * 1.15f) (slowFrames + 1).coerceAtMost(240) else (slowFrames - 1).coerceAtLeast(0)
        ctx.blur = eff.glassBlur && slowFrames < 60
        g.blurEnabled = ctx.blur; g.highContrast = settings.highContrast
        feedback.volume = settings.uiSoundVolume; feedback.haptics = settings.haptics
        ctx.anim.step(ctx.dtMs, ctx.reduceMotion, nowMs)

        if (nowMs - lastStatusMs > 1000) {
            lastStatusMs = nowMs
            val (pct, charging) = host.battery()
            sysStatus.batteryPct = pct; sysStatus.charging = charging
            sysStatus.clock = android.text.format.DateFormat.format(if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm", System.currentTimeMillis()).toString()
            sysStatus.pcConfigured = pcApi.configured
            sysStatus.pcConnected = home.data.pcOnline || (pcInfo != null && screens.any { it.state.kind == ScreenKind.PC_MONITOR })
            sysStatus.keyboardConnected = host.keyboardConnected()
            sysStatus.thermalWarn = lastThermal >= ThermalStatus.MODERATE
            sysStatus.thermalText = "Phone temperature: ${ThermalStatus.name(lastThermal).lowercase()}"
        }
        dock.homeOpen = home.open
        keyboardPanel.typingInto = home.typingText
        dock.running = screens.map { it.state.kind.name }.toSet()
        dock.passthroughOn = settings.passthroughEnabled && !(home.open && backdrop.target > 0.5f)
        dock.recording = recorder?.isStopping == false && !recordThirdPerson
        dock.dictating = wisprDictating
        dock.cinemaOn = cinema.active
        dock.tabletopOpen = tabletop.open
        dock.cameraPlaced = tpCam.placed
        dock.cameraRecording = recorder?.isStopping == false && recordThirdPerson
        placeObjectPanels(nowMs)
        dock.roomPinsOn = screens.any { it.state.pinned }
        dock.keyboardOpen = keyboardPanel.visible; dock.layoutsOpen = layoutsPanel.visible; dock.environmentsOpen = environmentsPanel.visible; dock.quickSettingsOpen = quick.visible
        // Closing Quick settings ends the lens check, so screens never stay hidden behind the grid.
        if (lensCheck && !quick.visible) setLensCheck(false, nowMs)
        quick.passthroughOn = settings.passthroughEnabled; quick.lowPower = settings.lowPowerMode; quick.refreshHz = eff.refreshHz
        keyboardPanel.listening = listening

        val b = ctx.batch
        b.clear()
        plan = RenderPlan.layers(settings, inEnvironment = envShown() || backdrop.value > 0.5f)
        // World layer: far to near so translucent layers blend in order.
        for (e in screens) {
            e.focusAnim.set(if (e.id == focusedId || screens.size == 1) 1f else 0f)
            e.focusAnim.step(ctx.dtMs, settings.reduceMotion)
            if (e.state.minimized) continue
            e.content.setPanelAspect(e.state.size.aspect)
            if (e.alpha < 0.02f) continue
            val held = Hand.entries.filter { grabs.held(it) == e.id }.map { grabs.machine(it).mode }
            val moving = GrabMode.MOVE in held
            val resizing = GrabMode.RESIZE in held || GrabMode.SCALE in held
            WindowChrome.compose(ctx, e, nowMs, e.id == focusedId, moving, resizing, glow = RenderLayer.HOVER_GLOW in plan)
        }
        home.composeUnder(ctx, hands.values.mapNotNull { it.hoverTarget as? Target.HomeTile }.toSet(), backdrop.value)
        homeEnd = b.vertexCount
        home.composeOver()
        for (p in panels.asReversed()) p.compose(ctx)
        if (RenderLayer.VIRTUAL_HANDS in plan || (RenderLayer.REAL_HANDS_CUTOUT in plan && !passthrough.hasFrame)) {
            HandsGlass.composeVirtualHands(ctx, hands.values.filter { it.present }.map { h ->
                val closeness = (1f - (((h.shape?.pinchRatio ?: 1f) - 0.15f) / 0.6f).coerceIn(0f, 1f))
                HandVisual(h.world, closeness, h.gesture == HandGesture.PINCH, grabs.held(h.hand) != null)
            })
        }
        if (RenderLayer.TOUCH_RIPPLES in plan) HandsGlass.composeRipples(ctx, ripples)
        if (calib.active) {
            val dot = calib.currentDot?.let { (x, y) -> headPos + camQ.rotate(passGeometry().directionFor(x, y)) * 0.6f }
            CalibrationGlass.compose(ctx, dot, calib.instruction, calib.progress(nowMs), headQ)
        }
        worldEnd = b.vertexCount
        // Overlay layer (no depth test): toasts and HUD.
        toasts.compose(ctx, headYaw, headPitch, dt)
        hud.compose(ctx, headYaw, headPitch, dt)
        // Hand cursors (always on while hands are in use): you always see exactly where a pinch will click.
        if (settings.handsActive && settings.handLook != HandLook.OFF) {
            HandsGlass.composeCursors(ctx, hands.values.mapNotNull { h ->
                if (!h.present || h.gesture == HandGesture.FIST || grabs.held(h.hand) != null) return@mapNotNull null
                val r = h.touchRay ?: return@mapNotNull null
                val hit = findHit(h, r, nowMs) ?: return@mapNotNull null
                val closeness = if (h.gesture == HandGesture.PINCH) 1f
                    else (1f - (((h.shape?.pinchRatio ?: 1f) - 0.15f) / 0.6f).coerceIn(0f, 1f))
                // A hair in front of the surface, toward you.
                hit.point - r.direction * 0.004f to closeness
            })
        }
        if (RenderLayer.DEBUG_POINTER in plan) {
            HandsGlass.composeDebugAim(ctx, hands.values.mapNotNull { h ->
                val r = h.touchRay ?: return@mapNotNull null
                findHit(h, r, nowMs)?.point ?: r.at(1.2f)
            })
        }
        b.upload()

        // Passthrough blur for the glass backdrop (one small offscreen pass per new camera frame).
        g.passOpacity = settings.passthroughOpacity
        computePassRect(g.passRect)
        g.updateBlur(passthrough.oesTexture, passthrough.texMatrix, passthrough.frameSerial, passthrough.uprightAspect,
            roomShown())
        // Floor shadows under screens and the dock in the void.
        g.setFloorShadows(screens.take(7).map { floatArrayOf(it.state.pose.center.x, it.state.pose.center.z, it.state.size.widthM * 0.6f, 0.35f) } +
            listOf(floatArrayOf(dock.placement.center.x, dock.placement.center.z, dock.widthM * 0.6f, 0.2f)))
    }

    // ------------------------------------------------------------------ rendering

    private fun render(nowMs: Long) {
        val le = leftEye ?: return; val re = rightEye ?: return
        val s = settings
        val ipd = s.ipdMm / 1000f
        val aspect = le.width.toFloat() / le.height
        EyeGeometry.perspective(s.fovDeg, aspect, 0.05f, 100f, proj)
        headQ.conjugate().toMatrix(rot)
        if (eyesChanged(nowMs, le.width)) for ((i, target) in listOf(le, re).withIndex()) {
            val eyeX = if (i == 0) -ipd / 2f else ipd / 2f
            Matrix.setIdentityM(eyeT, 0)
            Matrix.translateM(eyeT, 0, -eyeX, 0f, 0f)
            Matrix.multiplyMM(view, 0, eyeT, 0, rot, 0)
            if (headPos != Vec3.ZERO) Matrix.translateM(view, 0, -headPos.x, -headPos.y, -headPos.z)
            Matrix.multiplyMM(draw.viewProj, 0, proj, 0, view, 0)
            Matrix.multiplyMM(headLockedVP, 0, proj, 0, eyeT, 0)
            setCamLocked(proj)
            target.bind()
            renderEye(nowMs)
            if (recorder != null) drawRecordingDot(nowMs)
            // Only the eye's colour is used from here on (heat, DECISIONS H1).
            target.invalidateDepth()
        }
        recordFrameIfDue(nowMs)
        mirrorFrameIfDue(nowMs)
        // Distortion pass, side by side.
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, viewW, viewH)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        // Depth and stencil cleared too, though this pass never uses them: an uncleared buffer is read back from
        // memory into the GPU before drawing, and invalidated after it, it is never written out (DECISIONS H1).
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT or GLES30.GL_STENCIL_BUFFER_BIT)
        val (lu, ru) = EyeGeometry.lensCentersU(ipd, host.displayWidthMeters)
        val hOverW = viewH.toFloat() / (viewW / 2f)
        GLES30.glViewport(0, 0, viewW / 2, viewH)
        // Without this the barrel pre-distortion pushed most of each eye's picture off the texture and
        // left a small picture in a thick black border (seen on a Galaxy S23). View size 1 = the eye's
        // horizontal edge reaches the edge of the rendered picture.
        val fill = Optics.fill(s.k1, s.k2, s.viewSize)
        draw.distortionPass(le.texture, lu, s.k1, s.k2, hOverW, fill)
        GLES30.glViewport(viewW / 2, 0, viewW / 2, viewH)
        draw.distortionPass(re.texture, ru, s.k1, s.k2, hOverW, fill)
        GLES30.glInvalidateFramebuffer(GLES30.GL_FRAMEBUFFER, 2, WINDOW_DEPTH_STENCIL, 0)
    }

    /**
     * Would the eye pictures differ from the ones drawn last? Everything [renderEye] draws from must be in
     * here: when adding something new to it, add what it depends on (or make it [always]) too.
     */
    private fun eyesChanged(nowMs: Long, eyeWidth: Int): Boolean {
        val s = settings
        if (s != lastSigSettings) { lastSigSettings = s; settingsSerial++ }
        val g = glass
        val sig = sceneSig.reset()
        val pics = contentSig.reset()
        sig.add(settingsSerial).add(passthrough.hasFrame).add(if (backdrop.value > 0.999f) 0L else passthrough.frameSerial).add(passthrough.oesTexture)
        sig.add(g?.batch?.signature ?: 0L).add(worldEnd).add(homeEnd).add(g?.blurReady == true).add(g?.blurEnabled == true)
        sig.add(camQ.w).add(camQ.x).add(camQ.y).add(camQ.z)
        sig.add(roomFade.roomVisibility).add(backdrop.value).add(home.yaw).add(veil()).add(lensCheck).add(debugMask).add(plan.hashCode())
        var uncounted = false
        for (e in screens) {
            sig.add(e.id).add(e.state.minimized)
            if (e.state.minimized) continue
            val r = e.rect
            sig.add(e.alpha).add(e.spawnProgress(nowMs)).add(e.focusAnim.value).add(e.chromeDistance)
            sig.add(r.center).add(r.right).add(r.up).add(r.halfWidth).add(r.halfHeight)
            val c = e.content
            sig.add(c.contentAspect ?: 0f).add(c.topRowFirst)
            pics.add(c.texture).add(c.frameSerial)
            if (c.frameSerial < 0) uncounted = true
        }
        if (RenderLayer.GAZE_DOT in plan) gazePoint?.let { sig.add(it) }
        for (h in hands.values) {
            sig.add(h.present).add(h.palmProgress).add(grabs.held(h.hand) != null)
            // The hand's outline and the palm ring follow these points.
            if (h.present) h.shown?.let { sig.add(it.xyz) }
        }
        for (m in meshItems) {
            sig.add(m.pinch).add(m.held).add(m.alpha)
            for (j in m.joints) sig.add(j)
        }
        home.sign(sig, pics)
        for ((point, _, progress) in pushRings.values) sig.add(point).add(progress)
        // The room outline glows on a slow pulse and grows as new pieces are scanned (~30 updates a second).
        if (roomOutlineAlpha() > 0.01f) sig.add(nowMs / 33)
        // Moving by themselves: a doorway you lean through, a virtual place, the recording light, the floating camera, the tabletop model.
        val always = uncounted || step.active || (envShown() && backdrop.value <= 0.999f) || recorder != null || tpCam.placed || tabletop.open
        val turn = com.deskvr.core.render.FrameGate.quarterPixelRad(s.fovDeg.toFloat(), eyeWidth)
        val draw = gate.shouldDraw(System.nanoTime(), headQ, headPos, sig.value, pics.value, turn, always)
        if (draw) eyesDrawn++
        return draw
    }

    /** Every screen, into the bound target with [draw]'s current view-projection. */
    private fun drawScreens(nowMs: Long) {
        // Screens: rounded corners, unfocused ones dimmed, new ones scale up from 0.92 and fade in.
        val dimK = GlassTokens.Motion.focusDim
        for (e in screens) {
            if (e.state.minimized || e.alpha < 0.01f) continue
            // A screen that is a doorway is drawn as the doorway (drawStepSky), not as a picture.
            if (step.active && e.id == step.screenId) continue
            // Cinema mode fades the other screens out.
            val p = CubicBezier.STANDARD.ease(e.spawnProgress(nowMs)) * e.alpha
            val r = e.rect
            val scale = if (settings.reduceMotion) 1f else GlassTokens.Motion.panelOpenFromScale + (1f - GlassTokens.Motion.panelOpenFromScale) * p
            val rect = r.copy(halfWidth = r.halfWidth * scale, halfHeight = r.halfHeight * scale)
            val m = com.deskvr.core.ui.UiMetrics.metersPerDp(e.chromeDistance, settings.uiScale)
            val corner = (GlassTokens.Radius.panel * 0.6f * m / (rect.halfHeight * 2f)).coerceIn(0f, 0.2f)
            val k = dimK + (1f - dimK) * e.focusAnim.value
            tint[0] = k; tint[1] = k; tint[2] = k; tint[3] = 1f
            val tex = e.content.texture
            val ca = e.content.contentAspect
            if (tex != 0 && ca != null && kotlin.math.abs(ca - rect.halfWidth / rect.halfHeight) > 0.01f) {
                // Freeform-resized PC screen: keep the picture's shape, bars fill the rest (never stretched).
                val (sx, sy) = ContentFit.scale(rect.halfWidth / rect.halfHeight, ca)
                // The bars are drawn without writing depth. On a curved screen the narrower picture's segments
                // lie a hair in front of or behind the bars' segments, so with depth written the picture lost
                // the depth test in patches that changed every frame and eye: the "flashing" Dylan saw
                // (screen recording 10 Dec: parts of the screen near-black, hard edges, ~27 times a second).
                GLES30.glDepthMask(false)
                draw.solidRect(rect, LETTERBOX_COLOR)
                GLES30.glDepthMask(true)
                draw.texturedRect(rect.copy(halfWidth = rect.halfWidth * sx, halfHeight = rect.halfHeight * sy), tex, alpha = p,
                    vFlip = e.content.topRowFirst, tint = tint)
            } else if (tex != 0) draw.texturedRect(rect, tex, alpha = p, vFlip = e.content.topRowFirst, cornerRadius = corner, tint = tint)
            else draw.solidRect(rect, LOADING_COLOR)
        }
    }

    /** How dark the world behind the screens is: a cinema, or a little while Home is open. */
    private fun veil(): Float = maxOf(cinema.dim, HOME_VEIL * home.fade.value) * (1f - backdrop.value)

    /** The glass layer in the world, with Home's icons and pictures between its plates and what lies on them. */
    private fun drawUi(g: GlassRenderer, rotation: FloatArray) {
        GLES30.glDepthMask(false)
        g.drawBatch(draw.viewProj, rotation, 0, homeEnd)
        home.drawPictures(draw)
        g.drawBatch(draw.viewProj, rotation, homeEnd, worldEnd)
        GLES30.glDepthMask(true)
    }

    private fun renderEye(nowMs: Long) {
        val g = glass
        GLES30.glClearColor(0.02f, 0.025f, 0.035f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        val showPass = settings.passthroughEnabled && passthrough.hasFrame
        val env = envShown()
        val wave = env && roomFade.inTransition
        if (backdrop.value > 0.999f) {
            // Home's own background covers everything: nothing behind it needs drawing.
        } else if (wave) {
            // The wave between your room and the place: your room first (camera, or the void without one),
            // then the place over it wherever the front has brought it, with the front's glow.
            Matrix.invertM(invVP, 0, draw.viewProj, 0)
            if (!passthrough.hasFrame) g?.drawBackground(invVP)
            drawPassthrough(overEnvironment = true)
            envRenderer?.draw(invVP, draw.viewProj)
        } else if (env) {
            // A virtual place instead of your room (behind everything; screens and hands draw over it).
            Matrix.invertM(invVP, 0, draw.viewProj, 0)
            envRenderer?.draw(invVP, draw.viewProj)
            drawPassthrough(env)
        } else {
            if (g != null && (!showPass || settings.passthroughOpacity < 0.99f)) {
                // The void shows when passthrough is off, and behind a partly transparent passthrough.
                Matrix.invertM(invVP, 0, draw.viewProj, 0)
                g.drawBackground(invVP)
            }
            drawPassthrough(env)
        }
        // Step-through doorway / sky, then the glowing outline of your real room over the place (it stays
        // visible inside a doorway too, so you never knock anything over).
        drawStepSky(nowMs)
        if (backdrop.value > 0.003f) {
            Matrix.invertM(invVP, 0, draw.viewProj, 0)
            homeBackdrop.draw(invVP, home.yaw, backdrop.value)
        }
        drawRoomOutline(nowMs)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)

        // Cinema mode and Home: the room or place around you darkens (a dark veil over everything behind the screens).
        val veil = veil()
        if (veil > 0.003f) {
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            CINEMA_VEIL[3] = veil
            draw.solidRect(WorldRect(Vec3(0f, 0f, -10f), Vec3.RIGHT, Vec3.UP, 40f, 40f), CINEMA_VEIL, headLockedVP)
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        }
        if (lensCheck && !recordingPass) drawLensGrid() else drawScreens(nowMs)
        drawPushRings()
        // Hands are drawn AFTER the screens, so your hand is always in front of a screen (Dylan, 10 Dec: "my
        // hand should always be in front of the monitors"). The ghost hand is see-through, so the screen's
        // picture still shows through it; nothing cuts a hole in the screen.
        // Glass UI world layer (menu, panels, window bars): depth-tested without depth writes.
        if (g != null) {
            drawUi(g, rot)
        }
        // The floating camera sits in the room (a screen can hide it); the tabletop model floats in front.
        if (tpCam.placed && (!recordingPass || mirrorPass)) drawCameraObject(nowMs)
        if (tabletop.open) drawTabletop(nowMs)
        // Your hand over the screens AND the menu and panels (10 Dec recording: the app menu was drawn over
        // his hand). No depth test, so nothing can hide it. Hands in front is a hard rule (Dylan: without it
        // he can't see where he is clicking).
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        drawRealHands()
        // Overlay (hand cursors, toasts, HUD) on top of everything, hands included.
        if (g != null) {
            GLES30.glDepthMask(false)
            g.drawBatch(draw.viewProj, rot, worldEnd, g.batch.vertexCount)
            GLES30.glDepthMask(true)
        }
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        // Keyboard-and-mouse mode: a small ring where you look ("select" acts there).
        if (RenderLayer.GAZE_DOT in plan) {
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            val fwd = headQ.forward()
            val p = gazePoint ?: (headPos + fwd * 1.5f)
            val d = (p - headPos).length().coerceAtLeast(0.3f)
            draw.ring(p - fwd * 0.01f, headQ.rotate(Vec3.RIGHT), headQ.rotate(Vec3.UP), 0.006f * d, 0.0018f * d, 1f, GAZE_COLOR)
        }
        // Recenter progress ring around an open palm.
        for (h in hands.values) {
            if (h.palmProgress <= 0.02f) continue
            val pc = h.palmCenter() ?: continue
            val toHead = (-pc).normalized()
            val right = Vec3.UP.cross(toHead).normalized()
            val up = toHead.cross(right)
            draw.ring(pc + toHead * 0.02f, right, up, 0.06f, 0.008f, h.palmProgress, FOCUS_COLOR)
        }
    }

    // ------------------------------------------------------------------ giant mode (21 Dec, DECISIONS GM1-GM3)

    /** Both hands pinching empty air: spread to grow every screen, squeeze to shrink them (Quest-style world scaling). */
    private fun updateGiant(nowMs: Long, dt: Float) {
        val l = hands.getValue(Hand.LEFT); val r = hands.getValue(Hand.RIGHT)
        val both = Hand.LEFT in airPinch && Hand.RIGHT in airPinch && l.present && r.present &&
            !cinema.visible && !tabletop.open && !step.active && !lensCheck && !home.open
        val wasGesturing = giant.gesturing
        if (giant.update(if (both) l.palmCenter() else null, if (both) r.palmCenter() else null)) {
            feedback.grab()
            Log.i(TAG, "Giant mode: both hands pinched the air (from ${giant.label()})")
        }
        if (wasGesturing && !giant.gesturing) {
            feedback.release()
            Log.i(TAG, "Giant mode: let go at ${giant.label()} (x%.2f)".format(giant.target))
            if (nowMs - giantToastMs > 1500L) {
                giantToastMs = nowMs
                showMessage(if (giant.target == 1f) "Screens back to normal size"
                    else "Giant mode: ${giant.label()}. Pinch the air with both hands to change it, or recenter for normal.", nowMs, icon = "maximize")
            }
        }
        giant.step(dt * 1000f, settings.reduceMotion)
        for (e in screens) e.giant = giant
    }

    // ------------------------------------------------------------------ step-through screens (21 Dec, DECISIONS ST1-ST5)

    /** Rotation only: show the "Step out" button once the doorway closing dialog has gone. */
    private var stepOutPromptDue = false

    /** Position tracking is running, so leaning in and out can be seen (else buttons step you in and out). */
    private fun leanTracked(): Boolean = arCamera?.let { it.running && it.trackingState == "tracking" } == true

    /** An open hand pushed into a screen's picture and held there opens it into a doorway. */
    private fun updatePushes(nowMs: Long) {
        pushRings.clear()
        val blocked = cinema.visible || tabletop.open || step.active || giant.gesturing || lensCheck || home.open || calib.active
        for (h in hands.values) {
            val det = pushes.getValue(h.hand)
            val ray = h.palmRay
            val free = h.present && !h.touch.active && grabs.held(h.hand) == null && !h.web.isActive && !h.twoFinger.active
            if (blocked || !free || ray == null) { det.reset(); continue }
            val hit = findHit(null, ray, nowMs)
            val sp = hit?.target as? Target.ScreenPart
            val e = sp?.takeIf { it.part is ChromeHit.Content }?.entity
            val palm = h.palmCenter()
            val atSurface = e != null && palm != null && com.deskvr.core.screens.palmAtSurface(palm, e.rect)
            val fired = det.update(nowMs, h.gesture == HandGesture.OPEN, e?.id, h.reach, atSurface)
            if (det.targetId != null && hit != null && e != null) pushRings[h.hand] = Triple(hit.point, e.rect.normal, det.progress)
            if (fired != null) screens.firstOrNull { it.id == fired }?.let { openDoorway(it, nowMs) }
        }
    }

    private fun openDoorway(e: ScreenEntity, nowMs: Long) {
        step.open(e.id, e.rect, headPos, e.content.contentAspect ?: e.state.size.aspect)
        pushes.values.forEach { it.reset() }
        focus(e)
        feedback.panelOpened()
        Log.i(TAG, "Step-through: screen ${e.id} (${e.state.kind}) opens into a doorway, sky ${step.skyMode}, lean ${if (leanTracked()) "tracked" else "by button"}")
        if (leanTracked()) showMessage("Lean through the doorway to step inside. Lean back out and it shrinks to a window.", nowMs, icon = "maximize")
    }

    private fun updateStepThrough(nowMs: Long, dt: Float) {
        step.screenId?.let { id -> if (screens.none { it.id == id }) step.reset() }
        val e = step.screenId?.let { id -> screens.firstOrNull { it.id == id } }
        if (e != null) step.pictureAspect(e.content.contentAspect ?: e.state.size.aspect)
        val tracked = leanTracked()
        when (step.step(dt * 1000f, headPos, tracked, settings.reduceMotion)) {
            com.deskvr.core.screens.StepThrough.Event.OPENED -> if (!tracked) {
                // Rotation only: no lean to see, so a button takes you through.
                showMessage("The doorway is open. Step inside?", nowMs, actionLabel = "Step in", icon = "maximize") { post { step.stepIn(); feedback.placeEnter(); stepOutPromptDue = true } }
            }
            com.deskvr.core.screens.StepThrough.Event.STEPPED_IN -> {
                feedback.placeEnter()
                Log.i(TAG, "Step-through: inside (${step.skyMode})")
            }
            com.deskvr.core.screens.StepThrough.Event.STEPPED_OUT -> { feedback.placeLeave(); Log.i(TAG, "Step-through: leaned back out, shrinking") }
            com.deskvr.core.screens.StepThrough.Event.CLOSED -> Log.i(TAG, "Step-through: back to a window")
            com.deskvr.core.screens.StepThrough.Event.NONE -> Unit
        }
        if (stepOutPromptDue && step.inside && !dialog.visible) {
            // Without leaning, the way out is a button (or recenter).
            stepOutPromptDue = false
            showMessage("You're inside the screen.", nowMs, actionLabel = "Step out", icon = "maximize") { post { step.stepOut(); feedback.placeLeave() } }
        }
        if (!step.inside) stepOutPromptDue = false
        val others = step.othersAlpha()
        for (s in screens) {
            s.stepRect = if (step.active && s.id == step.screenId) step.rectFor(s.id, s.baseRect) else null
            if (step.active && s.id != step.screenId) s.alpha *= others
        }
    }

    /** The doorway (or the whole sky, once inside): drawn over your room or place, under the screens and hands. */
    private fun drawStepSky(nowMs: Long) {
        if (!step.active) return
        val e = screens.firstOrNull { it.id == step.screenId } ?: return
        val r = skyRenderer ?: return
        Matrix.invertM(invVP, 0, draw.viewProj, 0)
        r.draw(invVP, e.rect, step.inside, step.skyMode, e.content.contentAspect ?: e.state.size.aspect,
            e.content.texture, e.content.topRowFirst, 1f, (nowMs % 600_000L) / 1000f)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
    }

    /** The ring that fills while an open hand is held pushed into a screen. */
    private fun drawPushRings() {
        for ((_, ring) in pushRings) {
            val (point, n, progress) = ring
            if (progress <= 0.02f) continue
            val right = Vec3.UP.cross(n).let { if (it.length() < 1e-4f) Vec3.RIGHT else it.normalized() }
            val up = n.cross(right).normalized()
            draw.ring(point + n * 0.01f, right, up, 0.07f, 0.010f, progress, FOCUS_COLOR)
        }
    }

    // ------------------------------------------------------------------ your room, rebuilt (21 Dec, DECISIONS RR1-RR4)

    /** ARCore looks for your floor, desk and walls (and measures depth) only while a place hides your room. */
    private fun updateRoomScan(nowMs: Long) {
        val ar = arCamera
        if (ar !== roomHooked) {
            roomHooked = ar
            ar?.onRoomSurfaces = { list -> roomOutline.setSurfaces(list) }
            ar?.onRoomPoints = { pts, eye -> roomOutline.addPoints(pts, eye, SystemClock.uptimeMillis()) }
        }
        val want = settings.roomOutline && (roomFade.environment.isVirtual || step.active)
        if (ar != null && ar.roomScanWanted != want) ar.roomScanWanted = want
        if (want && nowMs - lastRoomLogMs > 10_000L) {
            lastRoomLogMs = nowMs
            Log.i(TAG, "Room outline: ${roomOutline.surfaceCount} surfaces, ${roomOutline.solidVoxelCount} boxes, " +
                "depth ${when (ar?.depthSupported) { true -> "on"; false -> "not on this phone"; null -> "?" }}, ARCore ${ar?.trackingState ?: "off"}")
        }
    }

    private fun roomOutlineAlpha(): Float {
        if (!settings.roomOutline) return 0f
        val inPlace = if (envShown()) 1f - roomFade.roomVisibility else 0f
        return maxOf(inPlace, if (step.inside) 1f else 0f, backdrop.value).coerceIn(0f, 1f)
    }

    private fun drawRoomOutline(nowMs: Long) {
        val r = roomRenderer ?: return
        val a = roomOutlineAlpha()
        if (a <= 0.01f) return
        if (!com.deskvr.room.RoomOutlineRenderer.arToWorldMatrix({ positionFusion.arToWorld(it) }, arToWorldM)) return
        r.draw(roomOutline, draw.viewProj, arToWorldM, a, (nowMs % 600_000L) / 1000f)
    }

    // ------------------------------------------------------------------ cinema mode (DECISIONS 124)

    /** Screen [e] into the big cinema screen, or back out if it already is. */
    private fun toggleCinema(e: ScreenEntity, nowMs: Long) {
        if (cinema.active) { leaveCinema(nowMs); return }
        if (tabletop.open) closeTabletop(commit = true, nowMs = nowMs)
        cinema.enter(e.id, screens.map { it.state }, headYaw, headPos)
        focus(e)
        feedback.panelOpened()
        Log.i(TAG, "Cinema: screen ${e.id} (${e.state.kind}) ${"%.0f".format(com.deskvr.core.screens.CinemaMode.widthDeg())} degrees wide")
        showMessage("Cinema mode. Pinch the screen's title bar or the dock's film button to come back.", nowMs, icon = "film")
    }

    private fun leaveCinema(nowMs: Long) {
        val back = cinema.exit(screens.map { it.state })
        for (st in back) screens.firstOrNull { it.id == st.id }?.let { it.state = st }
        if (back.isNotEmpty()) layoutDirty = true
        feedback.panelClosed()
        Log.i(TAG, "Cinema: left (${back.size} screen(s) put back)")
        showMessage("Screens back where they were", nowMs, icon = "film")
    }

    /** Per frame: sweep animation, and where each screen is drawn and how visible it is. */
    private fun updateCinema(dt: Float) {
        if (cinema.active && screens.none { it.id == cinema.screenId }) cinema.reset()
        cinema.step(dt * 1000f, settings.reduceMotion)
        for (e in screens) {
            if (!cinema.visible) {
                e.cinemaRect = null; e.cinemaChromeDistance = null; e.alpha = 1f; e.inCinema = false
                continue
            }
            val aspect = e.content.contentAspect ?: e.state.size.aspect
            e.cinemaRect = cinema.rectFor(e.id, e.state.rect, aspect)
            e.cinemaChromeDistance = if (e.cinemaRect != null) cinema.chromeDistance(e.id, e.state.pose.distance) else null
            e.alpha = cinema.alphaOf(e.id)
            e.inCinema = cinema.screenId == e.id
        }
    }

    // ------------------------------------------------------------------ tabletop world (DECISIONS 125)

    /** Opens the model: over the palm of [h] (palm-up gesture), or floating in front of you (dock). */
    private fun openTabletop(h: HandRuntime?, nowMs: Long) {
        home.close()
        if (cinema.active) leaveCinema(nowMs)
        val states = screens.map { it.state }
        if (states.none { !it.minimized }) { showMessage("Open a screen first, then move it on the tabletop", nowMs, icon = "alert"); return }
        val palm = h?.palmCenter()
        val at = if (palm != null) palm + Vec3.UP * com.deskvr.core.screens.Tabletop.ABOVE_PALM_M
            else headPos + Quat.fromYaw(headYaw).rotate(Vec3(0f, -0.22f, -0.48f))
        tabletop.show(at, headPos, states, fromHand = palm != null)
        tabletopHand = if (palm != null) h?.hand else null
        tabletopHandSeenMs = nowMs
        refreshSceneList()
        tabletopPanel.hint = if (palm != null) "Pinch a little screen with your other hand and drag it. Close this hand to keep it."
            else "Pinch a little screen and drag it. Press Done to keep it."
        tabletopPanel.visible = true
        feedback.panelOpened()
        Log.i(TAG, "Tabletop: open (${if (palm != null) "palm ${h?.hand?.name}" else "dock"}), scale 1:${"%.0f".format(1f / tabletop.scale)}")
    }

    private fun closeTabletop(commit: Boolean, nowMs: Long) {
        if (!tabletop.open) return
        if (!commit) undoTabletopMoves(nowMs)
        for (h in hands.values) if (h.touching?.target is Target.Miniature) { h.touch.cancel(); h.touching = null }
        tabletop.close()
        tabletopHand = null
        tabletopPanel.visible = false
        layoutDirty = true
        feedback.panelClosed()
        Log.i(TAG, "Tabletop: closed (${if (commit) "kept" else "undone"})")
        if (commit) showMessage("Layout kept", nowMs, icon = "check")
    }

    /** Puts every screen back where it was when the model opened (or since the last layout opened there). */
    private fun undoTabletopMoves(nowMs: Long) {
        val before = tabletop.before.associateBy { it.id }
        for (e in screens) before[e.id]?.let { b ->
            val sizeChanged = e.state.size != b.size
            e.state = e.state.copy(pose = b.pose, size = b.size, curved = b.curved, minimized = b.minimized)
            if (sizeChanged) applyResolutionAfterResize(e)
        }
        layoutDirty = true
        showMessage("Moves undone", nowMs, icon = "back")
    }

    private fun dragMiniature(ray: Ray) {
        val (id, pose) = tabletop.dragTo(ray) ?: return
        screens.firstOrNull { it.id == id }?.let { it.state = it.state.copy(pose = pose); layoutDirty = true }
    }

    /** Per frame: the model follows the summoning palm; closing that hand keeps the layout. */
    private fun updateTabletop(nowMs: Long) {
        if (!tabletop.open) return
        val h = tabletopHand?.let { hands[it] } ?: return
        if (h.present) {
            tabletopHandSeenMs = nowMs
            if (h.gesture == HandGesture.FIST && tabletop.draggingId == null) {
                Log.i(TAG, "Tabletop: hand closed")
                closeTabletop(commit = true, nowMs = nowMs)
                return
            }
            if (h.gesture == HandGesture.PALM || h.gesture == HandGesture.OPEN)
                h.palmCenter()?.let { tabletop.follow(it + Vec3.UP * com.deskvr.core.screens.Tabletop.ABOVE_PALM_M, 0.25f) }
        } else if (nowMs - tabletopHandSeenMs > 1200L) {
            // The hand dropped out of view: leave the model floating (Done or a dock press closes it).
            tabletop.detach(); tabletopHand = null
            tabletopPanel.hint = "Pinch a little screen and drag it. Press Done to keep it."
        }
    }

    /** The tabletop's buttons under the model, and the camera's under the camera, facing you. */
    private fun placeObjectPanels(nowMs: Long) {
        if (tabletop.open) {
            val below = tabletop.center + Vec3(0f, -0.13f, 0f)
            // Panels are placed around the starting point, like the dock.
            val p = ScreenPose.fromPoint(below)
            tabletopPanel.placeAt(p.yaw, p.pitch, p.distance)
        }
        if (tpCam.placed) {
            val below = tpCam.position + Vec3(0f, -0.15f, 0f)
            val p = ScreenPose.fromPoint(below)
            cameraPanel.placeAt(p.yaw, p.pitch, p.distance.coerceAtLeast(0.45f))
            val rec = recorder
            cameraPanel.recording = rec != null && recordThirdPerson && !rec.isStopping
            cameraPanel.recordingText = if (cameraPanel.recording && rec != null) RecordingSpec.elapsedText(nowMs - rec.startedAtMs) else ""
            cameraPanel.framingLabel = tpCam.framing.label
            cameraPanel.lensLabel = tpCam.lens.label
        }
    }

    /** The model: a soft table disc, you as a small dot, and every screen as a live miniature where it really is. */
    private fun drawTabletop(nowMs: Long) {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        val c = tabletop.center
        val floor = tabletop.toModel(headPos + Vec3(0f, -0.6f, 0f))
        val radius = (com.deskvr.core.screens.Tabletop.MAX_MODEL_RADIUS_M * 1.15f)
        val flatUp = Vec3(0f, 0f, -1f)
        draw.disc(floor, Vec3.RIGHT, flatUp, radius, TABLE_COLOR)
        draw.ring(floor, Vec3.RIGHT, flatUp, radius, 0.003f, 1f, TABLE_RING)
        // You: a small bright dot with a short line toward where you face.
        val eye = headPos
        val toEye = (eye - c).normalized()
        val right = Vec3.UP.cross(toEye).normalized().let { if (it == Vec3.ZERO) Vec3.RIGHT else it }
        draw.disc(c, right, toEye.cross(right), 0.009f, YOU_COLOR)
        draw.lines(listOf(c, c + headQ.forward().let { Vec3(it.x, 0f, it.z).normalized() } * 0.03f), YOU_COLOR, 4f)
        val hovered = hands.values.mapNotNull { (it.hoverTarget as? Target.Miniature)?.id }.toSet()
        for (e in screens) {
            if (e.state.minimized) continue
            val r = tabletop.miniature(e.state)
            val lit = e.id == tabletop.draggingId || e.id in hovered
            val pad = if (lit) 0.004f else 0.002f
            draw.solidRect(r.copy(halfWidth = r.halfWidth + pad, halfHeight = r.halfHeight + pad), if (lit) MINI_HOVER else MINI_FRAME)
            val tex = e.content.texture
            if (tex != 0) draw.texturedRect(r, tex, alpha = 0.97f, vFlip = e.content.topRowFirst)
            else draw.solidRect(r, LOADING_COLOR)
        }
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    // ------------------------------------------------------------------ third-person camera (DECISIONS 126)

    private fun placeCamera(nowMs: Long) {
        tpCam.placeDefault(headPos, headYaw)
        cameraPanel.visible = true
        feedback.panelOpened()
        Log.i(TAG, "Camera: placed at ${tpCam.position}")
        showMessage("Camera placed behind your right shoulder. Pinch it to move it; Record is under it.", nowMs, icon = "camera3p")
    }

    private fun removeCamera(nowMs: Long) {
        if (recorder != null && recordThirdPerson) stopRecording("camera removed")
        for (h in hands.values) if (h.touching?.target == Target.CameraBody) { h.touch.cancel(); h.touching = null }
        cameraDrag = null
        tpCam.remove()
        cameraPanel.visible = false
        roomPano.release()
        feedback.panelClosed()
        Log.i(TAG, "Camera: removed")
        showMessage("Camera removed", nowMs, icon = "close")
    }

    /** Per frame: aim the camera, and paint what you see of your room into its backdrop. */
    private fun updateThirdPersonCamera(dt: Float) {
        if (!tpCam.placed) return
        val shown = screens.filter { !it.state.minimized && it.alpha > 0.5f }
        val centre = if (shown.isEmpty()) null else shown.fold(Vec3.ZERO) { a, e -> a + e.rect.center } / shown.size.toFloat()
        tpCam.update(tpCam.aimPoint(headPos, centre), dt)
        // Your room for the camera's backdrop: only while the camera picture shows your room (not a place).
        if (passthrough.hasFrame && !envShown()) {
            val pr = FloatArray(4).also { computePassRect(it) }
            roomPano.capture(draw, passthrough.oesTexture, passthrough.texMatrix,
                WorldRect(Vec3(pr[0], pr[1], -20f), Vec3.RIGHT, Vec3.UP, pr[2] / 2f, pr[3] / 2f), camQ)
        }
    }

    /** The camera you see in the room: a small dark camera pointing at you, its light red while it records. */
    private fun drawCameraObject(nowMs: Long) {
        val r = solidRenderer ?: return
        cameraModel.build(tpCam.position, tpCam.forward)
        r.draw(cameraModel.body, draw.viewProj, CAMERA_BODY, gloss = 0.4f)
        val rec = recorder
        val col = if (rec != null && recordThirdPerson && !rec.isStopping) {
            val a = 0.75f + 0.25f * kotlin.math.sin((nowMs - rec.startedAtMs) / 300f)
            floatArrayOf(RECORD_COLOR[0], RECORD_COLOR[1], RECORD_COLOR[2], a)
        } else CAMERA_LIGHT_OFF
        r.draw(cameraModel.light, draw.viewProj, col, gloss = 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    /**
     * The third-person picture, into the bound framebuffer: the place (or your room's backdrop), your screens
     * and panels, you (head, goggles and shoulders) and your hands, seen from the floating camera.
     */
    private fun renderThirdPerson(nowMs: Long, aspect: Float) {
        val g = glass
        EyeGeometry.perspective(tpCam.verticalFovDeg(aspect), aspect, 0.05f, 100f, recProj)
        tpCam.viewMatrix(tpView)
        Matrix.multiplyMM(draw.viewProj, 0, recProj, 0, tpView, 0)
        System.arraycopy(tpView, 0, tpRot, 0, 16); tpRot[12] = 0f; tpRot[13] = 0f; tpRot[14] = 0f
        Matrix.invertM(tpInv, 0, draw.viewProj, 0)
        GLES30.glClearColor(0.02f, 0.025f, 0.035f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        if (envShown() && !roomFade.inTransition) envRenderer?.draw(tpInv, draw.viewProj)
        else {
            g?.drawBackground(tpInv)
            roomPano.draw(tpInv)
            if (envShown()) envRenderer?.draw(tpInv, draw.viewProj)   // the wave, over your room
        }
        homeBackdrop.draw(tpInv, home.yaw, backdrop.value)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        drawScreens(nowMs)
        if (g != null) {
            drawUi(g, tpRot)
        }
        if (tabletop.open) drawTabletop(nowMs)
        // You: built from the head tracking (the phone can't film you), then your hands always in front.
        val r = solidRenderer
        if (r != null) {
            val nowNs = System.nanoTime()
            val dtSec = if (avatarBuiltNs == 0L) 1f / 30f else ((nowNs - avatarBuiltNs) / 1e9f).coerceIn(0.001f, 0.2f)
            avatarBuiltNs = nowNs
            avatar.build(headPos, headQ, dtSec)
            if (avatar.built) {
                r.draw(avatar.skin, draw.viewProj, AVATAR_SKIN, fadeY = avatar.fadeY)
                r.draw(avatar.goggles, draw.viewProj, AVATAR_GOGGLES, gloss = 1f)
            }
        }
        handMeshRenderer?.let { hr ->
            val items = meshItems
            hr.draw(items, draw.viewProj)
        }
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    // ------------------------------------------------------------------ recording (first-person video)

    /**
     * Dock "Record" (your own eye view) or the camera's Record (third person): starts a recording, or stops
     * the one running. One recording at a time. GL thread.
     */
    private fun toggleRecording(nowMs: Long, thirdPerson: Boolean) {
        val running = recorder
        if (running != null) {
            if (recordThirdPerson != thirdPerson && !running.isStopping) {
                showMessage(if (recordThirdPerson) "The camera is recording. Stop it first." else "\"Record what you see\" is running. Stop it first.", nowMs, icon = "alert")
                return
            }
            stopRecording("stopped"); return
        }
        if (thirdPerson && !tpCam.placed) tpCam.placeDefault(headPos, headYaw)
        releaseEncoderSurface()
        val withMic = ViewRecorder.micAllowed(context)
        // Two apps can't both own the microphone on many phones: Jarvis listens through the recording's.
        if (withMic) jarvis.useRecordingMic(true)
        val rec = try { ViewRecorder.create(context, withMic, audioTap = { b, n -> jarvis.feedRecordingAudio(b, n) }) } catch (e: Exception) {
            jarvis.useRecordingMic(false)
            Log.e(TAG, "Recording didn't start", e)
            showMessage("Couldn't start recording: ${e.message}", nowMs, icon = "alert"); return
        }
        val surf = try { EncoderSurface(rec.inputSurface) } catch (e: Exception) {
            Log.e(TAG, "Encoder surface refused", e)
            rec.onFinished = { _, _ -> }
            rec.stop()
            jarvis.useRecordingMic(false)
            showMessage("Couldn't start recording: this phone's graphics refused the video surface.", nowMs, icon = "alert"); return
        }
        rec.onFinished = { uri, why ->
            // Background thread. The EGL surface is released on the GL thread.
            jarvis.useRecordingMic(false)
            post {
                if (recorder === rec) recorder = null
                releaseEncoderSurface()
                val now = SystemClock.uptimeMillis()
                val len = RecordingSpec.elapsedText(now - rec.startedAtMs)
                if (uri != null) showMessage("Recording saved ($len): Gallery, Movies/DeskVR", now, icon = "check")
                else showMessage("Recording not saved: $why", now, icon = "alert")
            }
        }
        synchronized(recordLock) { recorder = rec; encoderSurface = surf; recordThirdPerson = thirdPerson }
        recordPacer.reset()
        if (!rec.hasAudio) jarvis.useRecordingMic(false)
        Log.i(TAG, "Recording ${rec.width}x${rec.height}, sound=${rec.hasAudio} -> ${rec.fileName}")
        feedback.click()
        Log.i(TAG, "Recording view: ${if (thirdPerson) "third-person camera" else "your eyes"}")
        val what = if (thirdPerson) "Recording from the camera" else "Recording what you see"
        showMessage(if (rec.hasAudio) "$what, with the microphone" else "$what (no sound: microphone not allowed)", nowMs, icon = "record")
    }

    /** Ends a recording, from any thread (VrActivity calls it when VR pauses). The file finishes in the background. */
    fun stopRecording(reason: String) {
        val rec = synchronized(recordLock) { recorder } ?: return
        if (rec.isStopping) return
        Log.i(TAG, "Recording ending: $reason")
        synchronized(recordLock) { rec.stop() }
    }

    private fun releaseEncoderSurface() {
        val surf = synchronized(recordLock) { encoderSurface.also { encoderSurface = null } } ?: return
        try { surf.release() } catch (e: Exception) { Log.w(TAG, "encoder surface release", e) }
    }

    /**
     * Draws the recording view, 30 times a second: the same scene from between the eyes (no eye
     * offset, no lens distortion), 16:9, as wide as the camera picture fills.
     */
    private fun recordFrameIfDue(nowMs: Long) {
        val rec = recorder ?: return
        val nowNs = System.nanoTime()
        if (rec.isStopping || !recordPacer.due(nowNs)) return
        synchronized(recordLock) {
            val surf = encoderSurface ?: return
            if (rec.isStopping) return
            if (recordThirdPerson) {
                val ok = surf.frame(nowNs) {
                    GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                    GLES30.glViewport(0, 0, rec.width, rec.height)
                    recordingPass = true
                    try { renderThirdPerson(nowMs, rec.width.toFloat() / rec.height) } finally { recordingPass = false }
                }
                if (!ok) { Log.e(TAG, "Encoder surface stopped taking frames"); rec.stop() }
                return
            }
            setFirstPersonView(rec.width, rec.height)
            val ok = surf.frame(nowNs) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                GLES30.glViewport(0, 0, rec.width, rec.height)
                recordingPass = true
                try { renderEye(nowMs) } finally { recordingPass = false }
            }
            if (!ok) { Log.e(TAG, "Encoder surface stopped taking frames"); rec.stop() }
        }
    }

    /**
     * Matrices for the single first-person view (recording and the PC's "VR view"): from between the eyes,
     * no lens distortion, as wide as the camera picture fills (R3).
     */
    private fun setFirstPersonView(width: Int, height: Int) {
        computePassRect(recPassRect)
        val hfov = RecordingSpec.horizontalFovDeg(roomShown(), recPassRect[2], recPassRect[3], recPassRect[0], recPassRect[1], 20f)
        EyeGeometry.perspective(RecordingSpec.verticalFovDeg(hfov), width.toFloat() / height, 0.05f, 100f, recProj)
        Matrix.setIdentityM(eyeT, 0)
        Matrix.multiplyMM(view, 0, eyeT, 0, rot, 0)
        if (headPos != Vec3.ZERO) Matrix.translateM(view, 0, -headPos.x, -headPos.y, -headPos.z)
        Matrix.multiplyMM(draw.viewProj, 0, recProj, 0, view, 0)
        Matrix.multiplyMM(headLockedVP, 0, recProj, 0, eyeT, 0)
        setCamLocked(recProj)
    }

    /**
     * "Show VR view" (MV1): while the PC's window is open, draws the same first-person view as the
     * recording into the PC link's encoder, at the rate the PC asked for (30 a second).
     */
    private fun mirrorFrameIfDue(nowMs: Long) {
        mirror.ensureConnected()
        when (mirror.ensureEncoder()) {
            1 -> { mirrorPacer = FramePacer(mirror.running?.fps ?: 30); showMessage("Your view is showing on the PC", nowMs, icon = "pcLink") }
            -1 -> showMessage("Your view stopped showing on the PC", nowMs, icon = "pcLink")
        }
        if (mirror.running == null) return
        val nowNs = System.nanoTime()
        if (!mirrorPacer.due(nowNs)) return
        val surf = mirror.surfaceIfReady() ?: return
        val w = mirror.width; val h = mirror.height
        setFirstPersonView(w, h)
        val ok = surf.frame(nowNs) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, w, h)
            recordingPass = true; mirrorPass = true
            try { renderEye(nowMs) } finally { recordingPass = false; mirrorPass = false }
        }
        if (!ok) { Log.e(TAG, "PC view: encoder surface stopped taking frames"); mirror.failed() }
    }

    /** A small red dot near the top left of your view while recording (not in the video itself). */
    private fun drawRecordingDot(nowMs: Long) {
        val rec = recorder ?: return
        if (rec.isStopping) return
        // Gently pulses, like a camera's tally light.
        val a = 0.75f + 0.25f * kotlin.math.sin((nowMs - rec.startedAtMs) / 300f)
        val col = floatArrayOf(RECORD_COLOR[0], RECORD_COLOR[1], RECORD_COLOR[2], a)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        val p = headPos + headQ.rotate(Vec3(-0.17f, 0.13f, -1f))
        draw.disc(p, headQ.rotate(Vec3.RIGHT), headQ.rotate(Vec3.UP), 0.008f, col)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    /** Where the passthrough quad sits in head space (used by glass to sample the blurred camera). */
    private fun computePassRect(out: FloatArray) {
        val s = settings
        val d = cameraDescription
        val hfov = d?.rawIntrinsics?.rotated(passthrough.rotationDegrees)?.horizontalFovDeg ?: 70f
        val dist = 20f
        val w = 2f * dist * tan(Math.toRadians(hfov / 2.0)).toFloat() * s.passthroughZoom
        val h = w / passthrough.uprightAspect
        out[0] = s.passthroughOffsetX * w; out[1] = s.passthroughOffsetY * h; out[2] = w; out[3] = h
    }

    /** The environment is drawn this frame (chosen, baked, and not completely faded out). */
    private fun envShown() = roomFade.environmentVisible && envRenderer?.ready == true

    /** Your real room is what you mainly see (for glass blur and the recording's field of view). */
    private fun roomShown() = settings.passthroughEnabled && passthrough.hasFrame && backdrop.value < 0.5f && (!envShown() || roomFade.roomVisibility > 0.5f)

    /**
     * Camera picture of your room. Over an environment it cross-fades with [RoomFade] and is fully solid when
     * shown (a double-tap "peek" must show the room plainly, as a headset does), even if passthrough is off.
     */
    private fun drawPassthrough(overEnvironment: Boolean = false) {
        val s = settings
        if (!passthrough.hasFrame) return
        // During the wave the room is drawn solid and the place covers it; otherwise the place is either all there
        // (room hidden) or the room is.
        val alpha = if (overEnvironment) (if (roomFade.inTransition) 1f else roomFade.roomVisibility)
            else if (s.passthroughEnabled) s.passthroughOpacity else 0f
        if (alpha <= 0.003f) return
        val pr = FloatArray(4).also { computePassRect(it) }
        val rect = WorldRect(Vec3(pr[0], pr[1], -20f), Vec3.RIGHT, Vec3.UP, pr[2] / 2f, pr[3] / 2f)
        draw.texturedRect(rect, passthrough.oesTexture, oes = true, alpha = alpha,
            texMatrix = passthrough.texMatrix, vFlip = false, mvp = camLockedVP)
    }

    private val tint = FloatArray(4)

    /** Hands (ghost or camera cut-out), drawn over your room but under every virtual screen and panel. */
    private var handDrawLogMs = 0L
    private var handDrawFrames = 0
    private var handDrawMasks = 0
    private var handDrawMeshes = 0

    private fun drawRealHands() {
        // Evidence, every 5 s: is the hand pass running, and with how many hand shapes?
        handDrawFrames++
        handDrawMasks += hands.values.count { it.mask != null }
        val nowMs = SystemClock.uptimeMillis()
        if (nowMs - handDrawLogMs >= 5000L) {
            if (handDrawLogMs > 0L) Log.i(TAG, "Hand drawing: look=${settings.handLook} animated=${RenderLayer.ANIMATED_HANDS in plan} meshes=${meshReady.size} drawn=$handDrawMeshes ghost=${RenderLayer.GHOST_HANDS in plan} " +
                "cutout=${RenderLayer.REAL_HANDS_CUTOUT in plan} camera=${passthrough.hasFrame} frames=$handDrawFrames handShapes=$handDrawMasks")
            handDrawLogMs = nowMs; handDrawFrames = 0; handDrawMasks = 0; handDrawMeshes = 0
        }
        if (RenderLayer.ANIMATED_HANDS in plan && !debugMask) {
            val r = handMeshRenderer ?: return
            val items = meshItems
            handDrawMeshes += items.size
            r.draw(items, draw.viewProj)
            return
        }
        if (RenderLayer.GHOST_HANDS in plan && !debugMask) {
            val geom = passGeometry()
            for (h in hands.values) {
                val m = h.mask ?: continue
                val holding = grabs.held(h.hand) != null
                if (passthrough.hasFrame) {
                    // Your REAL hand from the camera, drawn over the screens (Dylan, 10 Dec: "I need it to be in
                    // the front"). The pale 30% ghost alone vanished against a white web page, and the camera
                    // picture of the hand was behind the screen, so the hand looked behind the monitor.
                    // 85% solid: clearly in front, the screen still faintly shows through.
                    draw.handMask(h.frontMask ?: m, geom, passthrough.uprightAspect, passthrough.oesTexture, passthrough.texMatrix,
                        REAL_HAND_IN_FRONT_ALPHA, camLockedVP)
                    // A light outline on top so the hand's edge reads against any picture; brighter while holding.
                    draw.handMask(m, geom, passthrough.uprightAspect, passthrough.oesTexture, passthrough.texMatrix,
                        1f, camLockedVP, ghostFill = if (holding) 0.15f else 0f)
                } else {
                    // No camera picture (passthrough off): the ghost shape only. A held window makes it more solid.
                    val fill = if (holding) (settings.ghostHandOpacity + 0.15f).coerceAtMost(1f) else settings.ghostHandOpacity
                    draw.handMask(m, geom, passthrough.uprightAspect, passthrough.oesTexture, passthrough.texMatrix, 1f, camLockedVP,
                        ghostFill = fill)
                }
            }
            return
        }
        if (!passthrough.hasFrame) return
        val cutout = RenderLayer.REAL_HANDS_CUTOUT in plan
        if (!cutout && !debugMask) return
        val geom = passGeometry()
        for (h in hands.values) {
            val m = h.mask ?: continue
            val tintCol = if (debugMask) (if (grabs.held(h.hand) != null) DEBUG_GRAB_TINT else DEBUG_MASK_TINT) else null
            draw.handMask(if (debugMask) m else (h.frontMask ?: m), geom, passthrough.uprightAspect, passthrough.oesTexture, passthrough.texMatrix, 1f, camLockedVP, tintCol)
            // The same light outline as ghost hands, so the hand reads as in front of a screen.
            if (!debugMask) draw.handMask(m, geom, passthrough.uprightAspect, passthrough.oesTexture, passthrough.texMatrix, 1f, camLockedVP, ghostFill = 0f)
        }
    }

    companion object {
        /** How often the stream performance manager runs. */
        private const val PLAN_INTERVAL_MS = 250L
        /** Events from the PC that start with this are lines for Jarvis (see JARVIS.md, "Plugin door"). */
        private const val JARVIS_PREFIX = "jarvis:"
        /** A voice scroll: an eased drag over this long, then held still so the page doesn't fling on. */
        private const val VOICE_SCROLL_MS = 420L
        private const val VOICE_SCROLL_HOLD_MS = 120L
        /** "Keep scrolling": a slow, reading-pace drag of this much of the screen per step. */
        private const val AUTO_SCROLL_STEP = 0.10f
        private const val AUTO_SCROLL_MS = 1400L
        /** The phone screen's size when it opens: phone-shaped, big enough to read at arm's length. */
        private const val PHONE_DIAGONAL_IN = 20f
        private const val TAG = "DeskVR-Scene"
        /** The dock's buttons that don't close Home. */
        private val DOCK_BESIDE_HOME = setOf("home", "passthrough", "record", "recenter", "keyboard")
        private const val HOME_VEIL = 0.45f
        /** With nothing to show at the start, Home opens once head tracking has settled. */
        private const val HOME_AT_START_MS = 900L
        /** The window's own depth and stencil (default framebuffer names), dropped after the lens pass. */
        private val WINDOW_DEPTH_STENCIL = intArrayOf(GLES30.GL_DEPTH, GLES30.GL_STENCIL)
        private val FOCUS_COLOR = Draw.rgba(0x409CFFFFL)
        private val GAZE_COLOR = Draw.rgba(0xF2F6FFD9L)
        private val RECORD_COLOR = Draw.rgba(0xFF3B30FFL)
        private val CINEMA_VEIL = floatArrayOf(0f, 0f, 0.01f, 0f)
        private val LENS_BACK = floatArrayOf(0.02f, 0.02f, 0.03f, 1f)
        private val LENS_MINOR = floatArrayOf(0.55f, 0.58f, 0.62f, 1f)
        private val LENS_MAJOR = floatArrayOf(0.9f, 0.92f, 0.95f, 1f)
        private val LENS_CENTRE = floatArrayOf(0.35f, 0.85f, 1f, 1f)
        private val MINI_FRAME = Draw.rgba(0x2A3140E6L)
        private val MINI_HOVER = Draw.rgba(0x409CFFFFL)
        private val TABLE_COLOR = Draw.rgba(0x9DB4FF2EL)
        private val TABLE_RING = Draw.rgba(0xBFD0FF8CL)
        private val YOU_COLOR = Draw.rgba(0xF2F6FFF2L)
        private val CAMERA_BODY = floatArrayOf(0.22f, 0.24f, 0.28f, 0.96f)
        private val CAMERA_LIGHT_OFF = floatArrayOf(0.35f, 0.12f, 0.12f, 0.9f)
        private val AVATAR_SKIN = floatArrayOf(0.74f, 0.77f, 0.84f, 0.72f)
        private val AVATAR_GOGGLES = floatArrayOf(0.10f, 0.11f, 0.14f, 0.97f)
        private val LOADING_COLOR = Draw.rgba(0x1C2230FFL)
        private val LETTERBOX_COLOR = Draw.rgba(0x050608FFL)
        private const val HAND_LOST_MS = 200L
        /** Where the animated hand is drawn when the hand's distance can't be estimated. */
        private const val DEFAULT_HAND_DEPTH_M = 0.4f
        /** How long a hand whose tracking dropped stays drawn, fading out (a headset fades lost hands too). */
        private const val MESH_HOLD_MS = 350L
        /** Share of a window's half-width/height, from each edge, that counts as a corner for one-hand resize. */
        private const val CORNER_ZONE = 0.4f
        /** Opacity of the camera picture of your hand drawn in front of the screens. */
        private const val REAL_HAND_IN_FRONT_ALPHA = 1f
        /** Size of the shape that carries the camera hand over the screens (1 = snug around the fingers). */
        private const val FRONT_MASK_SIZE = 1.45f
        private val DEBUG_MASK_TINT = floatArrayOf(0.2f, 0.9f, 0.5f, 0.35f)
        private val DEBUG_GRAB_TINT = floatArrayOf(0.4f, 0.6f, 1f, 0.45f)
    }
}
