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
import com.deskvr.core.hand.HandGeometry
import com.deskvr.core.hand.LM
import com.deskvr.core.perf.FpsCounter
import com.deskvr.core.perf.ThermalStatus
import com.deskvr.hand.HandFrame
import com.deskvr.hand.HandTracker
import com.deskvr.head.HeadTracker
import com.deskvr.perf.ThermalMonitor
import com.deskvr.settings.SettingsRepository
import java.util.Locale

/**
 * Debug mode: normal (non-stereo) view with the camera feed, landmark overlay, pose/pinch state,
 * FPS, hand latency, head-tracker values and thermal status. Use it outside the headset.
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
    }
}
