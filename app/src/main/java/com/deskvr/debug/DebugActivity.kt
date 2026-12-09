package com.deskvr.debug

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.camera.view.PreviewView
import com.deskvr.camera.CameraController
import com.deskvr.camera.CameraDescription
import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.hand.GestureClassifier
import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandGesture
import com.deskvr.core.hand.HandGeometry
import com.deskvr.core.hand.HandMaskBuilder
import com.deskvr.core.hand.HandShapes
import com.deskvr.core.hand.LM
import com.deskvr.core.interact.GrabMachine
import com.deskvr.core.interact.GrabPhase
import com.deskvr.core.interact.GrabTarget
import com.deskvr.core.interact.PinchTouch
import com.deskvr.core.interact.TouchPoint
import com.deskvr.core.interact.WindowPart
import com.deskvr.core.math.Vec3
import com.deskvr.vr.HandRuntime
import com.deskvr.core.perf.FpsCounter
import com.deskvr.core.perf.ThermalStatus
import com.deskvr.hand.HandFrame
import com.deskvr.hand.HandTracker
import com.deskvr.head.HeadTracker
import com.deskvr.perf.ThermalMonitor
import com.deskvr.settings.SettingsRepository
import java.util.Locale

/**
 * Debug mode: normal (non-stereo) view with the camera feed, landmark overlay, gesture state,
 * FPS, hand latency, head-tracker values and thermal status. Use it outside the headset.
 *
 * It also shows the direct-touch logic flat on the phone screen: the real-hand mask outline, the
 * touch point, and two fake windows you can hover (open hand), grab and move (fist) and click
 * (pinch) - the same core classes the VR scene uses.
 */
