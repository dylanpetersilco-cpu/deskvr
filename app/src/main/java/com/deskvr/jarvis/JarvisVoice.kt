package com.deskvr.jarvis

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import com.deskvr.core.jarvis.JarvisCatalog
import com.deskvr.core.jarvis.Pcm
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService

/**
 * Jarvis's ears: offline speech recognition with Vosk (Apache-2.0, alphacep/vosk-api) and its small US
 * English model (vosk-model-small-en-us-0.15, Apache-2.0, from Maven Central as com.alphacephei:vosk-model-en).
 * Nothing leaves the phone and no network is needed.
 *
 * Two recognisers share the model:
 *  - COMMANDS: limited to Jarvis's sentences (a grammar), so commands are heard accurately;
 *  - FREE_TEXT: any English, for the answer to "Search for what?" and dictation.
 *
 * One worker thread owns the model, both recognisers and the microphone. Sound comes from our own
 * microphone, or, while a recording with sound runs, from the recording's microphone (only one app part
 * can hold the microphone reliably), handed in through [feedExternal48k].
 */
class JarvisVoice(private val context: Context, private val listener: Listener) {

    interface Listener {
        /** A whole sentence. Worker thread. */
        fun onHeard(text: String, freeText: Boolean, confidence: Float, alt: String? = null)
        /** Words so far in the sentence being spoken (for the screen). Worker thread. */
        fun onPartial(text: String) {}
        fun onState(state: State, detail: String) {}
        /** Microphone loudness 0..1, about 10 times a second. Worker thread. */
        fun onLevel(level: Float) {}
    }

    enum class State { OFF, LOADING, LISTENING, PAUSED, NO_PERMISSION, NO_MICROPHONE, FAILED }

    @Volatile private var running = false
    private var thread: Thread? = null
    @Volatile private var pendingGrammar: String? = null
    @Volatile var freeText = false
    /** While Jarvis itself is talking: what the microphone hears is thrown away (it would hear itself). */
    @Volatile var muted = false
    /** Microphone released for someone else (dictation): no listening at all until false again. */
    @Volatile var paused = false
    /** Sound comes from [feedExternal48k] instead of our own microphone. */
    @Volatile var external = false
        private set
    private val externalQueue = LinkedBlockingQueue<ShortArray>(64)
    private val down = Pcm.Down3()
    @Volatile var state = State.OFF
        private set

    /** Starts listening (loads the model the first time, about a second). [grammar] = the command sentences. */
    fun start(grammar: List<String>) {
        pendingGrammar = JSONArray(grammar).toString()
        if (running) return
        running = true
        // A new generation: an old thread still loading the model (stop() waits only a second) ends by itself
        // instead of running beside this one and opening a second microphone.
        val gen = ++generation
        thread = Thread({ loop(gen) }, "deskvr-jarvis-ears").apply { isDaemon = true; start() }
    }

    /** Stops and frees the microphone and the model. Blocks up to a second. */
    fun stop() {
        running = false
        thread?.let { t -> t.interrupt(); try { t.join(1000) } catch (_: InterruptedException) {} }
        thread = null
        setState(State.OFF, "")
    }

    /** New command sentences (scene names changed). Applied between sentences. */
    fun setGrammar(grammar: List<String>) { pendingGrammar = JSONArray(grammar).toString() }

    /** Use sound handed in from the recording (true), or our own microphone again (false). */
    fun useExternal(on: Boolean) {
        if (external == on) return
        externalQueue.clear()
        external = on
        Log.i(TAG, if (on) "Listening through the recording's microphone" else "Listening through Jarvis's own microphone")
    }

    /** 48 kHz 16-bit mono bytes from the recording's microphone. Any thread; never blocks. */
    fun feedExternal48k(bytes: ByteArray, count: Int) {
        if (!external || !running || count <= 0) return
        val s = ShortArray(count / 2)
        val n = Pcm.bytesToShorts(bytes, count, s)
        val out = ShortArray(n / 3 + 2)
        val m = synchronized(down) { down.process(s, n, out) }
        if (m > 0) externalQueue.offer(out.copyOf(m))
    }

