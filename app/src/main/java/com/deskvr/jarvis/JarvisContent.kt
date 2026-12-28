package com.deskvr.jarvis

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.SystemClock
import android.text.TextPaint
import android.view.KeyEvent
import com.deskvr.content.PointerAction
import com.deskvr.content.ScreenContent
import com.deskvr.core.screens.ContentResolution
import com.deskvr.gl.Draw
import com.deskvr.gl.GlUtil
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min
import kotlin.math.sin

/**
 * Jarvis's own screen: a glowing ring that pulses with your voice, what you said and what Jarvis
 * answered, and what you can say. It is a normal DeskVR screen, so it can be moved, resized, saved in
 * a scene and closed like any other.
 *
 * The picture is drawn on a background thread (never the GL thread) at most [FPS] times a second, and
 * only when something changed; the GL thread just uploads the finished picture.
 */
class JarvisContent(private val jarvis: JarvisController) : ScreenContent {
    override val title = "Jarvis"
    override val topRowFirst = true
    override val acceptsText = false
    override var frameSerial = 0L
        private set
    override var texture = 0
        private set
    private var texW = 0
    private var texH = 0
    private var res = ContentResolution(1280, 720)
    private val painter = Executors.newSingleThreadExecutor { r -> Thread(r, "deskvr-jarvis-screen").apply { isDaemon = true } }
    private val ready = AtomicReference<Bitmap?>(null)
    @Volatile private var drawing = false
    private var lastDrawMs = 0L
    private var lastView: JarvisController.View? = null
    private var lastLevel = -1f
    private var released = false

    override fun initGl(draw: Draw, resolution: ContentResolution) { res = resolution }

    override fun updateGl(nowMs: Long, inView: Boolean) {
        if (released) return
        ready.getAndSet(null)?.let { upload(it) }
        val minGap = if (inView) 1000L / FPS else 500L
        if (drawing || nowMs - lastDrawMs < minGap) return
        val v = jarvis.view
        val lvl = jarvis.level
        // The ring breathes slowly even in silence, so redraw while listening; otherwise only on change.
        val animate = v.enabled && v.state == JarvisVoice.State.LISTENING && !v.asleep
        if (v === lastView && !animate && kotlin.math.abs(lvl - lastLevel) < 0.03f && texture != 0) return
        lastView = v; lastLevel = lvl; lastDrawMs = nowMs
        val (w, h) = pictureSize()
        drawing = true
        try {
            painter.execute {
                try { ready.getAndSet(render(v, lvl, w, h, SystemClock.uptimeMillis()))?.recycle() } catch (_: Throwable) { } finally { drawing = false }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { drawing = false }
    }

    /** The picture is drawn at most 1280 pixels wide (text stays sharp; drawing stays cheap). */
    private fun pictureSize(): Pair<Int, Int> {
        val aspect = (res.width.toFloat() / res.height).coerceIn(0.4f, 4f)
        val w = min(1280, res.width.coerceAtLeast(320))
        return w to (w / aspect).toInt().coerceIn(180, 1600)
    }

    private fun upload(bmp: Bitmap) {
        if (released) { bmp.recycle(); return }
        if (texture == 0 || bmp.width != texW || bmp.height != texH) {
            GlUtil.deleteTexture(texture)
            texture = GlUtil.genTexture()
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, GlUtil.mipLevels(bmp.width, bmp.height), GLES30.GL_RGBA8, bmp.width, bmp.height)
            GlUtil.setSharpParams()
            texW = bmp.width; texH = bmp.height
        } else {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        }
        GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, bmp)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        bmp.recycle()
        frameSerial++
    }

    override fun setResolution(resolution: ContentResolution) { if (resolution != res) { res = resolution; lastView = null } }
    override fun pointer(action: PointerAction, u: Float, v: Float) = Unit
    override fun key(event: KeyEvent) = Unit
    override fun text(text: String) = Unit
    override fun status(): String? = null

    override fun releaseGl() {
        released = true
        GlUtil.deleteTexture(texture); texture = 0
        painter.shutdown()
        ready.getAndSet(null)?.recycle()
    }

    companion object {
        private const val FPS = 12
        private val CYAN = Color.rgb(84, 214, 255)
        private val TEXT = Color.rgb(232, 240, 250)
        private val MUTED = Color.rgb(140, 160, 185)

        /** Draws the whole screen (any thread). */
        fun render(v: JarvisController.View, level: Float, w: Int, h: Int, nowMs: Long): Bitmap {
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val u = w / 1280f // layout unit: designed at 1280 wide
            val bg = Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Color.rgb(8, 14, 28), Color.rgb(4, 7, 16), Shader.TileMode.CLAMP) }
            c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

