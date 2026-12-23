package com.deskvr.os

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.deskvr.core.os.SiteIcon
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * A website's own icon, fetched from the website itself the way a browser fetches one for a bookmark (no icon
 * service in between, no cookies), then kept on the phone. DeskVR ships no logos (OS8). Blocking.
 */
class WebIcons(private val dir: File) {
    // Its own connection: the PC's one trusts nothing but the PC's certificate.
    private val http = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(6, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS).build()

    /** The icon, or null when the site has none big enough (asked again after a week) or can't be reached now. */
    fun load(url: String): Bitmap? {
        val f = File(dir, SiteIcon.fileName(url))
        if (f.exists()) {
            val age = System.currentTimeMillis() - f.lastModified()
            if (f.length() > 0L) decode(f.readBytes())?.let { return it }
            else if (age in 0..RETRY_MS) return null
        }
        var answered = false
        fun get(address: String, max: Long): ByteArray? = try {
            http.newCall(Request.Builder().url(address).header("User-Agent", UA).build()).execute().use { r ->
                answered = true
                if (!r.isSuccessful) null else r.body.source().let { s -> s.request(max); s.buffer.snapshot().toByteArray() }
            }
        } catch (_: java.io.IOException) { null } catch (_: IllegalArgumentException) { null }

        val tried = HashSet<String>()
        fun icon(address: String): Pair<ByteArray, Bitmap>? {
            if (!tried.add(address)) return null
            val b = get(address, MAX_ICON) ?: return null
            return decode(b)?.takeIf { minOf(it.width, it.height) >= MIN_PX }?.let { b to it }
        }
        val found = SiteIcon.usual(url).firstNotNullOfOrNull { icon(it) }
            ?: get(url, MAX_PAGE)?.let { page -> SiteIcon.inPage(String(page), url).take(4).firstNotNullOfOrNull { icon(it) } }
        Log.d("DeskVR-Home", "icon of $url: ${found?.second?.width ?: if (answered) "none" else "no answer"}")
        if (found == null && !answered) return null // no internet: nothing learned
        dir.mkdirs()
        val part = File(dir, f.name + ".part")
        part.writeBytes(found?.first ?: ByteArray(0)); part.renameTo(f)
        return found?.second
    }

    private fun decode(b: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth !in 1..2048 || o.outHeight !in 1..2048) return null
        return BitmapFactory.decodeByteArray(b, 0, b.size)
    }

    companion object {
        /** A plain mobile browser's name: several sites give anything else no page at all. */
        private const val UA = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36"
        private const val MIN_PX = 96
        private const val MAX_ICON = 600_000L
        private const val MAX_PAGE = 400_000L
        private const val RETRY_MS = 7 * 24 * 3_600_000L
    }
}