    private fun setState(s: State, detail: String) {
        if (state == s) return
        state = s
        Log.i(TAG, "Jarvis listening state: $s $detail")
        listener.onState(s, detail)
    }

    @Volatile private var generation = 0

    private fun loop(gen: Int) {
        setState(State.LOADING, "")
        var model: Model? = null
        var commands: Recognizer? = null
        var free: Recognizer? = null
        var mic: AudioRecord? = null
        var micRate = SAMPLE_RATE
        try {
            val path = try {
                StorageService.sync(context, MODEL_ASSET, MODEL_DIR)
            } catch (e: Exception) {
                Log.e(TAG, "speech model unpack failed", e); setState(State.FAILED, "speech model missing: ${e.message}"); return
            }
            val t0 = SystemClock.uptimeMillis()
            model = Model(path)
            free = Recognizer(model, SAMPLE_RATE.toFloat()).apply { setWords(true) }
            commands = Recognizer(model, SAMPLE_RATE.toFloat(), pendingGrammar ?: "[\"jarvis\",\"[unk]\"]").apply { setWords(true) }
            pendingGrammar = null
            Log.i(TAG, "Speech model ready in ${SystemClock.uptimeMillis() - t0} ms")
            val buf = ShortArray(SAMPLE_RATE / 10) // 100 ms
            val raw = ShortArray(48_000 / 10)
            var lastLevelMs = 0L
            var lastMode = freeText
            var wasMuted = false
            var lastPartial = ""
            var micRetryAtMs = 0L
            while (running && gen == generation) {
                pendingGrammar?.let { g -> pendingGrammar = null; commands!!.setGrammar(g); Log.i(TAG, "Command list updated") }
                if (paused) {
                    mic?.let { try { it.stop() } catch (_: Exception) {}; it.release() }; mic = null
                    setState(State.PAUSED, "")
                    Thread.sleep(100); continue
                }
                // Sound: from the recording, or our own microphone.
                var n: Int
                if (external) {
                    mic?.let { try { it.stop() } catch (_: Exception) {}; it.release() }; mic = null
                    val chunk = externalQueue.poll(200, TimeUnit.MILLISECONDS) ?: continue
                    n = minOf(chunk.size, buf.size)
                    System.arraycopy(chunk, 0, buf, 0, n)
                    setState(State.LISTENING, "recording's microphone")
                } else {
                    if (mic == null) {
                        if (SystemClock.uptimeMillis() < micRetryAtMs) { Thread.sleep(200); continue }
                        val opened = openMic()
                        if (opened == null) { micRetryAtMs = SystemClock.uptimeMillis() + 3000L; continue }
                        mic = opened.first; micRate = opened.second
                        setState(State.LISTENING, "")
                    }
                    if (micRate == SAMPLE_RATE) {
                        n = mic.read(buf, 0, buf.size)
                    } else {
                        val got = mic.read(raw, 0, raw.size)
                        n = if (got > 0) micDown.process(raw, got, buf) else got
                    }
                    if (n < 0) {
                        Log.w(TAG, "microphone read failed ($n): reopening")
                        mic.release(); mic = null; micRetryAtMs = SystemClock.uptimeMillis() + 1000L
                        continue
                    }
                }
                if (n == 0) continue
                val now = SystemClock.uptimeMillis()
                if (now - lastLevelMs >= 100L) { lastLevelMs = now; listener.onLevel(if (muted) 0f else Pcm.level(buf, n)) }
                if (muted) { wasMuted = true; continue }
                if (wasMuted) { wasMuted = false; commands!!.reset(); free!!.reset(); utterance.clear() }
                val mode = freeText
                if (mode != lastMode) { lastMode = mode; (if (mode) free else commands)!!.reset(); lastPartial = ""; utterance.clear() }
                val rec = (if (mode) free else commands)!!
                if (!mode) utterance.add(buf, n)
                if (rec.acceptWaveForm(buf, n)) {
                    val json = rec.result
                    val text = Pcm.text(json)
                    lastPartial = ""
                    // "Jarvis, open <a name the command list doesn't have>": hear the same sound again with the
                    // free-form recogniser for the name. Only for "open" sentences, so it costs nothing otherwise.
                    val alt = if (!mode && JarvisCatalog.openVerbOf(JarvisCatalog.stripWake(text) ?: text) != null) {
                        try {
                            val t0 = SystemClock.uptimeMillis()
                            free!!.reset()
                            // In 100 ms steps: a pause inside the sentence can end a part early, so every part is kept.
                            val parts = ArrayList<String>()
                            var at = 0
                            while (at < utterance.size) {
                                val step = minOf(buf.size, utterance.size - at)
                                val chunk = utterance.data.copyOfRange(at, at + step)
                                if (free.acceptWaveForm(chunk, step)) parts += Pcm.text(free.result)
                                at += step
                            }
                            parts += Pcm.text(free.finalResult)
                            free.reset()
                            parts.filter { it.isNotBlank() }.joinToString(" ")
                                .also { Log.i(TAG, "Open: re-heard \"$it\" in ${SystemClock.uptimeMillis() - t0} ms") }
                        } catch (e: Exception) { Log.w(TAG, "re-hearing failed: ${e.message}"); null }
                    } else null
                    utterance.clear()
                    if (text.isNotBlank() && text != "[unk]") listener.onHeard(text, mode, Pcm.averageConfidence(json), alt)
                } else {
                    val p = Pcm.text(rec.partialResult.replace("\"partial\"", "\"text\""))
                    if (p != lastPartial) { lastPartial = p; listener.onPartial(p) }
                }
            }
        } catch (_: InterruptedException) {
            // stop()
        } catch (e: Throwable) {
            Log.e(TAG, "Jarvis stopped listening", e)
            setState(State.FAILED, e.message ?: e.javaClass.simpleName)
        } finally {
            mic?.let { try { it.stop() } catch (_: Exception) {}; it.release() }
            try { commands?.close() } catch (_: Exception) {}
            try { free?.close() } catch (_: Exception) {}
            try { model?.close() } catch (_: Exception) {}
        }
    }

