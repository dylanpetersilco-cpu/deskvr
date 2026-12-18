package com.deskvr.jarvis

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/**
 * Jarvis's voice: the phone's own text-to-speech engine (Samsung or Google, whichever the phone uses;
 * offline voices work without a network). [onSpeaking] is told when it starts and stops talking, so the
 * listener can ignore its own voice.
 *
 * With a Gemini API key saved (Settings > Jarvis and scenes), Jarvis speaks with a Gemini voice instead
 * ([GeminiVoice]); the phone's voice remains the backup whenever Gemini can't answer in time.
 */
class JarvisSpeaker(
    context: Context,
    private val onSpeaking: (Boolean) -> Unit,
    /** Why the Gemini voice was not used for a line (null when it was). Worker thread. */
    private val onGeminiResult: (String?) -> Unit = {},
) {
    private val app = context.applicationContext
    private val gemini = GeminiVoice(context, onSpeaking, onGeminiResult)
    /** "Gemini (Charon)" or "phone", for logs and Jarvis's screen. */
    fun describe(): String = if (useGemini && GeminiKey.get(app).isNotEmpty()) "Gemini (${gemini.voice}, ${gemini.model})"
        else if (!useGemini) "phone (Gemini voice switched off in Settings)" else "phone (no Gemini key saved on this phone)"
    /** Use the Gemini voice when a key is saved (Settings switch). */
    @Volatile var useGemini = true
    fun setGeminiVoice(model: String, voice: String) { gemini.model = model; gemini.voice = voice }
    @Volatile private var ready = false
    private var counter = 0
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) configure() else Log.w(TAG, "Text-to-speech unavailable ($status): Jarvis answers on its screen only")
    }

    private fun configure() {
        try {
            val r = tts.setLanguage(Locale.US)
            if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) tts.setLanguage(Locale.getDefault())
            // A little lower and quicker than the default: calmer, more "butler".
            tts.setPitch(0.92f)
            tts.setSpeechRate(1.05f)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = onSpeaking(true)
                override fun onDone(utteranceId: String?) = onSpeaking(false)
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = onSpeaking(false)
                override fun onError(utteranceId: String?, errorCode: Int) = onSpeaking(false)
                override fun onStop(utteranceId: String?, interrupted: Boolean) = onSpeaking(false)
            })
        } catch (e: Exception) {
            Log.w(TAG, "text-to-speech setup: ${e.message}")
        }
    }

    /** Says [text], cutting off anything still being said. Any thread. */
    fun say(text: String) {
        if (text.isBlank()) return
        if (useGemini && gemini.hasKey()) {
            try { tts.stop() } catch (_: Exception) {}
            gemini.say(text) { phoneSay(it) }
            return
        }
        if (useGemini) onGeminiResult("no Gemini key is saved on this phone (Settings > Jarvis and scenes)")
        phoneSay(text)
    }

    private fun phoneSay(text: String) {
        if (!ready) return
        try { tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis-${counter++}") } catch (e: Exception) { Log.w(TAG, "speak: ${e.message}") }
    }

    fun stopTalking() { gemini.stop(); if (ready) try { tts.stop() } catch (_: Exception) {} }

    fun release() {
        ready = false
        gemini.release()
        try { tts.stop(); tts.shutdown() } catch (_: Exception) {}
    }

    private companion object { const val TAG = "DeskVR-Jarvis" }
}
