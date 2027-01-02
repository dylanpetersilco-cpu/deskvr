package com.deskvr.gallery

import android.annotation.SuppressLint
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import com.deskvr.content.TestPatternContent
import com.deskvr.core.math.Vec3
import com.deskvr.core.render.EyeGeometry
import com.deskvr.core.screens.ContentSizing
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState
import com.deskvr.core.ui.GlassTokens
import com.deskvr.core.ui.Rect2
import com.deskvr.gl.Draw
import com.deskvr.gl.Shaders
import com.deskvr.screens.ScreenEntity
import com.deskvr.ui.glass.Align
import com.deskvr.ui.glass.ControlStyle
import com.deskvr.ui.glass.Controls
import com.deskvr.ui.glass.DialogPanel
import com.deskvr.ui.glass.Dock
import com.deskvr.ui.glass.Frame
import com.deskvr.ui.glass.GlassPanel
import com.deskvr.ui.glass.GlassRenderer
import com.deskvr.ui.glass.KeyboardPanel
import com.deskvr.ui.glass.LayoutsPanel
import com.deskvr.core.os.HomeState
import com.deskvr.core.os.HomeTab
import com.deskvr.core.os.NowPlaying
import com.deskvr.ui.glass.HomeBar
import com.deskvr.ui.glass.HomeSettingsPanel
import com.deskvr.ui.glass.HandsGlass
import com.deskvr.ui.glass.Ripple
import com.deskvr.ui.glass.QuickSettingsPanel
import com.deskvr.ui.glass.SystemStatus
import com.deskvr.ui.glass.TextStyle
import com.deskvr.ui.glass.ToastStack
import com.deskvr.ui.glass.UiCtx
import com.deskvr.ui.glass.WindowChrome
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * UI Gallery: a flat (non-stereo) view of every DeskVR Glass component in its states, on the void
 * background. Drag to look around; tap to toggle high contrast / reduce motion / no blur.
 * Used for visual review on the phone without a headset. Nothing here touches tracking.
 */