    private val micDown = Pcm.Down3()

    /** The sound of the sentence being spoken (command mode), at most [MAX_UTTERANCE_S] seconds. */
    private val utterance = Utterance(SAMPLE_RATE * MAX_UTTERANCE_S)

    private class Utterance(private val max: Int) {
        var data = ShortArray(SAMPLE_RATE * 4); private set
        var size = 0; private set
        fun add(src: ShortArray, n: Int) {
            if (size + n > max) { // keep the newest sound
                val drop = size + n - max
                System.arraycopy(data, drop, data, 0, size - drop); size -= drop
            }
            if (size + n > data.size) data = data.copyOf(minOf(max, maxOf(size + n, data.size * 2)))
            System.arraycopy(src, 0, data, size, n); size += n
        }
        fun clear() { size = 0 }
    }

    /** Our own microphone at 16 kHz (or 48 kHz, scaled down, on a phone that refuses 16 kHz). Null when it can't be opened. */
    @SuppressLint("MissingPermission") // checked just below
    private fun openMic(): Pair<AudioRecord, Int>? {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setState(State.NO_PERMISSION, "microphone permission not given")
            return null
        }
        for (rate in intArrayOf(SAMPLE_RATE, 48_000)) {
            try {
                val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                if (min <= 0) continue
                val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 4, rate * 2 * 2))
                if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); continue }
                r.startRecording()
                if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { r.release(); continue }
                Log.i(TAG, "Microphone open at $rate Hz")
                return r to rate
            } catch (e: Exception) {
                Log.w(TAG, "microphone at $rate Hz refused: ${e.message}")
            }
        }
        setState(State.NO_MICROPHONE, "the microphone is in use or refused")
        return null
    }

    companion object {
        private const val TAG = "DeskVR-Jarvis"
        const val SAMPLE_RATE = 16_000
        private const val MAX_UTTERANCE_S = 12
        /** Folder of the model inside the APK's assets (from com.alphacephei:vosk-model-en). */
        const val MODEL_ASSET = "model-en-us"
        /** Where the model is unpacked on the phone (app's own external files folder; once per model version). */
        const val MODEL_DIR = "jarvis-model"
    }
}