            // ---- left: the ring
            val cx = 230f * u; val cy = h * 0.42f
            val listening = v.enabled && v.state == JarvisVoice.State.LISTENING && !v.asleep
            val breathe = if (listening) 0.5f + 0.5f * sin(nowMs / 600.0).toFloat() else 0f
            val r = 120f * u * (1f + 0.10f * level + 0.03f * breathe)
            val ringColor = when {
                !v.enabled -> MUTED
                v.asleep -> Color.rgb(120, 130, 170)
                v.state == JarvisVoice.State.LISTENING -> CYAN
                v.state == JarvisVoice.State.LOADING -> Color.rgb(255, 200, 90)
                else -> Color.rgb(255, 120, 110)
            }
            val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(cx, cy, r * 1.8f, intArrayOf(withAlpha(ringColor, 90 + (100 * level).toInt()), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            }
            c.drawCircle(cx, cy, r * 1.8f, glow)
            val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = ringColor; strokeWidth = 10f * u }
            c.drawCircle(cx, cy, r, ring)
            ring.strokeWidth = 3f * u; ring.alpha = 160
            c.drawCircle(cx, cy, r * 0.78f, ring)
            // Segments around the outside, like a dial.
            ring.strokeWidth = 6f * u; ring.alpha = 200
            val oval = RectF(cx - r * 1.18f, cy - r * 1.18f, cx + r * 1.18f, cy + r * 1.18f)
            val spin = (nowMs / 40L % 360L).toFloat()
            for (k in 0 until 6) c.drawArc(oval, spin * (if (listening) 1f else 0f) + k * 60f, 34f, false, ring)
            val core = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(ringColor, 70 + (150 * level).toInt()) }
            c.drawCircle(cx, cy, r * 0.55f * (0.8f + 0.4f * level), core)

            val title = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT; textSize = 54f * u; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); textAlign = Paint.Align.CENTER }
            c.drawText("JARVIS", cx, cy + r + 90f * u, title)
            val sub = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = MUTED; textSize = 26f * u; textAlign = Paint.Align.CENTER }
            val stateLine = when {
                !v.enabled -> "Off (Settings > Jarvis)"
                v.asleep -> "Asleep: say \"Jarvis, wake up\""
                v.waitingFor != null -> v.waitingFor
                else -> when (v.state) {
                    JarvisVoice.State.LISTENING -> "Listening for \"Jarvis\""
                    JarvisVoice.State.LOADING -> "Getting ready..."
                    JarvisVoice.State.PAUSED -> "Paused: the microphone is busy"
                    JarvisVoice.State.NO_PERMISSION -> "Needs microphone permission"
                    JarvisVoice.State.NO_MICROPHONE -> "Can't open the microphone"
                    JarvisVoice.State.FAILED -> "Not working: ${v.stateDetail.take(40)}"
                    JarvisVoice.State.OFF -> "Off"
                }
            }
            c.drawText(stateLine, cx, cy + r + 130f * u, sub)
            if (v.timerEndsAtMs != 0L) {
                val left = ((v.timerEndsAtMs - nowMs) / 1000L).coerceAtLeast(0L)
                sub.color = CYAN
                c.drawText(String.format(Locale.US, "Timer %d:%02d", left / 60, left % 60), cx, cy + r + 168f * u, sub)
            }

            // ---- right: conversation
            val x0 = 470f * u
            val right = w - 40f * u
            val talkTop = 50f * u
            val talkBottom = h * 0.62f
            val panel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(60, 120, 170, 255) }
            c.drawRoundRect(RectF(x0 - 20f * u, talkTop - 20f * u, right + 10f * u, talkBottom + 10f * u), 24f * u, 24f * u, panel)
            val you = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = MUTED; textSize = 30f * u }
            val him = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT; textSize = 32f * u }
            val lineH = 44f * u
            val rows = ArrayList<Pair<TextPaint, String>>()
            for (l in v.lines) {
                val p = if (l.fromJarvis) him else you
                val prefix = if (l.fromJarvis) "Jarvis: " else "You: "
                for ((i, part) in wrap(prefix + l.text, p, right - x0).withIndex()) rows += p to (if (i == 0) part else "   $part")
            }
            if (v.partial.isNotBlank()) rows += you to "... ${v.partial}"
            if (rows.isEmpty()) rows += you to "Say \"Jarvis\" and then what you want."
            val fit = ((talkBottom - talkTop) / lineH).toInt().coerceAtLeast(1)
            var y = talkTop + 30f * u
            for ((p, text) in rows.takeLast(fit)) { c.drawText(text, x0, y, p); y += lineH }

            // ---- bottom: what you can say (a different group every few seconds)
            val groups = v.examples
            if (groups.isNotEmpty()) {
                val top = talkBottom + 60f * u
                val head = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = CYAN; textSize = 28f * u; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD) }
                val item = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT; textSize = 27f * u }
                val g = groups[((nowMs / 6000L) % groups.size).toInt()]
                c.drawText("Try saying (${g.first})", x0, top, head)
                var yy = top + 42f * u
                var xx = x0
                for (ex in g.second) {
                    val t = "\"Jarvis, $ex\""
                    val tw = item.measureText(t) + 36f * u
                    if (xx + tw > right) { xx = x0; yy += 40f * u }
                    if (yy > h - 20f * u) break
                    c.drawText(t, xx, yy, item)
                    xx += tw
                }
            }
            return b
        }

        private fun withAlpha(c: Int, a: Int) = Color.argb(a.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))

        /** Splits [text] into lines no wider than [maxW]. */
        private fun wrap(text: String, p: Paint, maxW: Float): List<String> {
            val out = ArrayList<String>()
            var line = StringBuilder()
            for (word in text.split(' ')) {
                val trial = if (line.isEmpty()) word else "$line $word"
                if (p.measureText(trial) <= maxW || line.isEmpty()) { line = StringBuilder(trial) } else { out += line.toString(); line = StringBuilder(word) }
            }
            if (line.isNotEmpty()) out += line.toString()
            return out
        }
    }
}
