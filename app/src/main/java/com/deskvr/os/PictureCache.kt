package com.deskvr.os

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.net.Uri
import android.opengl.GLES30
import android.opengl.GLUtils
import android.os.SystemClock
import android.util.Log
import android.util.Size
import com.deskvr.gl.GlUtil
import com.deskvr.net.PcApi
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

/**
 * The little pictures on Home's wall: app icons and photo, video and file previews, each a small mipmapped
 * texture. Asked for by key while a tile is visible, loaded off the GL thread, the least recently seen thrown
 * away. Keys: "app:<package/activity>", "pkg:<package>", "pc:<Start menu id>", "media:<content address>",
 * "pcfile:<path>", "web:<address>" (the site's own icon). Icons all come out in one shape. GL thread, except the loading itself.
 */
class PictureCache(private val context: Context, private val pcApi: PcApi) {
    private class Entry { var texture = 0; @Volatile var seen = 0L; var failedMs = 0L; var loading = false }
    private val entries = HashMap<String, Entry>()
    private val done = ConcurrentLinkedQueue<Triple<Int, String, Bitmap?>>()
    private val skipped = ConcurrentLinkedQueue<Pair<Int, String>>()
    /** Websites can be slow or blocked: on threads of their own. */
    private val web = Executors.newFixedThreadPool(3) { r -> Thread(r, "deskvr-web-icons").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private val phone = Executors.newFixedThreadPool(2) { r -> Thread(r, "deskvr-pictures").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    /** The PC's pictures wait on their own thread, so an unreachable PC never holds up the phone's. */
    private val pc = Executors.newSingleThreadExecutor { r -> Thread(r, "deskvr-pc-pictures").apply { isDaemon = true } }
    /** Kept between sessions, so PC programs still have their icons while the PC is off. */
    private val iconDir = File(context.filesDir, "os/pc_icons")
    @Volatile private var frame = 0L
    private var generation = 0
    private val webIcons = WebIcons(File(context.filesDir, "os/web_icons"))

    /** The texture for [key], or 0 while it loads (or if there is none). */
    fun get(key: String): Int {
        val e = entries.getOrPut(key) { Entry() }
        e.seen = frame
        val retry = e.failedMs == 0L || ((isPc(key) || key.startsWith("web")) && SystemClock.uptimeMillis() - e.failedMs > RETRY_MS)
        if (e.texture == 0 && !e.loading && retry) {
            e.loading = true
            val gen = generation
            (if (isPc(key)) pc else if (key.startsWith("web")) web else phone).execute {
                // Scrolled past before its turn came: not loaded, and asked for again when it is back in view.
                if (frame - e.seen > SKIP_FRAMES) { skipped.add(gen to key); return@execute }
                val b = try { load(key) } catch (ex: Exception) { Log.d(TAG, "$key: ${ex.message}"); null } catch (ex: OutOfMemoryError) { null }
                done.add(Triple(gen, key, b))
            }
        }
        return e.texture
    }

    /** [key] was tried and has no picture. */
    fun missing(key: String): Boolean = entries[key]?.let { it.failedMs != 0L } == true

    /** Once a frame: a few finished pictures go to the graphics chip. */
    fun step() {
        frame++
        while (true) { val (gen, key) = skipped.poll() ?: break; if (gen == generation) entries[key]?.loading = false }
        repeat(UPLOADS_PER_FRAME) {
            val (gen, key, bmp) = done.poll() ?: return@repeat
            val e = entries[key]
            if (gen != generation || e == null) { bmp?.recycle(); return@repeat }
            e.loading = false
            if (bmp == null) e.failedMs = SystemClock.uptimeMillis() else { e.failedMs = 0L; e.texture = upload(bmp); bmp.recycle() }
        }
        if (entries.size > MAX) entries.entries.filter { !it.value.loading }.sortedBy { it.value.seen }.take(entries.size - MAX + 20).forEach { (k, e) ->
            if (e.seen < frame - 2) { GlUtil.deleteTexture(e.texture); entries.remove(k) }
        }
    }

    /** The GL context is gone, and every texture with it. */
    fun onContextLost() { generation++; entries.clear() }

    fun release() {
        for (e in entries.values) GlUtil.deleteTexture(e.texture)
        entries.clear(); generation++
        phone.shutdownNow(); pc.shutdownNow(); web.shutdownNow()
    }

    private fun isPc(key: String) = key.startsWith("pc")

    private fun upload(b: Bitmap): Int {
        val t = GlUtil.genTexture()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t)
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, GlUtil.mipLevels(b.width, b.height), GLES30.GL_RGBA8, b.width, b.height)
        GlUtil.setSharpParams()
        GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, b)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        return t
    }

    private fun load(key: String): Bitmap? {
        val v = key.substringAfter(':')
        val pm = context.packageManager
        return when (key.substringBefore(':')) {
            "app" -> icon(pm.getActivityIcon(ComponentName.unflattenFromString(v) ?: return null))
            "pkg" -> icon(pm.getApplicationIcon(v))
            "media" -> square(context.contentResolver.loadThumbnail(Uri.parse(v), Size(SIZE * 2, SIZE * 2), null))
            "pcfile" -> decode(pcApi.homeFileThumb(v))?.let { square(it) }
            "pc" -> {
                val f = File(iconDir, Integer.toHexString(v.hashCode()) + "_" + v.length + ".png")
                val b = (if (f.exists()) decode(f.readBytes()) else null) ?: run {
                    val bytes = pcApi.homeAppIcon(v)
                    decode(bytes)?.also {
                        // Written beside it first: a half-written file would stay a missing icon for ever.
                        iconDir.mkdirs(); val part = File(iconDir, f.name + ".part"); part.writeBytes(bytes); part.renameTo(f)
                    }
                }
                b?.let { plated(it) }
            }
            "web" -> webIcons.load(v)?.let { plated(it) }
            else -> null
        }
    }

    private fun decode(b: ByteArray): Bitmap? = BitmapFactory.decodeByteArray(b, 0, b.size)

    private fun icon(d: android.graphics.drawable.Drawable): Bitmap {
        val b = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        if (d is AdaptiveIconDrawable) {
            // Made to be cut to any shape: both layers are half as big again as what shows.
            val over = (SIZE * AdaptiveIconDrawable.getExtraInsetFraction()).toInt()
            for (layer in listOfNotNull(d.background, d.foreground)) { layer.setBounds(-over, -over, SIZE + over, SIZE + over); layer.draw(c) }
            return shaped(b)
        }
        d.setBounds(0, 0, SIZE, SIZE)
        d.draw(c)
        return plated(b)
    }

    /**
     * An icon made as a square (or rounded square) becomes a circle: its own edge colour is carried out to the
     * circle and its picture sits a little smaller inside, so nothing is cut off. One with a busy edge is cut
     * to the circle as it is, and one with an outline of its own sits on a light circle.
     */
    private fun plated(src0: Bitmap): Bitmap {
        val src = if (src0.config == Bitmap.Config.HARDWARE) src0.copy(Bitmap.Config.ARGB_8888, false) else src0
        val w = src.width - 1; val h = src.height - 1; val m = maxOf(w / 16, 1)
        val top = src.getPixel(w / 2, m); val bottom = src.getPixel(w / 2, h - m)
        val left = src.getPixel(m, h / 2); val right = src.getPixel(w - m, h / 2)
        val solid = listOf(top, bottom, left, right).all { android.graphics.Color.alpha(it) > 250 }
        val middle = mean(top, bottom)
        val even = solid && apart(left, middle) < EVEN && apart(right, middle) < EVEN && apart(top, bottom) < 3 * EVEN
        val corners = listOf(m to m, w - m to m, m to h - m, w - m to h - m).all { (x, y) -> android.graphics.Color.alpha(src.getPixel(x, y)) > 250 }
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val s = SIZE.toFloat()
        val colors = when { even -> top to bottom; solid && corners -> null; else -> 0xFFF7F9FC.toInt() to 0xFFD3DAE6.toInt() }
        val inset = when { even -> s * (1f - IN_CIRCLE) / 2f; colors == null -> 0f; else -> s * 0.2f }
        // The edge's colours reach the picture's own top and bottom, so the two meet without a step.
        if (colors != null) c.drawPaint(Paint().apply { shader = LinearGradient(0f, inset, 0f, s - inset, colors.first, colors.second, Shader.TileMode.CLAMP) })
        c.drawBitmap(src, null, RectF(inset, inset, s - inset, s - inset), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        return shaped(out)
    }

    private fun mean(a: Int, b: Int): Int = android.graphics.Color.rgb(
        (android.graphics.Color.red(a) + android.graphics.Color.red(b)) / 2, (android.graphics.Color.green(a) + android.graphics.Color.green(b)) / 2,
        (android.graphics.Color.blue(a) + android.graphics.Color.blue(b)) / 2)

    /** The biggest difference in any one colour, 0..255. */
    private fun apart(a: Int, b: Int): Int = maxOf(
        kotlin.math.abs(android.graphics.Color.red(a) - android.graphics.Color.red(b)), kotlin.math.abs(android.graphics.Color.green(a) - android.graphics.Color.green(b)),
        kotlin.math.abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b)))

    /** Cut to the tile's shape, a circle. */
    private fun shaped(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        val s = SIZE.toFloat()
        Canvas(out).drawRoundRect(0f, 0f, s, s, s * ICON_CORNER, s * ICON_CORNER, p)
        return out
    }

    /** The middle of [src] as a square with rounded corners. */
    private fun square(src0: Bitmap): Bitmap {
        val src = if (src0.config == Bitmap.Config.HARDWARE) src0.copy(Bitmap.Config.ARGB_8888, false) else src0
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val k = SIZE / minOf(src.width, src.height).toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        p.shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(k, k); postTranslate((SIZE - src.width * k) / 2f, (SIZE - src.height * k) / 2f) })
        }
        Canvas(out).drawRoundRect(0f, 0f, SIZE.toFloat(), SIZE.toFloat(), SIZE * 0.12f, SIZE * 0.12f, p)
        return out
    }

    companion object {
        private const val TAG = "DeskVR-Home"
        private const val SIZE = 192
        private const val MAX = 220
        private const val UPLOADS_PER_FRAME = 2
        private const val RETRY_MS = 15_000L
        private const val SKIP_FRAMES = 20
        /** Edge colours closer than this count as one colour. */
        private const val EVEN = 24
        /** Corner radius of an icon as a share of its width: a circle (Dylan picked it, 23 Dec). The plates behind letters use the same. */
        const val ICON_CORNER = 0.5f
        /** How much of the circle an icon's own square picture takes: its corners stay inside. */
        private const val IN_CIRCLE = 0.8f
    }
}
