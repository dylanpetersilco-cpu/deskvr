package com.deskvr.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.deskvr.core.jarvis.GeminiTts
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The Gemini API key for Jarvis's voice. Kept in its own private preferences, NOT in the app settings, so it
 * never appears in the debug report or the log (which print the settings).
 */
object GeminiKey {
    private const val PREFS = "jarvis_gemini"
    private const val KEY = "api_key"
    fun get(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "")?.trim().orEmpty()
    fun set(context: Context, key: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, key.trim()).apply()
    }
    /** For screens: shows that a key is saved without showing it. */
    fun masked(key: String): String = if (key.length < 8) "" else key.take(4) + "..." + key.takeLast(4)
}

/**
 * Jarvis speaking with a Gemini voice (GeminiTts): sends the line to Google, plays the answer. When it can't
 * (no key, no network, Google refuses, or no answer within [TIMEOUT_MS]) it calls the fallback, which is the
 * phone's own voice, so Jarvis is never silent. Recent lines are remembered, so "Done." or "Yes?" is instant the
 * second time and costs nothing.
 */
class GeminiVoice(
    context: Context,
    private val onSpeaking: (Boolean) -> Unit,
    /** Why a line fell back to the phone's voice (plain words for Dylan), or null after a line Gemini spoke. Worker thread. */
    private val onResult: (String?) -> Unit = {},
) {
    private val app = context.applicationContext
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "jarvis-gemini").apply { isDaemon = true } }
    private val http = OkHttpClient.Builder()
        .connectTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .callTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()
    /** Each new line bumps this; older lines still waiting are dropped, like QUEUE_FLUSH. */
    private val generation = AtomicInteger()
    private val cache = object : LinkedHashMap<String, GeminiTts.Audio>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, GeminiTts.Audio>?) = size > 40
    }
    @Volatile private var track: AudioTrack? = null
    @Volatile var model = GeminiTts.DEFAULT_MODEL
    @Volatile var voice = GeminiTts.DEFAULT_VOICE
    /** After Google refuses the current request shape once, the older one is used. */
    @Volatile private var legacy = false

    fun hasKey(): Boolean = GeminiKey.get(app).isNotEmpty()

    /** Speaks [text]; [fallback] runs (on a worker thread) if Gemini can't. */
    fun say(text: String, fallback: (String) -> Unit) {
        val gen = generation.incrementAndGet()
        stopPlayback()
        if (worker.isShutdown) return // the headset view is closing
        worker.execute {
            if (gen != generation.get()) return@execute
            lastProblem = null
            val audio = try { fetch(text) } catch (e: Exception) {
                Log.w(TAG, "Gemini voice failed (${e.javaClass.simpleName}: ${e.message}); phone voice")
                lastProblem = if (e is java.io.InterruptedIOException) "Google took too long to answer" else "no internet connection to Google (${e.javaClass.simpleName})"
                null
            }
            if (gen != generation.get()) return@execute
            if (audio == null) {
                val why = lastProblem ?: "no audio came back"
                Log.w(TAG, "Jarvis voice: phone voice used because $why")
                onResult(why)
                fallback(text); return@execute
            }
            onResult(null)
            play(audio, gen)
        }
    }

    /** Why the last line could not use Gemini (null = it did, or nothing tried yet). */
    @Volatile var lastProblem: String? = null
        private set

    fun stop() { generation.incrementAndGet(); stopPlayback() }

    fun release() { stop(); worker.shutdownNow() }

    private fun fetch(text: String): GeminiTts.Audio? {
        val key = GeminiKey.get(app)
        if (key.isEmpty()) { lastProblem = "no Gemini key is saved on the phone"; return null }
        val cacheKey = "$model|$voice|$text"
        synchronized(cache) { cache[cacheKey] }?.let { return it }
        val t0 = System.currentTimeMillis()
        var audio = post(key, text, legacy)
        if (audio == null && !legacy && lastCode == 400) {
            legacy = true
            audio = post(key, text, true)
        }
        if (audio != null) {
            synchronized(cache) { cache[cacheKey] = audio }
            Log.i(TAG, "Gemini voice: ${text.length} chars in ${System.currentTimeMillis() - t0} ms ($model, $voice${if (legacy) ", older request shape" else ""})")
        }
        return audio
    }

    @Volatile private var lastCode = 0

    private fun post(key: String, text: String, legacyShape: Boolean): GeminiTts.Audio? {
        val req = Request.Builder()
            .url(GeminiTts.url(model))
            .header("x-goog-api-key", key)
            .post(GeminiTts.requestJson(text, voice, legacyShape).toRequestBody(JSON))
            .build()
        http.newCall(req).execute().use { r ->
            lastCode = r.code
            val body = r.body.string()
            if (!r.isSuccessful) {
                // The message is Google's (it never repeats the key); the key itself is never logged.
                val msg = GeminiTts.errorMessage(body) ?: ""
                Log.w(TAG, "Gemini voice refused: HTTP ${r.code} $msg")
                lastProblem = "Google refused it (${r.code}${if (msg.isNotEmpty()) ": " + msg.take(120) else ""})"
                return null
            }
            return GeminiTts.parse(body).also { if (it == null) { Log.w(TAG, "Gemini voice: answer had no audio"); lastProblem = "Google's answer had no audio" } }
        }
    }

    private fun play(a: GeminiTts.Audio, gen: Int) {
        var t: AudioTrack? = null
        try {
            t = newTrack(a)
            t.write(a.pcm, 0, a.pcm.size and 1.inv())
            if (gen != generation.get()) return
            track = t
            onSpeaking(true)
            t.play()
            // MODE_STATIC: wait for the clip to finish (or be stopped), then say we're done.
            val frames = a.pcm.size / 2
            val endMs = System.currentTimeMillis() + frames * 1000L / a.sampleRate + 300L
            while (System.currentTimeMillis() < endMs && gen == generation.get() && t.playState == AudioTrack.PLAYSTATE_PLAYING &&
                t.playbackHeadPosition < frames) Thread.sleep(20)
        } catch (e: Exception) {
            Log.w(TAG, "Gemini voice playback: ${e.message}")
        } finally {
            if (t != null) {
                if (track === t) track = null
                try { t.stop() } catch (_: Exception) {}
                t.release()
            }
            onSpeaking(false)
        }
    }

    /** Throws when the phone has no free audio track or refuses the format; [play] catches that. */
    private fun newTrack(a: GeminiTts.Audio): AudioTrack =
        AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(a.sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(a.pcm.size.coerceAtLeast(2) and 1.inv())
            .build()

    private fun stopPlayback() { track?.let { try { it.pause(); it.flush() } catch (_: Exception) {} } }

    private companion object {
        const val TAG = "DeskVR-Jarvis"
        const val TIMEOUT_MS = 5000L
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
