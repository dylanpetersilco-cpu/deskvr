package com.deskvr.content

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.opengl.GLES30
import android.opengl.GLUtils
import android.util.Log
import android.util.Size
import android.view.KeyEvent
import android.view.Surface
import com.deskvr.core.interact.TouchEvent
import com.deskvr.core.os.FileItem
import com.deskvr.core.os.FileKind
import com.deskvr.core.os.Files
import com.deskvr.core.screens.ContentResolution
import com.deskvr.gl.Draw
import com.deskvr.gl.GlUtil
import com.deskvr.gl.TextureCopier
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * One of the phone's own photos, videos or songs on a screen (OS5), opened from Home > Files. Pinch: play or
 * pause. Pinch and swipe sideways: the next or previous one in the same folder. [source] is "photo:" or
 * "video:" and the phone's address for the file (core Files.mediaSource); music counts as video without a picture.
 */
class MediaContent(
    private val context: Context,
    source: String,
    /** What was next to it, for swiping through; empty when reopened from a scene. */
    private val album: List<FileItem> = emptyList(),
    /** The picture's shape is known or changed (any thread): the screen takes that shape. */
    private val onAspect: (Float) -> Unit = {},
) : ScreenContent {
    @Volatile override var currentUrl = source
        private set
    private val current: FileItem? get() = album.firstOrNull { Files.mediaSource(it) == currentUrl }
    override val title: String get() = current?.name ?: if (currentUrl.startsWith("photo:")) "Photo" else "Video"
    override val acceptsText = false
    @Volatile override var contentAspect: Float? = null
        private set
    override var frameSerial = 0L
        private set

    // A photo, or a song's cover
    private var photoTex = 0
    private val decoded = AtomicReference<Bitmap?>(null)
    // Video
    private var oesTex = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var surface: Surface? = null
    private var copier: TextureCopier? = null
    private val texMatrix = FloatArray(16)
    private val frameAvailable = AtomicBoolean(false)
    private var copyPending = false
    private var hasFrame = false
    @Volatile private var videoSize = 0 to 0
    @Volatile private var showVideo = false
    @Volatile private var note: String? = "Opening…"
    @Volatile private var playing = false
    @Volatile private var closed = false

    /** Every MediaPlayer call: opening a file can take a moment, and the player likes one caller. */
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "deskvr-media").apply { isDaemon = true } }
    private var player: MediaPlayer? = null

    override val topRowFirst: Boolean get() = !showVideo
    override val texture: Int get() = if (showVideo) (if (hasFrame) copier?.texture ?: 0 else 0) else photoTex

    override fun initGl(draw: Draw, resolution: ContentResolution) {
        copier = TextureCopier(draw)
        oesTex = GlUtil.genOesTexture()
        val st = SurfaceTexture(oesTex)
        st.setOnFrameAvailableListener { frameAvailable.set(true) }
        surfaceTexture = st
        surface = Surface(st)
        open(currentUrl)
    }

    private fun open(source: String) {
        currentUrl = source
        note = "Opening…"
        val uri = Uri.parse(source.substringAfter(':'))
        run {
            player?.release(); player = null; playing = false
            if (closed || source != currentUrl) return@run
            try { if (source.startsWith("photo:")) openPhoto(uri, source) else openVideo(uri, source) } catch (e: Exception) {
                Log.w(TAG, "can't open: ${e.javaClass.simpleName} ${e.message}")
                note = if (e is SecurityException) "Allow photos and videos for DeskVR in the phone's settings." else "This file can't be opened."
            }
        }
    }

    private fun run(task: () -> Unit) { try { worker.execute { try { task() } catch (e: Exception) { Log.w(TAG, "media: ${e.message}") } } } catch (_: java.util.concurrent.RejectedExecutionException) { } }

    private fun openPhoto(uri: Uri, source: String) {
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            // The headset draws plain sRGB; the camera saves wider colours, which looked washed out unconverted.
            d.setTargetColorSpace(android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB))
            val k = MAX_PX / maxOf(info.size.width, info.size.height).toFloat()
            if (k < 1f) d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
        }
        if (source == currentUrl) show(bmp) else bmp.recycle()
    }

    private fun show(bmp: Bitmap) {
        decoded.getAndSet(bmp)?.recycle()
        aspect(bmp.width, bmp.height)
        showVideo = false
        note = null
    }

    private fun aspect(w: Int, h: Int) {
        val a = w.toFloat() / h
        if (a != contentAspect) { contentAspect = a; onAspect(a) }
    }

    private fun openVideo(uri: Uri, source: String) {
        val p = MediaPlayer()
        player = p
        p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
        p.setSurface(surface)
        p.setOnVideoSizeChangedListener { _, w, h -> if (w > 0 && h > 0 && source == currentUrl) { videoSize = w to h; aspect(w, h); showVideo = true } }
        p.setOnCompletionListener { run { playing = false; if (current?.kind == FileKind.MUSIC) step(1) else note = "Pinch to play again" } }
        p.setOnErrorListener { _, what, extra -> Log.w(TAG, "player error $what $extra"); playing = false; note = "The phone can't play this file."; true }
        p.setDataSource(context, uri)
        p.prepare()
        if (p.videoWidth <= 0) show(cover(uri))
        note = null
        p.start()
        playing = true
    }

    /** A song has no picture of its own: its album cover, or its name on a quiet card. */
    private fun cover(uri: Uri): Bitmap = try { context.contentResolver.loadThumbnail(uri, Size(1024, 1024), null).let { b ->
        if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
    } } catch (_: Exception) {
        val b = Bitmap.createBitmap(1024, 576, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 1024f, 576f, 0xFF26324A.toInt(), 0xFF11151D.toInt(), Shader.TileMode.CLAMP)
        c.drawPaint(p); p.shader = null
        p.color = -1; p.textSize = 52f; p.typeface = Typeface.DEFAULT_BOLD; p.textAlign = Paint.Align.CENTER
        c.drawText(android.text.TextUtils.ellipsize(title, android.text.TextPaint(p), 920f, android.text.TextUtils.TruncateAt.END).toString(), 512f, 306f, p)
        b
    }

    override fun updateGl(nowMs: Long, inView: Boolean) {
        decoded.getAndSet(null)?.let { bmp ->
            GlUtil.deleteTexture(photoTex)
            photoTex = GlUtil.genTexture()
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, photoTex)
            GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, GlUtil.mipLevels(bmp.width, bmp.height), GLES30.GL_RGBA8, bmp.width, bmp.height)
            GlUtil.setSharpParams()
            GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, if (bmp.config == Bitmap.Config.ARGB_8888) bmp else bmp.copy(Bitmap.Config.ARGB_8888, false))
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
            bmp.recycle()
            frameSerial++
        }
        // Every frame is taken, also out of view (else the player waits for a free buffer and stalls), but copied only in view.
        if (frameAvailable.getAndSet(false)) { surfaceTexture?.let { it.updateTexImage(); it.getTransformMatrix(texMatrix) }; copyPending = true }
        val (w, h) = videoSize
        if (copyPending && inView && w > 0) {
            copyPending = false
            copier?.ensure(w, h)
            copier?.copy(oesTex, texMatrix)
            hasFrame = true
            frameSerial++
        }
    }

    override fun setResolution(resolution: ContentResolution) = Unit
    override fun pointer(action: PointerAction, u: Float, v: Float) = Unit

    private var downU = 0f; private var downV = 0f
    private var tapDone = true

    override fun touch(ev: TouchEvent) {
        when (ev) {
            is TouchEvent.Down -> tapDone = false
            is TouchEvent.DragStart -> { tapDone = true; downU = ev.from.u; downV = ev.from.v }
            is TouchEvent.DragEnd -> {
                val du = ev.at.u - downU
                if (kotlin.math.abs(du) > SWIPE && kotlin.math.abs(du) > kotlin.math.abs(ev.at.v - downV)) step(if (du < 0f) 1 else -1)
            }
            is TouchEvent.DragMove, is TouchEvent.LongPressEnd -> Unit
            // However long the pinch was held (Dylan's last a second or more), without a swipe it is a tap.
            is TouchEvent.Click, is TouchEvent.LongPress, TouchEvent.Cancel -> if (!tapDone) { tapDone = true; toggle() }
        }
    }

    private fun toggle() = run {
        val p = player ?: return@run
        if (p.isPlaying) { p.pause(); playing = false; note = "Paused  ${clock(p.currentPosition)} / ${clock(p.duration)}" }
        else { p.start(); playing = true; note = null }
    }

    /** The next (+1) or previous (-1) one in the folder. */
    private fun step(by: Int) {
        val i = album.indexOfFirst { Files.mediaSource(it) == currentUrl }
        val next = album.getOrNull(i + by)?.let { Files.mediaSource(it) } ?: return
        if (i >= 0) open(next)
    }

    /** VR paused (home button, a call): no sound from a view nobody sees. */
    fun pauseForBackground() { if (playing) toggle() }

    private fun clock(ms: Int) = (ms / 1000).let { "%d:%02d".format(it / 60, it % 60) }

    override fun key(event: KeyEvent) {
        if (event.action != KeyEvent.ACTION_DOWN) return
        when (event.keyCode) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> toggle()
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT -> step(1)
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> step(-1)
        }
    }
    override fun text(text: String) = Unit
    override fun status(): String? = note

    override fun releaseGl() {
        closed = true
        run { player?.release(); player = null; surface?.release(); surface = null }
        worker.shutdown()
        surfaceTexture?.setOnFrameAvailableListener(null)
        surfaceTexture?.release(); surfaceTexture = null
        copier?.release(); copier = null
        GlUtil.deleteTexture(oesTex); oesTex = 0
        GlUtil.deleteTexture(photoTex); photoTex = 0
        decoded.getAndSet(null)?.recycle()
    }

    companion object {
        private const val TAG = "DeskVR-Media"
        private const val MAX_PX = 2048f
        /** Sideways swipe across this share of the screen changes picture. */
        private const val SWIPE = 0.12f
    }
}
