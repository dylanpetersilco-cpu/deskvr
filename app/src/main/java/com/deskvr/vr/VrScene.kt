package com.deskvr.vr

import android.content.Context
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import com.deskvr.content.GeckoContent
import com.deskvr.content.PcMirrorContent
import com.deskvr.content.PointerAction
import com.deskvr.content.ScreenContent
import com.deskvr.content.TestPatternContent
import com.deskvr.camera.CameraDescription
import com.deskvr.camera.Passthrough
import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandGeometry
import com.deskvr.core.hand.HandProjector
import com.deskvr.core.hand.LM
import com.deskvr.core.hand.PinchEvent
import com.deskvr.core.hand.PointerRay
import com.deskvr.core.hand.WebPoseEvent
import com.deskvr.core.input.KeyOutput
import com.deskvr.core.input.KeyType
import com.deskvr.core.input.KeyboardLayout
import com.deskvr.core.math.Quat
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.menu.MenuConfig
import com.deskvr.core.menu.WebMenuController
import com.deskvr.core.perf.FpsCounter
import com.deskvr.core.perf.ThermalAction
import com.deskvr.core.perf.ThermalPolicy
import com.deskvr.core.perf.ThermalStatus
import com.deskvr.core.render.EyeGeometry
import com.deskvr.core.screens.ContentSizing
import com.deskvr.core.screens.LayoutCodec
import com.deskvr.core.screens.LayoutEngine
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.ScreenLimits
import com.deskvr.core.screens.ScreenManipulator
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState
import com.deskvr.core.screens.SizePresets
import com.deskvr.core.screens.SnapLayout
import com.deskvr.core.screens.WorldRect
import com.deskvr.feedback.Feedback
import com.deskvr.gl.Draw
import com.deskvr.gl.RenderTarget
import com.deskvr.gl.Shaders
import com.deskvr.hand.HandFrame
import com.deskvr.hand.HandTracker
import com.deskvr.head.HeadTracker
import com.deskvr.net.PcApi
import com.deskvr.net.PcInfo
import com.deskvr.screens.ChromeHit
import com.deskvr.screens.ScreenEntity
import com.deskvr.ui.HudPanel
import com.deskvr.ui.KeyboardPanel
import com.deskvr.ui.LayoutsPanel
import com.deskvr.ui.MenuRenderer
import com.deskvr.ui.MessagePanel
import com.deskvr.ui.Panel
import com.deskvr.ui.SlidersPanel
import com.deskvr.ui.Toolbar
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
    fun exit()
    fun toggleDictation()
    fun setRefreshRate(hz: Int)
    fun thermalStatus(): Int
    fun thermalHeadroom(): Float
    val displayWidthMeters: Float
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

    private val menu = WebMenuController(MenuConfig.DEFAULT_ITEMS, initialSettings.gestures.menuIdleTimeoutMs, initialSettings.gestures.menuMidlineOffsetMeters)
    private var menuRenderer: MenuRenderer? = null
    private val toolbar = Toolbar()
    private val layoutsPanel = LayoutsPanel()
    private val slidersPanel = SlidersPanel()
    private val keyboardPanel = KeyboardPanel()
    private val messagePanel = MessagePanel()
    private val hud = HudPanel()
    private val panels: List<Panel> get() = listOf(messagePanel, keyboardPanel, slidersPanel, layoutsPanel, toolbar)

    private val hands = mapOf(Hand.LEFT to HandRuntime(Hand.LEFT, initialSettings.gestures), Hand.RIGHT to HandRuntime(Hand.RIGHT, initialSettings.gestures))
    private var lastHandFrame: HandFrame? = null
    private val glTasks = ConcurrentLinkedQueue<() -> Unit>()

    @Volatile private var pcInfo: PcInfo? = null
    private var headQ = Quat.IDENTITY
    private var headYaw = 0f
    private var headPitch = 0f
    private var lastFrameMs = 0L
    private val fps = FpsCounter()
    private var frameMsAvg = 0f
    private var lastHudMs = 0L
    private var lastThermalCheckMs = 0L
    private var lastThermalOffer = -1
    private var lastThermal = 0

    // matrices
    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val rot = FloatArray(16)
    private val eyeT = FloatArray(16)
    private val headLockedVP = FloatArray(16)

    // ------------------------------------------------------------------ lifecycle

    fun onSurfaceCreated() {
        shaders = Shaders()
        draw = Draw(shaders)
        passthrough.initGl()
        menuRenderer = MenuRenderer(menu)
        toolbar.placeAt(0f, -0.52f, 0.8f)
        toolbar.passthroughOn = settings.passthroughEnabled
        syncSliders()
        // (Re)create screen contents for the new GL context.
        if (!restored) {
            restored = true
            val saved = LayoutCodec.decode(host.loadLayout(), nextId)
            if (saved.isEmpty()) {
                spawnScreen(ScreenKind.BROWSER, MenuConfig.DEFAULT_ITEMS[0].url, announce = false)
            } else {
                for (s in saved) addEntity(s.copy(id = nextId++), animate = false)
                focusedId = screens.firstOrNull()?.id
            }
            refreshPcInfo(null)
        } else {
            val states = screens.map { it.state.copy(source = sourceFor(it)) }
            screens.forEach { it.content.releaseGl(); it.releaseChrome() }
            screens.clear()
            for (s in states) addEntity(s, animate = false)
        }
        applyEffectiveSettings()
    }

    fun onSurfaceChanged(w: Int, h: Int) {
        viewW = w; viewH = h
        createEyeTargets()
    }

    private fun createEyeTargets() {
        leftEye?.release(); rightEye?.release()
        val scale = settings.effective().renderScale
        val ew = ((viewW / 2) * scale).toInt().coerceAtLeast(16)
        val eh = (viewH * scale).toInt().coerceAtLeast(16)
        leftEye = RenderTarget(ew, eh, depth = true)
        rightEye = RenderTarget(ew, eh, depth = true)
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
        screens.forEach { it.content.releaseGl(); it.releaseChrome() }
        screens.clear()
        menuRenderer?.release()
        panels.forEach { it.release() }; hud.release()
        leftEye?.release(); rightEye?.release()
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

        passthrough.update()
        processHandFrame(nowMs)
        for (h in hands.values) {
            h.interpolate(nowMs)
            if (h.present) h.updateRay(PointerRay.shoulderPoint(h.hand, headYaw, settings.shoulderOffsetX, settings.shoulderOffsetY), nowMs)
        }
        // Menu follows the hand holding the pose.
        val owner = menu.ownerHand?.let { hands[it] }
        if (menu.state == WebMenuController.State.FOLLOWING && owner != null) owner.palmCenter()?.let { menu.follow(it, headYaw, dt) }
        for (h in hands.values) interact(h, nowMs)
        for (s in screens) {
            if (hands.values.none { (it.hit?.target as? Target.ScreenPart)?.entity === s }) s.hoveredButton = null
        }
        menu.tick(nowMs, dt)
        messagePanel.tick(nowMs)

        val fovHalf = Math.toRadians(settings.fovDeg / 2.0).toFloat()
        val fwd = headQ.forward()
        for (s in screens) {
            val angle = acos(fwd.dot(s.direction).coerceIn(-1f, 1f))
            val half = atan(s.state.size.widthM / 2f / s.state.pose.distance)
            val inView = angle < fovHalf + half + 0.1f
            s.content.updateGl(nowMs, inView)
            s.refreshChrome()
        }

        render(nowMs)

        fps.frame(nowMs)
        frameMsAvg = frameMsAvg * 0.95f + (System.nanoTime() - t0) / 1e6f * 0.05f
        housekeeping(nowMs)
    }

    // ------------------------------------------------------------------ hands

    private fun processHandFrame(nowMs: Long) {
        val frame = handTracker.latest.get()
        if (frame != null && frame !== lastHandFrame) {
            val firstFrame = lastHandFrame == null
            lastHandFrame = frame
            if (firstFrame || projector == null || projector!!.intrinsics.width != frame.width) rebuildProjector()
            val proj = projector
            val cfg = settings.gestures
            for (lm in frame.hands) {
                val h = hands.getValue(lm.hand)
                h.present = true; h.lastSeenMs = nowMs; h.landmarks = lm
                if (proj != null) {
                    val q = head.history.at(frame.captureNs) ?: headQ
                    h.pushWorld(proj.landmarksInWorld(lm, q), nowMs)
                }
                // Pinch
                h.pinchRatio = HandGeometry.pinchRatio(lm)
                when (h.pinch.update(h.pinchRatio, nowMs)) {
                    PinchEvent.PRESSED -> { h.freezeRay(nowMs); onPinch(h, true, nowMs) }
                    PinchEvent.RELEASED -> { h.freezeRay(nowMs); onPinch(h, false, nowMs) }
                    PinchEvent.NONE -> Unit
                }
                // Web pose
                val fingers = HandGeometry.fingers(lm, cfg)
                h.isWebPose = HandGeometry.isWebPose(fingers)
                val suppressed = h.pinch.isPinched || h.grab != null
                when (h.web.update(h.isWebPose, suppressed, nowMs)) {
                    WebPoseEvent.TRIGGERED -> onWebPose(h, nowMs)
                    WebPoseEvent.RELEASED -> if (menu.ownerHand == h.hand) menu.lock(nowMs)
                    WebPoseEvent.NONE -> Unit
                }
                // Open palm toward the camera -> recenter
                val palmOpen = HandGeometry.isOpenPalm(fingers) && HandGeometry.palmFacesCamera(lm) && !h.pinch.isPinched && h.grab == null
                h.palmProgress = h.palmHold.update(palmOpen, nowMs)
                if (h.palmHold.consumeFired(h.palmProgress)) recenter(nowMs)
            }
        }
        // Lost hands
        for (h in hands.values) {
            if (h.present && nowMs - h.lastSeenMs > 200) {
                h.present = false
                if (h.pinch.handLost() == PinchEvent.RELEASED) onPinch(h, false, nowMs)
                cancelGrab(h)
                if (h.web.handLost(nowMs) == WebPoseEvent.RELEASED && menu.ownerHand == h.hand) menu.lock(nowMs)
                h.palmProgress = h.palmHold.update(false, nowMs)
                h.clearTracking()
            }
        }
    }

    private fun onWebPose(h: HandRuntime, nowMs: Long) {
        if (menu.isOpen) { menu.close(); feedback.click(); return }
        val palm = h.palmCenter() ?: return
        menu.open(h.hand, palm, headYaw, nowMs)
        feedback.menuOpened()
    }

    private fun recenter(nowMs: Long) {
        head.requestRecenter()
        feedback.recentered()
        showMessage("Recentered", nowMs)
    }

    /** The hand may pick menu items if it isn't the one currently holding the web pose. */
    private fun canPickMenu(h: HandRuntime) = menu.isOpen && !(h.web.isActive && menu.ownerHand == h.hand)

    private fun findHit(h: HandRuntime, ray: Ray, nowMs: Long): Hit? {
        if (canPickMenu(h)) {
            val i = menu.hitTest(ray)
            if (i >= 0) return Hit(Target.MenuButton(i), menu.buttonCenter(i).distanceTo(ray.origin), menu.buttonCenter(i))
        }
        var best: Hit? = null
        fun consider(hit: Hit) { if (best == null || hit.t < best!!.t) best = hit }
        for (p in panels) {
            val r = p.hit(ray) ?: continue
            val target: Target = when (p) {
                keyboardPanel -> KeyboardLayout.hitTest(r.u, r.v)?.let { Target.KeyT(it) } ?: Target.PanelBackground(p)
                else -> p.sliderAt(r.u, r.v)?.let { Target.PanelSliderT(p, it) }
                    ?: p.buttonAt(r.u, r.v)?.let { Target.PanelButtonT(p, it.id) }
                    ?: Target.PanelBackground(p)
            }
            consider(Hit(target, r.t - 0.005f, r.point))
        }
        for (s in screens) {
            val (part, t) = s.hitTest(ray, nowMs, s.id == focusedId) ?: continue
            consider(Hit(Target.ScreenPart(s, part), t, ray.at(t)))
        }
        return best
    }

    private fun interact(h: HandRuntime, nowMs: Long) {
        val ray = h.ray
        if (!h.present || ray == null) { h.hit = null; return }
        val hit = findHit(h, ray, nowMs)
        h.hit = hit
        // Hover feedback
        if (canPickMenu(h)) menu.updateHover(ray, nowMs)
        val tgt = hit?.target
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
            tgt.entity.hoveredButton = (tgt.part as? ChromeHit.TopButton)?.id
        }
        // Active grabs
        when (val g = h.grab) {
            is Grab.Content -> {
                val plane = WorldRect(g.entity.rect.center, g.entity.rect.right, g.entity.rect.up, 1e3f, 1e3f, g.entity.rect.curveRadius)
                val r = plane.intersect(ray)
                if (r != null) {
                    val u = (r.localX / (2f * g.entity.rect.halfWidth) + 0.5f)
                    val v = (0.5f - r.localY / (2f * g.entity.rect.halfHeight))
                    if (abs(u - g.u) > 0.0005f || abs(v - g.v) > 0.0005f) {
                        g.u = u; g.v = v
                        g.entity.content.pointer(PointerAction.MOVE, u, v)
                    }
                }
            }
            is Grab.Move -> {
                val pose = ScreenManipulator.drag(g.startPose, g.startDir, g.startHandDist, ray.direction, h.handDistance(), settings.gestures.depthDragGain)
                g.entity.state = g.entity.state.copy(pose = pose)
                layoutDirty = true
            }
            is Grab.Resize -> {
                val other = hands.getValue(h.hand.other())
                val lock = !(other.present && other.pinch.isPinched && other.grab !is Grab.Content)
                ScreenManipulator.resizeFromCorner(g.entity.state, ray, lock)?.let { size ->
                    g.entity.state = g.entity.state.copy(size = size)
                }
                layoutDirty = true
            }
            is Grab.Scale -> if (g.leader) {
                val a = hands.getValue(Hand.LEFT).world?.get(LM.INDEX_TIP)
                val b = hands.getValue(Hand.RIGHT).world?.get(LM.INDEX_TIP)
                if (a != null && b != null) {
                    val size = ScreenManipulator.twoHandScale(g.startSize, g.startHandsDist, a.distanceTo(b))
                    g.entity.state = g.entity.state.copy(size = size)
                    layoutDirty = true
                }
            }
            is Grab.Slider -> {
                val r = g.panel.rect.copy(halfWidth = 1e3f, halfHeight = 1e3f).intersect(ray)
                if (r != null) {
                    val u = r.localX / g.panel.widthM + 0.5f
                    setSlider(g.slider.id, g.slider.valueAt(u), persist = false)
                }
            }
            Grab.Press, null -> Unit
        }
    }

    private fun otherHandHovers(h: HandRuntime, p: Panel): Target? {
        val t = hands.getValue(h.hand.other()).hit?.target ?: return null
        return when (t) {
            is Target.PanelButtonT -> if (t.panel === p) t else null
            is Target.PanelSliderT -> if (t.panel === p) t else null
            is Target.KeyT -> if (p === keyboardPanel) t else null
            else -> null
        }
    }

    private fun onPinch(h: HandRuntime, pressed: Boolean, nowMs: Long) {
        if (!pressed) { endGrab(h, nowMs); return }
        val hit = h.hit
        // Menu: pick, or pinch on empty space closes it.
        if (canPickMenu(h)) {
            val t = hit?.target
            if (t is Target.MenuButton) { selectMenuItem(t.index, nowMs); h.grab = Grab.Press; return }
            if (hit == null) { menu.close(); h.grab = Grab.Press; return }
        }
        when (val t = hit?.target) {
            is Target.MenuButton -> { selectMenuItem(t.index, nowMs); h.grab = Grab.Press }
            is Target.PanelButtonT -> { feedback.click(); onPanelButton(t.panel, t.id, nowMs); h.grab = Grab.Press }
            is Target.PanelSliderT -> h.grab = Grab.Slider(t.panel, t.slider)
            is Target.KeyT -> { feedback.click(); onKeyboardKey(t.key, nowMs); h.grab = Grab.Press }
            is Target.PanelBackground -> h.grab = Grab.Press
            is Target.ScreenPart -> onScreenPinch(h, t.entity, t.part, nowMs)
            null -> h.grab = Grab.Press
        }
    }

    private fun onScreenPinch(h: HandRuntime, e: ScreenEntity, part: ChromeHit, nowMs: Long) {
        when (part) {
            is ChromeHit.Content -> {
                focus(e)
                val other = hands.getValue(h.hand.other())
                val og = other.grab
                if (og is Grab.Content && og.entity === e) {
                    // Two-handed pinch on the same screen: scale it.
                    e.content.pointer(PointerAction.CANCEL, og.u, og.v)
                    val a = other.world?.get(LM.INDEX_TIP); val b = h.world?.get(LM.INDEX_TIP)
                    val dist = if (a != null && b != null) a.distanceTo(b) else 0.3f
                    other.grab = Grab.Scale(e, e.state.size, dist, leader = true)
                    h.grab = Grab.Scale(e, e.state.size, dist, leader = false)
                } else {
                    e.content.pointer(PointerAction.DOWN, part.hit.u, part.hit.v)
                    h.grab = Grab.Content(e, part.hit.u, part.hit.v)
                }
            }
            is ChromeHit.Handle -> {
                focus(e)
                h.grab = Grab.Move(e, e.state.pose, h.ray?.direction ?: e.direction, h.handDistance())
            }
            is ChromeHit.Corner -> { focus(e); h.grab = Grab.Resize(e, e.state.size) }
            is ChromeHit.TopButton -> { feedback.click(); onScreenButton(e, part.id, nowMs); h.grab = Grab.Press }
        }
    }

    private fun endGrab(h: HandRuntime, nowMs: Long) {
        when (val g = h.grab) {
            is Grab.Content -> g.entity.content.pointer(PointerAction.UP, g.u, g.v)
            is Grab.Resize -> applyResolutionAfterResize(g.entity)
            is Grab.Scale -> {
                applyResolutionAfterResize(g.entity)
                // The partner hand stops scaling too.
                val other = hands.getValue(h.hand.other())
                if (other.grab is Grab.Scale) other.grab = Grab.Press
            }
            is Grab.Slider -> setSlider(g.slider.id, slidersPanel.values[g.slider.id] ?: 0f, persist = true)
            is Grab.Move -> layoutDirty = true
            Grab.Press, null -> Unit
        }
        h.grab = null
    }

    private fun cancelGrab(h: HandRuntime) {
        val g = h.grab
        if (g is Grab.Content) g.entity.content.pointer(PointerAction.CANCEL, g.u, g.v)
        h.grab = null
    }

    private fun applyResolutionAfterResize(e: ScreenEntity) {
        val res = ContentSizing.onResize(settings.resizeMode, e.state.size, e.state.resolution, settings.contentResolutionScale)
        e.state = e.state.copy(resolution = res)
        e.content.setResolution(res)
        layoutDirty = true
    }

    // ------------------------------------------------------------------ actions

    private fun focus(e: ScreenEntity) {
        if (focusedId != e.id) {
            screens.firstOrNull { it.id == focusedId }?.let { if (it.addressEditing) { it.addressEditing = false; it.topBar.invalidate() } }
            focusedId = e.id
        }
    }

    private fun selectMenuItem(i: Int, nowMs: Long) {
        val item = menu.items.getOrNull(i) ?: return
        feedback.click()
        menu.close()
        if (item.kind == ScreenKind.PC_MONITOR) spawnPcScreen(nowMs) else spawnScreen(item.kind, item.url)
    }

    private fun defaultSize(): ScreenSize =
        ScreenSize.fromDiagonal(settings.defaultDiagonalIn, settings.defaultAspect.ratio ?: (16f / 9f))

    private fun spawnScreen(kind: ScreenKind, url: String, size: ScreenSize = defaultSize(), source: String = url, announce: Boolean = true): ScreenEntity? {
        val nowMs = SystemClock.uptimeMillis()
        if (!ScreenLimits.canAdd(screens.map { it.state }, kind)) {
            showMessage(if (kind == ScreenKind.PC_MONITOR) "That's the most PC screens at once." else ScreenLimits.CAP_MESSAGE, nowMs)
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
            val item = MenuConfig.DEFAULT_ITEMS.firstOrNull { it.kind == s.kind }
            GeckoContent(context, s.source.ifBlank { item?.url ?: "https://duckduckgo.com/" }, item?.label ?: "Web")
        }
        ScreenKind.PC_MONITOR -> {
            val info = pcInfo
            PcMirrorContent(pcApi, s.source.toIntOrNull() ?: 1, 30, info?.controlEnabled ?: false, info?.controlPort ?: (settings.pcPort + 1))
        }
        ScreenKind.TEST_PATTERN -> TestPatternContent()
    }

    private fun spawnPcScreen(nowMs: Long) {
        if (!pcApi.configured) { showMessage("Set your PC's address and token in Settings first.", nowMs); return }
        showMessage("Asking the PC for its monitors…", nowMs)
        refreshPcInfo { info, error ->
            val now = SystemClock.uptimeMillis()
            if (info == null) { showMessage(error ?: "Couldn't reach the PC", now); return@refreshPcInfo }
            val shown = screens.filter { it.state.kind == ScreenKind.PC_MONITOR }.map { it.state.source }.toSet()
            val m = info.monitors.firstOrNull { it.index.toString() !in shown }
            if (m == null) { showMessage("All ${info.monitors.size} PC monitors are already open.", now); return@refreshPcInfo }
            val size = ScreenSize.fromDiagonal(settings.defaultDiagonalIn, m.width.toFloat() / m.height)
            spawnScreen(ScreenKind.PC_MONITOR, "", size, m.index.toString())
            messagePanel.visible = false
        }
    }

    /** Fetches PC info on a background thread; [done] runs on the GL thread. */
    private fun refreshPcInfo(done: ((PcInfo?, String?) -> Unit)?) {
        if (!pcApi.configured) { done?.invoke(null, "Set the PC address in Settings"); return }
        Thread {
            try {
                val info = pcApi.fetchInfo()
                pcInfo = info
                if (done != null) post { done(info, null) }
            } catch (e: Exception) {
                if (done != null) post { done(null, e.message ?: "Couldn't reach the PC") }
            }
        }.start()
    }

    private fun closeScreen(e: ScreenEntity) {
        hands.values.forEach { h -> if (grabEntity(h.grab) === e) h.grab = Grab.Press }
        e.content.releaseGl(); e.releaseChrome()
        screens.remove(e)
        if (focusedId == e.id) focusedId = screens.lastOrNull()?.id
        layoutDirty = true
    }

    private fun grabEntity(g: Grab?): ScreenEntity? = when (g) {
        is Grab.Content -> g.entity; is Grab.Move -> g.entity; is Grab.Resize -> g.entity; is Grab.Scale -> g.entity
        else -> null
    }

    private fun onScreenButton(e: ScreenEntity, id: String, nowMs: Long) {
        focus(e)
        when (id) {
            "back" -> e.content.goBack()
            "reload" -> e.content.reload()
            "address" -> {
                e.addressEditing = true
                e.addressBuffer = ""
                e.topBar.invalidate()
                showKeyboard(true)
            }
            "rotate" -> { e.state = e.state.copy(size = ScreenSize.clamp(e.state.size.rotated(), lockAspect = true)); applyResolutionAfterResize(e) }
            "size" -> { e.state = e.state.copy(size = SizePresets.next(e.state.size)); applyResolutionAfterResize(e) }
            "curve" -> { e.state = e.state.copy(curved = !e.state.curved); e.topBar.invalidate(); layoutDirty = true }
            "close" -> closeScreen(e)
        }
    }

    private fun onPanelButton(p: Panel, id: String, nowMs: Long) {
        when (p) {
            toolbar -> when (id) {
                "recenter" -> recenter(nowMs)
                "passthrough" -> {
                    updateSettings(settings.copy(passthroughEnabled = !settings.passthroughEnabled), persist = true)
                    toolbar.passthroughOn = settings.passthroughEnabled
                }
                "add" -> {
                    val c = toolbar.pose.center + Vec3.UP * 0.2f
                    menu.open(Hand.RIGHT, c, headYaw, nowMs)
                    menu.lock(nowMs)
                }
                "layouts" -> toggle(layoutsPanel, -0.18f, 0.7f)
                "keyboard" -> showKeyboard(!keyboardPanel.visible)
                "dictation" -> host.toggleDictation()
                "sliders" -> { syncSliders(); toggle(slidersPanel, -0.15f, 0.7f) }
                "exit" -> { saveLayoutNow(); host.exit() }
            }
            layoutsPanel -> {
                val states = screens.map { it.state }
                val laid: List<ScreenState>? = when (id) {
                    "gather" -> LayoutEngine.gather(states, headYaw, settings.defaultDistanceM)
                    "test" -> { spawnScreen(ScreenKind.TEST_PATTERN, ""); null }
                    "close" -> { layoutsPanel.visible = false; null }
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
            slidersPanel -> if (id == "close") slidersPanel.visible = false
            messagePanel -> {
                if (id == "action") messagePanel.action?.invoke()
                messagePanel.visible = false
            }
        }
    }

    private fun toggle(p: Panel, pitch: Float, dist: Float) {
        if (p.visible) { p.visible = false; return }
        p.placeAt(headYaw, pitch, dist)
        p.visible = true
        p.invalidate()
    }

    private fun showKeyboard(show: Boolean) {
        keyboardPanel.visible = show
        toolbar.keyboardOn = show
        if (show) { keyboardPanel.placeAt(headYaw, -0.42f, 0.55f); keyboardPanel.invalidate() }
    }

    private fun onKeyboardKey(key: com.deskvr.core.input.Key, nowMs: Long) {
        if (key.type == KeyType.CLOSE) { showKeyboard(false); return }
        val out = keyboardPanel.state.press(key)
        keyboardPanel.invalidate()
        when (out) {
            is KeyOutput.Text -> typeText(out.text, nowMs)
            KeyOutput.Backspace -> typeKey(KeyEvent.KEYCODE_DEL, nowMs)
            KeyOutput.Enter -> typeKey(KeyEvent.KEYCODE_ENTER, nowMs)
            KeyOutput.None -> Unit
        }
    }

    private fun focused(): ScreenEntity? = screens.firstOrNull { it.id == focusedId }

    /** Text from the virtual keyboard or dictation into the focused field. */
    fun typeText(text: String, nowMs: Long = SystemClock.uptimeMillis()) {
        val e = focused() ?: run { showMessage("Pinch a screen first to type into it", nowMs); return }
        if (e.addressEditing) { e.addressBuffer += text; e.topBar.invalidate(); return }
        e.content.text(text)
    }

    private fun typeKey(code: Int, nowMs: Long) {
        val now = SystemClock.uptimeMillis()
        onKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        onKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
    }

    /** Hardware (Bluetooth) or synthesized key events -> focused screen or address bar. */
    fun onKeyEvent(event: KeyEvent) {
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
            e.topBar.invalidate()
            return
        }
        e.content.key(event)
    }

    fun setListening(listening: Boolean, message: String?) {
        toolbar.listening = listening
        if (message != null) showMessage(message, SystemClock.uptimeMillis())
    }

    // ------------------------------------------------------------------ settings

    private fun syncSliders() {
        slidersPanel.set("ipd", settings.ipdMm)
        slidersPanel.set("k1", settings.k1)
        slidersPanel.set("k2", settings.k2)
        slidersPanel.set("opacity", settings.passthroughOpacity)
    }

    private fun setSlider(id: String, value: Float, persist: Boolean) {
        slidersPanel.set(id, value)
        val s = when (id) {
            "ipd" -> settings.copy(ipdMm = value)
            "k1" -> settings.copy(k1 = value)
            "k2" -> settings.copy(k2 = value)
            "opacity" -> settings.copy(passthroughOpacity = value)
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
        handTracker.targetFps = eff.handTrackingFps
        handTracker.filterMinCutoff = settings.gestures.oneEuroMinCutoff
        handTracker.filterBeta = settings.gestures.oneEuroBeta
        handTracker.filterDCutoff = settings.gestures.oneEuroDCutoff
        hands.values.forEach { it.configure(settings.gestures) }
        menu.idleTimeoutMs = settings.gestures.menuIdleTimeoutMs
        menu.midlineOffset = settings.gestures.menuMidlineOffsetMeters
        host.setRefreshRate(eff.refreshHz)
        for (e in screens) applyResolutionAfterResize(e)
    }

    private fun setLowPower(on: Boolean, nowMs: Long) {
        updateSettings(settings.copy(lowPowerMode = on), persist = true)
        createEyeTargets()
        showMessage(if (on) "Low-power mode on" else "Low-power mode off", nowMs)
    }

    // ------------------------------------------------------------------ housekeeping

    private fun showMessage(text: String, nowMs: Long, actionLabel: String? = null, action: (() -> Unit)? = null) {
        messagePanel.placeAt(headYaw, -0.08f, 0.95f)
        messagePanel.show(text, nowMs, actionLabel, action)
    }

    private fun sourceFor(e: ScreenEntity): String = when {
        e.state.isWeb -> e.content.currentUrl.ifBlank { e.state.source }
        else -> e.state.source
    }

    private fun saveLayoutNow() {
        val states = screens.map { it.state.copy(source = sourceFor(it)) }
        host.saveLayout(LayoutCodec.encode(states))
        layoutDirty = false
        lastLayoutSaveMs = SystemClock.uptimeMillis()
    }

    private fun housekeeping(nowMs: Long) {
        if (layoutDirty && nowMs - lastLayoutSaveMs > 3000) saveLayoutNow()
        if (nowMs - lastThermalCheckMs > 1000) {
            lastThermalCheckMs = nowMs
            val status = host.thermalStatus()
            lastThermal = status
            when (ThermalPolicy.actionFor(status, settings.lowPowerMode)) {
                ThermalAction.OFFER_LOW_POWER -> if (lastThermalOffer < status) {
                    lastThermalOffer = status
                    showMessage("Phone is getting hot (${ThermalStatus.name(status)}). Switch to low-power mode?", nowMs, "Low power") { setLowPower(true, SystemClock.uptimeMillis()) }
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
                String.format(Locale.US, "%.0f fps  %.1f ms cpu", fps.fps, frameMsAvg),
                String.format(Locale.US, "hands %.0f/s  %s ms  %s", handTracker.resultFps, f?.inferenceMs ?: "-", handTracker.delegateName),
                String.format(Locale.US, "head %.0f Hz  thermal %s", head.sampleRateHz, ThermalStatus.name(lastThermal)),
            )
            hud.visible = true
        } else if (!settings.perfHud) hud.visible = false
        if (!settings.perfHud && lastThermal >= ThermalStatus.SEVERE) {
            // Even without the HUD, show a small warning.
            hud.warning = true
            hud.lines = listOf("Phone hot: ${ThermalStatus.name(lastThermal)}")
            hud.visible = true
        }
    }

    // ------------------------------------------------------------------ rendering

    private fun render(nowMs: Long) {
        val le = leftEye ?: return; val re = rightEye ?: return
        val s = settings
        val ipd = s.ipdMm / 1000f
        val aspect = le.width.toFloat() / le.height
        EyeGeometry.perspective(s.fovDeg, aspect, 0.05f, 100f, proj)
        headQ.conjugate().toMatrix(rot)
        for ((i, target) in listOf(le, re).withIndex()) {
            val eyeX = if (i == 0) -ipd / 2f else ipd / 2f
            Matrix.setIdentityM(eyeT, 0)
            Matrix.translateM(eyeT, 0, -eyeX, 0f, 0f)
            Matrix.multiplyMM(view, 0, eyeT, 0, rot, 0)
            Matrix.multiplyMM(draw.viewProj, 0, proj, 0, view, 0)
            Matrix.multiplyMM(headLockedVP, 0, proj, 0, eyeT, 0)
            target.bind()
            renderEye(nowMs)
        }
        // Distortion pass, side by side.
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, viewW, viewH)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        val (lu, ru) = EyeGeometry.lensCentersU(ipd, host.displayWidthMeters)
        val hOverW = viewH.toFloat() / (viewW / 2f)
        GLES30.glViewport(0, 0, viewW / 2, viewH)
        draw.distortionPass(le.texture, lu, s.k1, s.k2, hOverW)
        GLES30.glViewport(viewW / 2, 0, viewW / 2, viewH)
        draw.distortionPass(re.texture, ru, s.k1, s.k2, hOverW)
    }

    private fun renderEye(nowMs: Long) {
        GLES30.glClearColor(0.02f, 0.025f, 0.035f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        drawPassthrough()
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)

        // Screens
        for (e in screens) {
            val p = e.spawnProgress(nowMs)
            val r = e.rect
            val scale = 0.7f + 0.3f * p
            val rect = r.copy(halfWidth = r.halfWidth * scale, halfHeight = r.halfHeight * scale)
            if (e.id == focusedId) {
                val border = rect.copy(center = rect.center - rect.normal * 0.002f, halfWidth = rect.halfWidth + 0.008f, halfHeight = rect.halfHeight + 0.008f)
                draw.solidRect(border, FOCUS_COLOR)
            }
            val tex = e.content.texture
            if (tex != 0) draw.texturedRect(rect, tex, alpha = p, vFlip = e.content.topRowFirst)
            else draw.solidRect(rect, LOADING_COLOR)
            if (e.status != null) {
                val sr = WorldRect(rect.pointAt(0f, 0f) + rect.normal * 0.004f, rect.right, rect.up, minOf(0.25f, rect.halfWidth * 0.9f), 0.024f)
                draw.texturedRect(sr, e.statusTex.update())
            }
            if (e.chromeVisible(nowMs, e.id == focusedId) && p >= 1f) {
                draw.texturedRect(e.topBarRect(), e.topBar.update(), cornerRadius = 0.25f)
                draw.solidRect(e.handleRect(), if (hands.values.any { (it.grab as? Grab.Move)?.entity === e }) FOCUS_COLOR else HANDLE_COLOR)
                for (i in 0 until 4) {
                    val c = e.cornerRect(i)
                    val active = hands.values.any { (it.grab as? Grab.Resize)?.entity === e }
                    draw.ring(c.center + c.normal * 0.001f, c.right, c.up, 0.012f, 0.006f, 1f, if (active) FOCUS_COLOR else HANDLE_COLOR)
                }
            }
        }
        // Panels and menu
        GLES30.glDepthMask(false)
        for (p in panels.asReversed()) p.draw(draw)
        menuRenderer?.draw(draw)
        drawHands(nowMs)
        GLES30.glDepthMask(true)
        if (hud.visible) {
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            val r = WorldRect(Vec3(0f, -0.17f, -0.6f), Vec3.RIGHT, Vec3.UP, hud.widthM / 2f, hud.heightM / 2f)
            val savedVp = draw.viewProj.copyOf()
            System.arraycopy(headLockedVP, 0, draw.viewProj, 0, 16)
            draw.texturedRect(r, hud.textureId())
            System.arraycopy(savedVp, 0, draw.viewProj, 0, 16)
        }
    }

    private fun drawPassthrough() {
        val s = settings
        if (!s.passthroughEnabled || !passthrough.hasFrame) return
        val d = cameraDescription
        val hfov = d?.rawIntrinsics?.rotated(passthrough.rotationDegrees)?.horizontalFovDeg ?: 70f
        val dist = 20f
        val w = 2f * dist * tan(Math.toRadians(hfov / 2.0)).toFloat() * s.passthroughZoom
        val h = w / passthrough.uprightAspect
        val c = Vec3(s.passthroughOffsetX * w, s.passthroughOffsetY * h, -dist)
        val rect = WorldRect(c, Vec3.RIGHT, Vec3.UP, w / 2f, h / 2f)
        draw.texturedRect(rect, passthrough.oesTexture, oes = true, alpha = s.passthroughOpacity,
            texMatrix = passthrough.texMatrix, vFlip = false, mvp = headLockedVP)
    }

    private fun drawHands(nowMs: Long) {
        for (h in hands.values) {
            val w = h.world ?: continue
            val color = if (h.hand == Hand.LEFT) LEFT_COLOR else RIGHT_COLOR
            val bones = ArrayList<Vec3>(LM.BONES.size)
            for (i in LM.BONES.indices) bones += w[LM.BONES[i]]
            draw.lines(bones, color.copyOf().also { it[3] = 0.6f }, 3f)
            val tips = listOf(LM.THUMB_TIP, LM.INDEX_TIP, LM.MIDDLE_TIP, LM.RING_TIP, LM.PINKY_TIP).map { w[it] }
            draw.points(tips, if (h.pinch.isPinched) PINCH_COLOR else color, 14f)
            // Ray + cursor
            val ray = h.ray
            if (ray != null && !(h.web.isActive && menu.ownerHand == h.hand)) {
                val hit = h.hit
                val end = hit?.point ?: ray.at(1.5f)
                draw.lines(listOf(ray.origin, end), if (hit != null) RAY_HIT_COLOR else RAY_COLOR, 2f)
                if (hit != null) {
                    val toHead = (-end).normalized()
                    val right = Vec3.UP.cross(toHead).normalized()
                    val up = toHead.cross(right)
                    draw.disc(end + toHead * 0.003f, right, up, 0.006f * end.length(), if (h.pinch.isPinched) PINCH_COLOR else CURSOR_COLOR)
                }
            }
            // Recenter progress ring around the palm
            if (h.palmProgress > 0.02f) {
                val pc = h.palmCenter() ?: continue
                val toHead = (-pc).normalized()
                val right = Vec3.UP.cross(toHead).normalized()
                val up = toHead.cross(right)
                draw.ring(pc + toHead * 0.02f, right, up, 0.06f, 0.008f, h.palmProgress, FOCUS_COLOR)
            }
        }
    }

    companion object {
        private const val TAG = "DeskVR-Scene"
        private val FOCUS_COLOR = Draw.rgba(0x409CFFFFL)
        private val LOADING_COLOR = Draw.rgba(0x1C2230FFL)
        private val HANDLE_COLOR = Draw.rgba(0xC8D2E0E0L)
        private val LEFT_COLOR = Draw.rgba(0x7FD1FFFFL)
        private val RIGHT_COLOR = Draw.rgba(0xFFC07FFFL)
        private val PINCH_COLOR = Draw.rgba(0x5CFF8AFFL)
        private val RAY_COLOR = Draw.rgba(0xFFFFFF55L)
        private val RAY_HIT_COLOR = Draw.rgba(0xFFFFFFAAL)
        private val CURSOR_COLOR = Draw.rgba(0xFFFFFFFFL)
    }
}