class DebugActivity : ComponentActivity() {
    private lateinit var hands: HandTracker
    private lateinit var head: HeadTracker
    private lateinit var thermal: ThermalMonitor
    private lateinit var overlay: Overlay
    private var camera: CameraController? = null
    private var settings = DeskVrSettings()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        settings = SettingsRepository(applicationContext).loadBlocking()
        hands = HandTracker(applicationContext).also {
            it.targetFps = settings.effective().handTrackingFps
            it.filterMinCutoff = settings.gestures.oneEuroMinCutoff
            it.filterBeta = settings.gestures.oneEuroBeta
            it.start()
        }
        @Suppress("DEPRECATION")
        val rotation = windowManager.defaultDisplay.rotation
        head = HeadTracker(this) { rotation }
        thermal = ThermalMonitor(this)
        val preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FIT_CENTER }
        overlay = Overlay(this)
        setContentView(FrameLayout(this).apply {
            addView(preview, FrameLayout.LayoutParams(-1, -1))
            addView(this@DebugActivity.overlay, FrameLayout.LayoutParams(-1, -1))
        })
        camera = CameraController(this, this, settings.cameraLens, rotation).also {
            it.start(preview.surfaceProvider, hands, onReady = { d -> overlay.desc = d }, onError = { m -> overlay.error = m })
        }
    }

    override fun onResume() { super.onResume(); head.start(); thermal.start() }
    override fun onPause() { head.stop(); thermal.stop(); super.onPause() }
    override fun onDestroy() { camera?.stop(); hands.close(); super.onDestroy() }

    private inner class Overlay(ctx: Context) : View(ctx) {
        var desc: CameraDescription? = null
        var error: String? = null
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 4f; color = Color.argb(200, 255, 255, 255) }
        // DeskVR Glass look: Inter text on a rounded dark-glass card (tokens from design/tokens.json).
        private val inter = androidx.core.content.res.ResourcesCompat.getFont(ctx, com.deskvr.R.font.inter_regular)
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 32f; typeface = inter }
        private val card = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = com.deskvr.core.ui.GlassTokens.Color.glassTint.toInt() }
        private val cardStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = com.deskvr.core.ui.GlassTokens.Color.glassStroke.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f
        }
        private val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = com.deskvr.core.ui.GlassTokens.Color.toastBackdrop.toInt() }
        private val fps = FpsCounter()
        private var lastFrame: HandFrame? = null
        private val handFps = FpsCounter()

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            val now = SystemClock.uptimeMillis()
            fps.frame(now)
            val frame = hands.latest.get()
            if (frame != null && frame !== lastFrame) { lastFrame = frame; handFps.frame(now) }
            val lines = ArrayList<String>()
            lines += "DeskVR debug — ${Build.MANUFACTURER} ${Build.MODEL}"
            lines += String.format(Locale.US, "UI %.0f fps | hand results %.0f/s | inference %s ms | delegate %s",
                fps.fps, hands.resultFps, frame?.inferenceMs ?: "-", hands.delegateName)
            desc?.let { lines += String.format(Locale.US, "Camera %s%s  hfov %.1f° (%s)", it.cameraId, it.physicalId?.let { p -> " / phys $p" } ?: "", it.rawIntrinsics.horizontalFovDeg, it.intrinsicsSource) }
            val q = head.current()
            lines += String.format(Locale.US, "Head yaw %.1f° pitch %.1f° | %s %.0f Hz",
                Math.toDegrees(q.yaw().toDouble()), Math.toDegrees(q.pitch().toDouble()), head.sensorName, head.sampleRateHz)
            val hr = thermal.headroom()
            lines += String.format(Locale.US, "Thermal %s  headroom %s", ThermalStatus.name(thermal.status), if (hr.isNaN()) "n/a" else String.format(Locale.US, "%.2f", hr))
            error?.let { lines += "Camera error: $it" }
            hands.lastError?.let { lines += "Hand tracking: $it" }

            if (frame != null) {
                // Map upright-image normalised coordinates into the FIT_CENTER preview area.
                val ia = frame.width.toFloat() / frame.height
                val va = width.toFloat() / height
                val dw = if (ia > va) width.toFloat() else height * ia
                val dh = if (ia > va) width / ia else height.toFloat()
                val ox = (width - dw) / 2f; val oy = (height - dh) / 2f
                val cfg = settings.gestures
                lines += drawTestBench(c, frame, ox, oy, dw, dh, now)
                for (h in frame.hands) {
                    fun x(i: Int) = ox + h.nx(i) * dw
                    fun y(i: Int) = oy + h.ny(i) * dh
                    for (b in LM.BONES.indices step 2) c.drawLine(x(LM.BONES[b]), y(LM.BONES[b]), x(LM.BONES[b + 1]), y(LM.BONES[b + 1]), line)
                    dot.color = if (h.hand == com.deskvr.core.hand.Hand.LEFT) Color.rgb(127, 209, 255) else Color.rgb(255, 192, 127)
                    for (i in 0 until LM.COUNT) c.drawCircle(x(i), y(i), 8f, dot)
                    val f = HandGeometry.fingers(h, cfg)
                    val ratio = HandGeometry.pinchRatio(h)
                    val state = buildString {
                        append(h.hand.name).append(String.format(Locale.US, " pinch %.2f", ratio))
                        if (ratio < cfg.pinchCloseRatio) append(" [PINCH]")
                        if (HandGeometry.isWebPose(f)) append(" [WEB POSE]")
                        if (HandGeometry.isRockOn(f)) append(" [rock-on]")
                        if (HandGeometry.isOpenPalm(f)) append(if (HandGeometry.palmFacesCamera(h)) " [OPEN PALM → recenter]" else " [open hand, back]")
                        if (HandGeometry.isFist(f)) append(" [fist]")
                        append(" T${f.thumb.b()} I${f.index.b()} M${f.middle.b()} R${f.ring.b()} P${f.pinky.b()}")
                    }
                    val tw = text.measureText(state)
                    val r = android.graphics.RectF(x(LM.WRIST) - 140f, y(LM.WRIST) + 18f, x(LM.WRIST) - 100f + tw, y(LM.WRIST) + 66f)
                    c.drawRoundRect(r, 24f, 24f, chip)
                    c.drawText(state, x(LM.WRIST) - 120f, y(LM.WRIST) + 52f, text)
                }
            }
            val cw = (lines.maxOfOrNull { text.measureText(it) } ?: 0f) + 56f
            val cr = android.graphics.RectF(16f, 16f, 16f + cw, 16f + lines.size * 42f + 34f)
            c.drawRoundRect(cr, 28f, 28f, card)
            c.drawRoundRect(cr, 28f, 28f, cardStroke)
            lines.forEachIndexed { i, s -> c.drawText(s, 44f, 62f + i * 42f, text) }
            postInvalidateOnAnimation()
        }

        private fun Boolean.b() = if (this) "1" else "0"

        // ---- flat direct-touch test bench
        private inner class FakeWindow(val name: String, var x: Float, var y: Float, val w: Float, val h: Float) {
            fun contains(px: Float, py: Float) = px in x..(x + w) && py in y..(y + h)
            var clicks = 0
        }
        private val windows = listOf(FakeWindow("Window A", 0.12f, 0.18f, 0.32f, 0.28f), FakeWindow("Window B", 0.56f, 0.40f, 0.32f, 0.28f))
        private val classifiers = Hand.entries.associateWith { GestureClassifier(settings.gestures) }
        private val machines = Hand.entries.associateWith { GrabMachine(settings.gestures) }
        private val touches = Hand.entries.associateWith { PinchTouch(settings.gestures) }
        private val grabAnchor = HashMap<Hand, FloatArray>()
        private val lastEvent = HashMap<Hand, String>()
        private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 60, 230, 130); strokeCap = Paint.Cap.ROUND }
        private val winPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val winStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 4f }

        private fun dirOf(px: Float, py: Float) = Vec3(px - 0.5f, 0.5f - py, -1f).normalized()

        /** Runs the gesture classifier, grab machine and pinch touch on [frame]; draws mask + windows. */
        fun drawTestBench(c: Canvas, frame: HandFrame, ox: Float, oy: Float, dw: Float, dh: Float, now: Long): List<String> {
            val out = ArrayList<String>()
            val aspect = frame.width.toFloat() / frame.height
            val seen = frame.hands.map { it.hand }.toSet()
            for (h in frame.hands) {
                val shape = HandShapes.measure(h, settings.gestures)
                val g = classifiers.getValue(h.hand).update(shape, now)
                // Mask outline (aspect units back to screen pixels).
                val m = HandMaskBuilder.build(h, aspect, settings.handMaskSize, settings.handMaskSoftness)
                fun sx(ax: Float) = ox + ax / aspect * dw
                fun sy(ay: Float) = oy + (1f - ay) * dh
                for (i in 0 until m.capsuleCount) {
                    val o = i * 5
                    maskPaint.strokeWidth = m.capsules[o + 4] * 2f * dh
                    c.drawLine(sx(m.capsules[o]), sy(m.capsules[o + 1]), sx(m.capsules[o + 2]), sy(m.capsules[o + 3]), maskPaint)
                }
                val path = android.graphics.Path()
                for (i in 0 until m.palmCount) {
                    val px = sx(m.palm[i * 2]); val py = sy(m.palm[i * 2 + 1])
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close(); c.drawPath(path, maskPaint)
                // Grab: palm point over a fake window.
                val (pxn, pyn) = HandRuntime.palmPoint(h)
                val over = windows.indexOfFirst { it.contains(pxn, pyn) }.takeIf { it >= 0 && g == HandGesture.OPEN }
                val mach = machines.getValue(h.hand)
                val ev = mach.update(true, g, over?.let { GrabTarget(it, WindowPart.Body) }, dirOf(pxn, pyn), now)
                if (ev != null) lastEvent[h.hand] = ev.toString()
                if (mach.phase == GrabPhase.GRABBING) {
                    val w = windows[mach.target!!.windowId]
                    val a = grabAnchor.getOrPut(h.hand) { floatArrayOf(pxn - w.x, pyn - w.y) }
                    w.x = pxn - a[0]; w.y = pyn - a[1]
                } else grabAnchor.remove(h.hand)
                // Pinch: click the window under the pinch point.
                val (tx, ty) = HandRuntime.pinchPoint(h)
                val t = touches.getValue(h.hand)
                val pt = TouchPoint(tx, ty)
                if (g == HandGesture.PINCH && !t.active) lastEvent[h.hand] = t.press(pt, dirOf(tx, ty), now).toString()
                else if (g == HandGesture.PINCH) t.move(pt, dirOf(tx, ty), now)?.let { lastEvent[h.hand] = it.toString() }
                else if (t.active) {
                    val e = if (g == HandGesture.FIST) t.cancel() else t.release(pt, now)
                    if (e is com.deskvr.core.interact.TouchEvent.Click) windows.firstOrNull { it.contains(tx, ty) }?.let { it.clicks++ }
                    lastEvent[h.hand] = e.toString()
                }
                dot.color = Color.rgb(255, 92, 168)
                c.drawCircle(ox + tx * dw, oy + ty * dh, 12f, dot)
                out += String.format(Locale.US, "%s: %s  grab %s  reach idx %.2f  last: %s", h.hand.name, g.name, mach.phase.name,
                    shape.index, lastEvent[h.hand] ?: "-")
            }
            for (hand in Hand.entries) if (hand !in seen) {
                classifiers.getValue(hand).handLost(); machines.getValue(hand).update(false, HandGesture.NONE, null, null, now)
                touches.getValue(hand).cancel()
            }
            for ((i, w) in windows.withIndex()) {
                val held = machines.values.any { it.isHolding && it.target?.windowId == i }
                val hovered = machines.values.any { it.phase == GrabPhase.HOVER && it.target?.windowId == i }
                winPaint.color = Color.argb(if (held) 150 else 90, 40, 60, 90)
                winStroke.color = if (held) Color.rgb(138, 184, 255) else if (hovered) Color.argb(200, 138, 184, 255) else Color.argb(120, 255, 255, 255)
                winStroke.strokeWidth = if (held || hovered) 8f else 3f
                val r = android.graphics.RectF(ox + w.x * dw, oy + w.y * dh, ox + (w.x + w.w) * dw, oy + (w.y + w.h) * dh)
                c.drawRoundRect(r, 24f, 24f, winPaint); c.drawRoundRect(r, 24f, 24f, winStroke)
                c.drawText("${w.name}  clicks ${w.clicks}", r.left + 20f, r.top + 44f, text)
            }
            return out
        }
    }
}
