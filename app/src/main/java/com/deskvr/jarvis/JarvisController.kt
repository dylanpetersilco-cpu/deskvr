package com.deskvr.jarvis

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.deskvr.core.jarvis.JarvisCatalog
import com.deskvr.core.jarvis.JarvisCommand
import com.deskvr.core.jarvis.JarvisSession
import com.deskvr.core.jarvis.TextSlot

/**
 * Jarvis inside DeskVR: ears ([JarvisVoice]), voice ([JarvisSpeaker]), the conversation rules
 * ([JarvisSession]) and what its screen shows. Commands are handed to the scene through [run], which
 * carries them out on the GL thread and returns what Jarvis should say.
 *
 * Threads: the listener calls in on its worker thread and everything is posted to the GL thread with
 * [post]; all other methods are GL-thread only.
 */
class JarvisController(
    context: Context,
    private val post: (() -> Unit) -> Unit,
    /** Carries out a command (GL thread). Returns the answer to say, or null for a plain "Done." */
    private val run: (JarvisCommand) -> String?,
    /** Jarvis said something (GL thread): the scene shows it as a notice when Jarvis's screen isn't in view. */
    private val onSay: (String) -> Unit,
) {
    /** One line of the conversation on Jarvis's screen. */
    data class Line(val fromJarvis: Boolean, val text: String, val atMs: Long)

    /** What Jarvis's screen draws. Replaced (never changed) so the screen can tell when to redraw. */
    data class View(
        val state: JarvisVoice.State,
        val stateDetail: String,
        val asleep: Boolean,
        val waitingFor: String?,
        val partial: String,
        val lines: List<Line>,
        val examples: List<Pair<String, List<String>>>,
        val timerEndsAtMs: Long,
        val enabled: Boolean,
    )

    private val session = JarvisSession()
    private val lines = ArrayDeque<Line>()
    private var partial = ""
    private var voiceState = JarvisVoice.State.OFF
    private var voiceDetail = ""
    private var timerEndsAtMs = 0L
    private var timerMinutes = 0
    var speaks = true
    /** Gemini voice settings (the key itself is in GeminiKey, never in the settings). */
    fun setVoice(useGemini: Boolean, model: String, voice: String) {
        speaker.useGemini = useGemini; speaker.setGeminiVoice(model, voice)
        Log.i(TAG, "Jarvis voice: ${speaker.describe()}")
    }
    /** Last reason the Gemini voice was not used, already told to Dylan once (so it isn't repeated every line). */
    private var toldProblem: String? = null
    @Volatile var enabled = false
        private set

    /** Microphone loudness 0..1 (any thread writes, the screen reads). */
    @Volatile var level = 0f
        private set

    @Volatile var view: View = makeView()
        private set

    private val voice = JarvisVoice(context, object : JarvisVoice.Listener {
        override fun onHeard(text: String, freeText: Boolean, confidence: Float, alt: String?) = post { heard(text, freeText, confidence, alt) }
        override fun onPartial(text: String) = post { partial = text; refresh() }
        override fun onState(state: JarvisVoice.State, detail: String) = post { voiceState = state; voiceDetail = detail; refresh() }
        override fun onLevel(level: Float) { this@JarvisController.level = level }
    })

    /** Jarvis is speaking now (its Jarvis place pulses). Any thread. */
    @Volatile var talking = false
        private set
    /** Microphone is open and listening. */
    val listening: Boolean get() = enabled && voiceState == JarvisVoice.State.LISTENING

    private val speaker = JarvisSpeaker(context, onSpeaking = { talking ->
        this.talking = talking
        // Stop listening while talking, and a little after (the room echoes).
        if (talking) voice.muted = true
        else post { mutedUntilMs = SystemClock.uptimeMillis() + 250L }
    }, onGeminiResult = { problem ->
        // Falling back to the phone's voice used to be silent (18 Dec: "I still hear the old voice"): say why, once.
        post {
            if (problem != null && problem != toldProblem) {
                toldProblem = problem
                add(true, "(Gemini voice not used: $problem. Using the phone's voice.)", SystemClock.uptimeMillis())
                onSay("Gemini voice not used: $problem")
                refresh()
            } else if (problem == null) toldProblem = null
        }
    })
    private var mutedUntilMs = 0L

    /** Turns listening on or off (settings switch, VR paused or resumed). */
    fun setEnabled(on: Boolean) {
        if (on == enabled) return
        enabled = on
        if (on) voice.start(session.catalog.grammar()) else { voice.stop(); speaker.stopTalking(); partial = "" }
        refresh()
    }

    /** VR paused (any thread): let go of the microphone now. [setEnabled] turns it back on at resume. */
    fun stopForBackground() {
        if (!enabled) return
        enabled = false
        voice.stop()
        speaker.stopTalking()
        post { partial = ""; refresh() }
    }

    /** Scene names changed: the command list is rebuilt so "switch to Study" is understood. */
    fun setSceneNames(names: List<String>) {
        session.catalog = JarvisCatalog(names)
        if (enabled) voice.setGrammar(session.catalog.grammar())
        refresh()
    }

    /** The microphone is needed by someone else (Android dictation): let go of it until [paused] is false. */
    fun setMicPaused(paused: Boolean) { voice.paused = paused }

    /** A recording with sound took the microphone: listen through it ([feedRecordingAudio]) until it ends. */
    fun useRecordingMic(on: Boolean) = voice.useExternal(on)

    fun feedRecordingAudio(bytes: ByteArray, count: Int) = voice.feedExternal48k(bytes, count)

    /** A line typed or sent by another program (the PC plugin door). No wake word needed. GL thread. */
    fun typed(text: String) {
        val o = session.typed(text, SystemClock.uptimeMillis())
        handle(o)
    }

    private fun heard(text: String, freeText: Boolean, confidence: Float, alt: String? = null) {
        if (!enabled) return
        partial = ""
        val o = session.heard(text, SystemClock.uptimeMillis(), freeText, confidence, alt)
        Log.i(TAG, "Heard \"$text\"${alt?.let { " / re-heard \"$it\"" } ?: ""} (conf %.2f, ${if (freeText) "free text" else "commands"}) -> ${o.command ?: o.say ?: "ignored"}".format(confidence))
        if (o.ignored) { refresh(); return }
        handle(o)
    }

    private fun handle(o: JarvisSession.Outcome) {
        val now = SystemClock.uptimeMillis()
        o.heard?.let { add(false, it, now) }
        val cmd = o.command
        val reply = when {
            cmd == null -> o.say
            else -> try {
                run(cmd) ?: o.say ?: "Done."
            } catch (e: Exception) {
                Log.e(TAG, "command $cmd failed", e)
                "Sorry, that didn't work: ${e.message ?: "something went wrong"}."
            }
        }
        voice.freeText = session.listenMode(now) == JarvisSession.Listen.FREE_TEXT
        if (!reply.isNullOrBlank()) say(reply)
        refresh()
    }

    /** Jarvis asks for text itself (dictation fallback). Call from inside a command: the reply asks the question. */
    fun ask(slot: TextSlot) {
        session.ask(slot, SystemClock.uptimeMillis())
        voice.freeText = true
        refresh()
    }

    /** Jarvis says [text]: on its screen, out loud when allowed, and as a notice via [onSay]. GL thread. */
    fun say(text: String) {
        session.said(text)
        add(true, text, SystemClock.uptimeMillis())
        if (speaks && enabled) speaker.say(text)
        onSay(text)
        refresh()
    }

    // ------------------------------------------------------------------ timer

    fun startTimer(minutes: Int, nowMs: Long) { timerMinutes = minutes; timerEndsAtMs = nowMs + minutes * 60_000L; refresh() }
    fun cancelTimer(): Boolean { val had = timerEndsAtMs != 0L; timerEndsAtMs = 0L; refresh(); return had }
    val timerRunning: Boolean get() = timerEndsAtMs != 0L
    fun timerLeftMs(nowMs: Long): Long = if (timerEndsAtMs == 0L) 0L else (timerEndsAtMs - nowMs).coerceAtLeast(0L)

    /** Once a frame (GL thread). Returns true when the timer just finished (the scene plays a sound). */
    fun tick(nowMs: Long): Boolean {
        if (mutedUntilMs != 0L && nowMs >= mutedUntilMs) { mutedUntilMs = 0L; voice.muted = false }
        if (session.tick(nowMs)) { voice.freeText = false; add(true, "(Stopped waiting.)", nowMs); refresh() }
        if (timerEndsAtMs != 0L && nowMs >= timerEndsAtMs) {
            timerEndsAtMs = 0L
            say("Your ${timerMinutes} minute timer is done.")
            return true
        }
        return false
    }

    fun release() {
        voice.stop()
        speaker.release()
    }

    private fun add(fromJarvis: Boolean, text: String, nowMs: Long) {
        lines.addLast(Line(fromJarvis, text, nowMs))
        while (lines.size > MAX_LINES) lines.removeFirst()
    }

    private fun refresh() { view = makeView() }

    private fun makeView() = View(voiceState, voiceDetail, session.asleep, session.waitingForText?.question, partial,
        lines.toList(), session.catalog.examples(), timerEndsAtMs, enabled)

    private companion object {
        const val TAG = "DeskVR-Jarvis"
        const val MAX_LINES = 12
    }
}
