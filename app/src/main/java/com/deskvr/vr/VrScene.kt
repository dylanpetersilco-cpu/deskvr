package com.deskvr.vr

import android.content.Context
import android.opengl.GLES30
import android.opengl.Matrix
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import com.deskvr.content.GeckoContent
import com.deskvr.content.PcScreen
import com.deskvr.content.PcScreenContent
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
import com.deskvr.core.config.HandStyle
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
import com.deskvr.ui.glass.MenuGlass
import com.deskvr.ui.glass.PointerGlass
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
    fun exit()
    fun toggleDictation()
    fun setRefreshRate(hz: Int)
    fun thermalStatus(): Int
    fun thermalHeadroom(): Float
    val displayWidthMeters: Float
    /** Battery percent (or -1) and whether it is charging. */
    fun battery(): Pair<Int, Boolean>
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

    private val menu = WebMenuController(MenuConfig.DEFAULT_ITEMS, initialSettings.gestures.menuIdleTimeoutMs, initialSettings.gestures.menuMidlineOffsetMeters)
    private val sysStatus = SystemStatus()
    private val dock = Dock(sysStatus)
    private val quick = QuickSettingsPanel(sysStatus)
    private val layoutsPanel = LayoutsPanel()
    private val keyboardPanel = KeyboardPanel()
    private val dialog = DialogPanel()
    private val toasts = ToastStack()
    private val hud = HudCard()
    /** Front-most first (hit-testing order). */
    private val panels: List<Panel> get() = listOf(dialog, keyboardPanel, quick, layoutsPanel, dock)
    private var glass: GlassRenderer? = null
    private var ui: UiCtx? = null
    private var worldEnd = 0
    private var lastStatusMs = 0L
    private var typedWord = ""
    private val hoverIds = HashMap<Hand, String?>()
    private val invVP = FloatArray(16)
    private var slowFrames = 0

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
        glass?.release()
        glass = GlassRenderer(context).also { ui = UiCtx(it.batch) }
        placeDock(0f)
        dock.visible = true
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
        glass?.release(); glass = null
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

        val fovHalf = Math.toRadians(settings.fovDeg / 2.0).toFloat()
        val fwd = headQ.forward()
        for (s in screens) {
            val angle = acos(fwd.dot(s.direction).coerceIn(-1f, 1f))
            val half = atan(s.state.size.widthM / 2f / s.state.pose.distance)
            val inView = angle < fovHalf + half + 0.1f
            s.content.updateGl(nowMs, inView)
            s.refreshChrome()
        }

        composeUi(nowMs, dt)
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
            // A hand missing from this result breaks its "steady" run.
            for (h in hands.values) if (frame.hands.none { it.hand == h.hand }) h.gate.onLost()
            for (lm in frame.hands) {
                val h = hands.getValue(lm.hand)
                val worldPts = if (proj != null) proj.landmarksInWorld(lm, head.history.at(frame.captureNs) ?: headQ) else null
                // Ignore stray far-away "hands" and single-frame flickers (CardboardXR's gate).
                val palmDist = worldPts?.let { (it[LM.WRIST] + it[LM.INDEX_MCP] + it[LM.PINKY_MCP]).div(3f).length() } ?: 0.4f
                if (!h.gate.onResult(palmDist)) continue
                h.present = true; h.lastSeenMs = nowMs; h.landmarks = lm
                if (worldPts != null) h.pushWorld(worldPts, nowMs)
                // Pinch
                h.pinchRatio = HandGeometry.pinchRatio(lm)
                when (h.pinch.update(h.pinchRatio, nowMs)) {
                    PinchEvent.PRESSED -> { h.freezeRay(nowMs); onPinch(h, true, nowMs) }
                    PinchEvent.RELEASED -> { h.freezeRay(nowMs); onPinch(h, false, nowMs) }
                    PinchEvent.NONE -> Unit
                }
                // Thumb + middle finger: right-click (tap) or scroll (drag) on PC screens.
                // Only while the index finger is clearly open, so a closing fist isn't read as both.
                h.middleRatio = HandGeometry.middlePinchRatio(lm)
                if (!h.pinch.isPinched && h.pinchRatio > cfg.pinchOpenRatio || h.middlePinch.isPinched) {
                    when (h.middlePinch.update(h.middleRatio, nowMs)) {
                        PinchEvent.PRESSED -> { h.freezeRay(nowMs); onMiddlePinch(h, true) }
                        PinchEvent.RELEASED -> onMiddlePinch(h, false)
                        PinchEvent.NONE -> Unit
                    }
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
                if (h.middlePinch.handLost() == PinchEvent.RELEASED) h.middle?.let { (it.entity.content as? PcScreen)?.endScroll() }
                h.gate.onLost()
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
                keyboardPanel -> p.buttonAt(r.u, r.v)?.let { Target.PanelButtonT(p, it.id) }
                    ?: keyboardPanel.keyAt(r.u, r.v)?.let { Target.KeyT(it) } ?: Target.PanelBackground(p)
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
            tgt.entity.hoveredButton = when (val part = tgt.part) {
                is ChromeHit.TopButton -> part.id
                is ChromeHit.Handle -> "#grab"
                is ChromeHit.Corner -> "#corner${part.index}"
                is ChromeHit.Content -> null
            }
        }
        // A soft tick when the hand moves onto a new control.
        val hoverId = when (tgt) {
            is Target.PanelButtonT -> tgt.id; is Target.PanelSliderT -> tgt.slider.id
            is Target.KeyT -> KeyboardPanel.keyId(tgt.key.row, tgt.key.x); is Target.MenuButton -> "menu${tgt.index}"
            is Target.ScreenPart -> (tgt.part as? ChromeHit.TopButton)?.id?.let { "scr${tgt.entity.id}.$it" }
            else -> null
        }
        if (hoverId != hoverIds[h.hand]) { hoverIds[h.hand] = hoverId; if (hoverId != null && h.grab == null) feedback.hover() }
        updateMiddleDrag(h, ray)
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

    private fun onMiddlePinch(h: HandRuntime, pressed: Boolean) {
        if (pressed) {
            val t = h.hit?.target as? Target.ScreenPart ?: return
            val part = t.part as? ChromeHit.Content ?: return
            if (t.entity.content !is PcScreen) return
            focus(t.entity)
            h.middle = MiddleGrab(t.entity, part.hit.u, part.hit.v, part.hit.u, part.hit.v)
            return
        }
        val m = h.middle ?: return
        h.middle = null
        val pc = m.entity.content as? PcScreen ?: return
        if (m.scrolling) pc.endScroll() else { feedback.click(); pc.rightClick(m.startU, m.startV) }
    }

    /** Follows a middle-finger drag on a PC screen and turns it into wheel notches. */
    private fun updateMiddleDrag(h: HandRuntime, ray: Ray) {
        val m = h.middle ?: return
        val rect = m.entity.rect
        val r = WorldRect(rect.center, rect.right, rect.up, 1e3f, 1e3f, rect.curveRadius).intersect(ray) ?: return
        val u = r.localX / (2f * rect.halfWidth) + 0.5f
        val v = 0.5f - r.localY / (2f * rect.halfHeight)
        if (!m.scrolling && (abs(u - m.startU) > 0.02f || abs(v - m.startV) > 0.02f)) m.scrolling = true
        if (m.scrolling) (m.entity.content as? PcScreen)?.scrollDrag(m.startU, m.startV, u - m.u, v - m.v)
        m.u = u; m.v = v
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
            is Target.PanelButtonT -> { feedback.click(); t.panel.pressed = t.id; onPanelButton(t.panel, t.id, nowMs); h.grab = Grab.Press }
            is Target.PanelSliderT -> { t.panel.pressed = t.slider.id; h.grab = Grab.Slider(t.panel, t.slider) }
            is Target.KeyT -> { feedback.click(); keyboardPanel.pressed = KeyboardPanel.keyId(t.key.row, t.key.x); onKeyboardKey(t.key, nowMs); h.grab = Grab.Press }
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
            is Grab.Slider -> setSlider(g.slider.id, quick.values[g.slider.id] ?: 0f, persist = true)
            is Grab.Move -> layoutDirty = true
            Grab.Press, null -> Unit
        }
        h.grab = null
        if (hands.values.none { it.grab != null }) panels.forEach { it.pressed = null }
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
            screens.firstOrNull { it.id == focusedId }?.let { if (it.addressEditing) { it.addressEditing = false } }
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
            PcScreenContent(pcApi, s.source.toIntOrNull() ?: 1, settings.pcFps, settings.pcBitrateKbps, settings.pcVideo,
                info?.controlEnabled ?: false, info?.controlPort ?: (settings.pcPort + 1))
        }
        ScreenKind.TEST_PATTERN -> TestPatternContent()
    }

    /**
     * Opens every Windows display that isn't open yet (real monitors and virtual displays), one
     * floating screen each, sized to the display's shape, then lines them up. Pressing it again
     * when all are open says so.
     */
    private fun spawnPcScreen(nowMs: Long) {
        if (!pcApi.configured) { showMessage("Set up your PC in Settings first (Find my PC, then the pairing code).", nowMs); return }
        showMessage("Asking the PC for its displays…", nowMs)
        refreshPcInfo { info, error ->
            val now = SystemClock.uptimeMillis()
            if (info == null) { showMessage(error ?: "Couldn't reach the PC", now); return@refreshPcInfo }
            val shown = screens.filter { it.state.kind == ScreenKind.PC_MONITOR }.map { it.state.source }.toSet()
            val toOpen = info.monitors.filter { it.index.toString() !in shown }
            if (toOpen.isEmpty()) { showMessage("All ${info.monitors.size} PC displays are already open.", now); return@refreshPcInfo }
            var opened = 0
            for (m in toOpen) {
                val size = ScreenSize.fromDiagonal(settings.defaultDiagonalIn, m.width.toFloat() / m.height)
                if (spawnScreen(ScreenKind.PC_MONITOR, "", size, m.index.toString(), announce = true) != null) opened++
            }
            val pcCount = screens.count { it.state.kind == ScreenKind.PC_MONITOR }
            if (opened > 1 && pcCount == screens.size && pcCount <= 3) applyLayout(SnapLayout.ROW_OF_3.name)
            val virt = toOpen.count { it.virtual }
            val note = if (info.monitors.size < 3) " Add virtual displays on the PC for more (setup_virtual_displays.ps1)." else ""
            showMessage("Opened $opened PC display(s)" + (if (virt > 0) ", $virt virtual" else "") + (if (info.video) "" else " (MJPEG: update the PC companion for H.264)") + "." + note, now)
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
                showKeyboard(true)
            }
            "rotate" -> { e.state = e.state.copy(size = ScreenSize.clamp(e.state.size.rotated(), lockAspect = true)); applyResolutionAfterResize(e) }
            "size" -> { e.state = e.state.copy(size = SizePresets.next(e.state.size)); applyResolutionAfterResize(e) }
            "curve" -> { e.state = e.state.copy(curved = !e.state.curved); layoutDirty = true }
            "close" -> closeScreen(e)
        }
    }

    private fun onPanelButton(p: Panel, id: String, nowMs: Long) {
        when (p) {
            dock -> when {
                id == "home" -> applyLayout("gather")
                id.startsWith("app.") -> {
                    val kind = ScreenKind.entries.firstOrNull { it.name == id.removePrefix("app.") } ?: return
                    if (kind == ScreenKind.PC_MONITOR) spawnPcScreen(nowMs)
                    else MenuConfig.DEFAULT_ITEMS.firstOrNull { it.kind == kind }?.let { spawnScreen(kind, it.url) }
                }
                id == "layouts" -> togglePopover(layoutsPanel)
                id == "keyboard" -> showKeyboard(!keyboardPanel.visible)
                id == "passthrough" -> setPassthrough(!settings.passthroughEnabled, nowMs)
                id == "recenter" -> recenter(nowMs)
                id == "status" -> { syncSliders(); togglePopover(quick) }
            }
            layoutsPanel -> { applyLayout(id); layoutsPanel.visible = false }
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

    private fun confirmExit() {
        quick.visible = false
        dialog.placeAt(headYaw, -0.05f, GlassTokens.Layout.dialogDistanceM)
        dialog.show("Exit VR?", "Your screens and layout are saved. You can come back to them next time.", "Exit VR", danger = true) {
            saveLayoutNow(); host.exit()
        }
        feedback.panelOpened()
    }

    private fun setPassthrough(on: Boolean, nowMs: Long) {
        updateSettings(settings.copy(passthroughEnabled = on), persist = true)
        showMessage(if (on) "Passthrough on" else "Passthrough off", nowMs, icon = if (on) "passthrough" else "passthroughOff")
    }

    private fun applyLayout(id: String) {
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
        for (o in listOf(quick, layoutsPanel)) if (o !== p) o.visible = false
        val pitch = dock.placement.pitch + Math.toRadians(14.0).toFloat()
        p.placeAt(dock.placement.yaw, pitch, GlassTokens.Layout.panelDistanceM)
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
        } else feedback.panelClosed()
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
        val e = focused() ?: run { showMessage("Pinch a screen first to type into it", nowMs); return }
        if (e.addressEditing) { e.addressBuffer += text; return }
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
            return
        }
        e.content.key(event)
    }

    @Volatile private var listening = false

    fun setListening(listening: Boolean, message: String?) {
        this.listening = listening
        if (message != null) showMessage(message, SystemClock.uptimeMillis(), icon = if (listening) "mic" else null)
    }

    // ------------------------------------------------------------------ settings

    private fun syncSliders() {
        quick.set("volume", host.mediaVolume())
        quick.set("ipd", settings.ipdMm)
        quick.set("k1", settings.k1)
        quick.set("k2", settings.k2)
        quick.set("opacity", settings.passthroughOpacity)
        quick.set("renderScale", settings.renderScale)
    }

    private fun setSlider(id: String, value: Float, persist: Boolean) {
        quick.set(id, value)
        val s = when (id) {
            "volume" -> { host.setMediaVolume(value); settings }
            "ipd" -> settings.copy(ipdMm = value)
            "k1" -> settings.copy(k1 = value)
            "k2" -> settings.copy(k2 = value)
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
                String.format(Locale.US, "%.0f fps  %.1f ms cpu", fps.fps, frameMsAvg),
                String.format(Locale.US, "hands %.0f/s  %s ms  %s", handTracker.resultFps, f?.inferenceMs ?: "-", handTracker.delegateName),
                String.format(Locale.US, "head %.0f Hz  thermal %s", head.sampleRateHz, ThermalStatus.name(lastThermal)),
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
            sysStatus.clock = android.text.format.DateFormat.format("HH:mm", System.currentTimeMillis()).toString()
            sysStatus.pcConfigured = pcApi.configured
            sysStatus.pcConnected = pcInfo != null && screens.any { it.state.kind == ScreenKind.PC_MONITOR }
            sysStatus.keyboardConnected = host.keyboardConnected()
            sysStatus.thermalWarn = lastThermal >= ThermalStatus.MODERATE
            sysStatus.thermalText = "Phone temperature: ${ThermalStatus.name(lastThermal).lowercase()}"
        }
        dock.running = screens.map { it.state.kind.name }.toSet()
        dock.passthroughOn = settings.passthroughEnabled
        dock.keyboardOpen = keyboardPanel.visible; dock.layoutsOpen = layoutsPanel.visible; dock.quickSettingsOpen = quick.visible
        quick.passthroughOn = settings.passthroughEnabled; quick.lowPower = settings.lowPowerMode; quick.refreshHz = eff.refreshHz
        keyboardPanel.listening = listening

        val b = ctx.batch
        b.clear()
        // World layer: far to near so translucent layers blend in order.
        for (e in screens) {
            val moving = hands.values.any { (it.grab as? Grab.Move)?.entity === e }
            val resizing = hands.values.any { val gr = it.grab; (gr is Grab.Resize && gr.entity === e) || (gr is Grab.Scale && gr.entity === e) }
            WindowChrome.compose(ctx, e, nowMs, e.id == focusedId, moving, resizing)
        }
        for (p in panels.asReversed()) p.compose(ctx)
        MenuGlass.compose(ctx, menu)
        val views = hands.values.map { h ->
            val ray = h.ray
            val end = if (ray != null) (h.hit?.point ?: ray.at(1.2f)) else null
            PointerGlass.HandView(h.world, ray?.origin, end, h.hit != null, h.pinch.isPinched, h.pinchRatio,
                ray != null && h.present && !(h.web.isActive && menu.ownerHand == h.hand))
        }
        PointerGlass.composeHands(ctx, views, settings.handStyle)
        worldEnd = b.vertexCount
        // Overlay layer (no depth test): toasts, HUD, pointers.
        toasts.compose(ctx, headYaw, headPitch, dt)
        hud.compose(ctx, headYaw, headPitch, dt)
        PointerGlass.composePointers(ctx, views)
        b.upload()

        // Passthrough blur for the glass backdrop (one small offscreen pass per new camera frame).
        g.passOpacity = settings.passthroughOpacity
        computePassRect(g.passRect)
        g.updateBlur(passthrough.oesTexture, passthrough.texMatrix, passthrough.frameSerial, passthrough.uprightAspect,
            settings.passthroughEnabled && passthrough.hasFrame)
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
        val g = glass
        GLES30.glClearColor(0.02f, 0.025f, 0.035f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        val showPass = settings.passthroughEnabled && passthrough.hasFrame
        // The void shows when passthrough is off, and behind a partly transparent passthrough.
        if (g != null && (!showPass || settings.passthroughOpacity < 0.99f)) {
            Matrix.invertM(invVP, 0, draw.viewProj, 0)
            g.drawBackground(invVP)
        }
        drawPassthrough()
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)

        // Screens: rounded corners, unfocused ones dimmed, new ones scale up from 0.92 and fade in.
        val dimK = GlassTokens.Motion.focusDim
        for (e in screens) {
            val p = CubicBezier.STANDARD.ease(e.spawnProgress(nowMs))
            e.focusAnim.set(if (e.id == focusedId || screens.size == 1) 1f else 0f)
            e.focusAnim.step(16f, settings.reduceMotion)
            val r = e.rect
            val scale = if (settings.reduceMotion) 1f else GlassTokens.Motion.panelOpenFromScale + (1f - GlassTokens.Motion.panelOpenFromScale) * p
            val rect = r.copy(halfWidth = r.halfWidth * scale, halfHeight = r.halfHeight * scale)
            val m = com.deskvr.core.ui.UiMetrics.metersPerDp(e.state.pose.distance, settings.uiScale)
            val corner = (GlassTokens.Radius.panel * 0.6f * m / (rect.halfHeight * 2f)).coerceIn(0f, 0.2f)
            val k = dimK + (1f - dimK) * e.focusAnim.value
            tint[0] = k; tint[1] = k; tint[2] = k; tint[3] = 1f
            val tex = e.content.texture
            if (tex != 0) draw.texturedRect(rect, tex, alpha = p, vFlip = e.content.topRowFirst, cornerRadius = corner, tint = tint)
            else draw.solidRect(rect, LOADING_COLOR)
        }
        // Glass UI: world layer depth-tested without depth writes, overlay always on top.
        if (g != null) {
            GLES30.glDepthMask(false)
            g.drawBatch(draw.viewProj, rot, 0, worldEnd)
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            g.drawBatch(draw.viewProj, rot, worldEnd, g.batch.vertexCount)
            GLES30.glDepthMask(true)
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

    private fun drawPassthrough() {
        val s = settings
        if (!s.passthroughEnabled || !passthrough.hasFrame) return
        val pr = FloatArray(4).also { computePassRect(it) }
        val rect = WorldRect(Vec3(pr[0], pr[1], -20f), Vec3.RIGHT, Vec3.UP, pr[2] / 2f, pr[3] / 2f)
        draw.texturedRect(rect, passthrough.oesTexture, oes = true, alpha = s.passthroughOpacity,
            texMatrix = passthrough.texMatrix, vFlip = false, mvp = headLockedVP)
    }

    private val tint = FloatArray(4)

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