class GalleryActivity : ComponentActivity() {
    private lateinit var view: GLSurfaceView
    @Volatile private var yaw = 0f
    @Volatile private var pitch = -0.15f
    @Volatile private var mode = 0
    private var lastX = 0f; private var lastY = 0f; private var downMs = 0L

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        view = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 16, 4)
            setRenderer(GalleryRenderer())
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y; downMs = SystemClock.uptimeMillis() }
                    MotionEvent.ACTION_MOVE -> {
                        yaw += (e.x - lastX) / width * 1.6f
                        pitch = (pitch + (e.y - lastY) / height * 1.0f).coerceIn(-1.2f, 0.9f)
                        lastX = e.x; lastY = e.y
                    }
                    MotionEvent.ACTION_UP -> if (SystemClock.uptimeMillis() - downMs < 200) mode = (mode + 1) % 4
                }
                true
            }
        }
        setContentView(view)
    }

    override fun onResume() { super.onResume(); view.onResume() }
    override fun onPause() { view.onPause(); super.onPause() }

    /** A sheet of buttons in every style × state, tiles and sliders. */
    private class StatesSheet : GlassPanel(980f, 520f) {
        override fun content(ctx: UiCtx, f: Frame) {
            glassBackground(ctx, f)
            val b = ctx.batch
            b.text(f, "Controls: every style in every state", 28f, 40f, TextStyle.TITLE, GlassTokens.Color.textPrimary)
            val states = listOf("Default" to Controls.State(0f, 0f, false, false), "Hover" to Controls.State(1f, 0f, false, false),
                "Pressed" to Controls.State(1f, 1f, false, false), "Focused" to Controls.State(0f, 0f, false, true),
                "Disabled" to Controls.State(0f, 0f, true, false))
            val styles = listOf(ControlStyle.DEFAULT, ControlStyle.SELECTED, ControlStyle.PRIMARY, ControlStyle.DANGER, ControlStyle.DANGER_TEXT, ControlStyle.GHOST)
            states.forEachIndexed { i, (name, _) -> b.text(f, name, 200f + i * 152f + 66f, 84f, TextStyle.CAPTION, ctx.textSecondary, Align.CENTER) }
            styles.forEachIndexed { r, style ->
                val y = 104f + r * 60f
                b.text(f, style.name.lowercase().replace('_', ' '), 28f, y + 24f, TextStyle.BODY, GlassTokens.Color.textPrimary)
                states.forEachIndexed { i, (_, st) ->
                    Controls.button(ctx, f, Rect2(200f + i * 152f, y, 132f, 48f), st, style, icon = "check", label = "Label", textStyle = TextStyle.CAPTION)
                }
            }
            val y = 104f + styles.size * 60f + 12f
            Controls.tile(ctx, f, Rect2(28f, y, 220f, 68f), Controls.State(0f, 0f, false, false), false, "passthrough", "Tile off", "Off")
            Controls.tile(ctx, f, Rect2(260f, y, 220f, 68f), Controls.State(1f, 0f, false, false), true, "passthrough", "Tile on hover", "On")
            Controls.slider(ctx, f, Rect2(500f, y, 450f, 34f), Controls.State(0f, 0f, false, false), "Slider", "40%", 0.4f, 110f, 70f)
            Controls.slider(ctx, f, Rect2(500f, y + 36f, 450f, 34f), Controls.State(1f, 1f, false, false), "Dragging", "75%", 0.75f, 110f, 70f)
        }
    }

    private inner class GalleryRenderer : GLSurfaceView.Renderer {
        private lateinit var glass: GlassRenderer
        private lateinit var ctx: UiCtx
        private lateinit var draw: Draw
        private val status = SystemStatus().apply { clock = "10:42"; batteryPct = 76; pcConfigured = true; pcConnected = true; keyboardConnected = true }
        private val dock = Dock(status)
        private val dockHover = Dock(status)
        private val quick = QuickSettingsPanel(status)
        private val layouts = LayoutsPanel()
        private val keyboard = KeyboardPanel()
        private val dialog = DialogPanel()
        private val sheet = StatesSheet()
        private val toasts = ToastStack()
        private val homeBar = HomeBar(HomeState().also { it.open(HomeTab.ALL) }).also { it.canPage = true; it.playing = NowPlaying("A song title", "The artist", "Music", playing = true, onPc = false) }
        private val homeSettings = HomeSettingsPanel()
        private var screen: ScreenEntity? = null
        private val proj = FloatArray(16); private val viewM = FloatArray(16); private val vp = FloatArray(16); private val inv = FloatArray(16)
        private val rot = FloatArray(16)
        private var w = 1; private var h = 1
        private var lastMs = 0L
        private var lastToast = 0L

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            glass = GlassRenderer(this@GalleryActivity)
            ctx = UiCtx(glass.batch)
            draw = Draw(Shaders())
            fun deg(d: Double) = Math.toRadians(d).toFloat()
            // Layout of the gallery around the viewer (yaw, pitch, distance).
            dock.placeAt(0f, deg(-30.0), 0.9f, deg(20.0)); dock.visible = true
            dockHover.placeAt(0f, deg(-44.0), 0.9f, deg(20.0)); dockHover.visible = true
            dockHover.quickSettingsOpen = true; dockHover.keyboardOpen = true; dockHover.running = setOf("BROWSER", "CLAUDE")
            quick.placeAt(deg(42.0), deg(-8.0), 1.0f); quick.visible = true
            quick.set("volume", 0.6f); quick.set("opacity", 0.85f); quick.set("ipd", 63f); quick.set("lens", 0.34f); quick.set("renderScale", 1f)
            layouts.placeAt(deg(-40.0), deg(18.0), 1.0f); layouts.visible = true
            keyboard.placeAt(deg(-42.0), deg(-14.0), 1.0f); keyboard.visible = true
            keyboard.suggestions = listOf("hello", "help", "helmet"); keyboard.state.press(com.deskvr.core.input.KeyboardLayout.keys.first { it.type == com.deskvr.core.input.KeyType.SHIFT })
            dialog.placeAt(deg(80.0), deg(-5.0), 1.0f)
            dialog.show("Exit VR?", "Your screens and layout are saved. You can come back to them next time.", "Exit VR", danger = true) {}
            sheet.placeAt(deg(-85.0), deg(-2.0), 1.1f); sheet.visible = true
            val size = ScreenSize.fromDiagonal(24f, 16f / 9f)
            val st = ScreenState(1, ScreenKind.TEST_PATTERN, ScreenPose(0f, deg(8.0), 1.4f), size, false, ContentSizing.forSize(size, 1f), "")
            val content = TestPatternContent().also { it.initGl(draw, st.resolution) }
            screen = ScreenEntity(st, content, 0L).also { it.lastHoverMs = Long.MAX_VALUE / 2; it.hoveredButton = "size" }
            homeSettings.placeAt(deg(140.0), deg(4.0), 1.25f); homeSettings.visible = true
            homeBar.placeAt(deg(140.0), deg(-23.0), 1.1f, deg(14.0)); homeBar.visible = true
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) { w = width; h = height; GLES30.glViewport(0, 0, w, h) }

        override fun onDrawFrame(gl: GL10?) {
            val now = SystemClock.uptimeMillis()
            val dt = if (lastMs == 0L) 16f else (now - lastMs).toFloat().coerceIn(1f, 100f)
            lastMs = now
            ctx.nowMs = now; ctx.dtMs = dt; ctx.uiScale = 1f
            ctx.highContrast = mode == 1; ctx.reduceMotion = mode == 2; ctx.blur = mode != 3
            glass.highContrast = ctx.highContrast; glass.blurEnabled = false
            ctx.anim.step(dt, ctx.reduceMotion, now)
            if (now - lastToast > 3200) { lastToast = now; toasts.show(listOf("Passthrough on", "Recentered", "Layout saved")[((now / 3200) % 3).toInt()], now, "check") }

            EyeGeometry.perspective(75f, w.toFloat() / h, 0.05f, 100f, proj)
            Matrix.setIdentityM(viewM, 0)
            Matrix.rotateM(viewM, 0, Math.toDegrees(-pitch.toDouble()).toFloat(), 1f, 0f, 0f)
            Matrix.rotateM(viewM, 0, Math.toDegrees(-yaw.toDouble()).toFloat(), 0f, 1f, 0f)
            System.arraycopy(viewM, 0, rot, 0, 16)
            Matrix.multiplyMM(vp, 0, proj, 0, viewM, 0)
            System.arraycopy(vp, 0, draw.viewProj, 0, 16)

            // Hover states for the second dock and panels (tooltip appears after the delay).
            dockHover.setHovered("app.BROWSER"); quick.setHovered("tile.passthrough"); quick.pressed = "opacity"
            layouts.setHovered("GRID_2X2"); keyboard.setHovered(KeyboardPanel.keyId(1, 4f)); keyboard.pressed = KeyboardPanel.keyId(1, 5f)
            dialog.setHovered("dlg.ok")

            val b = ctx.batch
            b.clear()
            screen?.let { it.glowAnim.snap(0.6f); WindowChrome.compose(ctx, it, now, true, false, false) }
            for (p in listOf(homeSettings, homeBar, sheet, dialog, layouts, keyboard, quick, dockHover, dock)) p.compose(ctx)
            // Touch feedback: a looping ripple on the dock and the quick-settings panel (no pointer anywhere).
            val loop = (now % 900L)
            HandsGlass.composeRipples(ctx, listOf(
                Ripple(dock.placement.center + Vec3.UP * 0.12f, (-dock.placement.center).normalized(), now - loop, strong = false),
                Ripple(quick.placement.center, (-quick.placement.center).normalized(), now - (loop + 300) % 900L, strong = true),
            ))
            val world = b.vertexCount
            toasts.compose(ctx, yaw, pitch, dt / 1000f)
            b.upload()

            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glViewport(0, 0, w, h)
            GLES30.glClearColor(0f, 0f, 0f, 1f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
            Matrix.invertM(inv, 0, vp, 0)
            glass.setFloorShadows(listOf(floatArrayOf(0f, -1.4f, 0.4f, 0.3f), floatArrayOf(0f, -0.8f, 0.3f, 0.15f)))
            glass.drawBackground(inv)
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            screen?.let { s ->
                s.content.updateGl(now, true)
                val r = s.rect
                val corner = (GlassTokens.Radius.panel * 0.6f * 0.0014f / (r.halfHeight * 2f))
                if (s.content.texture != 0) draw.texturedRect(r, s.content.texture, vFlip = s.content.topRowFirst, cornerRadius = corner)
            }
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            glass.drawBatch(vp, rot, 0, world)
            glass.drawBatch(vp, rot, world, b.vertexCount)
        }
    }
}
