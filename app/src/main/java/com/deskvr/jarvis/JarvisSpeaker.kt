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
 */
class JarvisSpeaker(context: Context, private val onSpeaking: (Boolean) -> Unit) {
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
        if (!ready || text.isBlank()) return
        try { tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis-${counter++}") } catch (e: Exception) { Log.w(TAG, "speak: ${e.message}") }
    }

    fun stopTalking() { if (ready) try { tts.stop() } catch (_: Exception) {} }

    fun release() {
        ready = false
        try { tts.stop(); tts.shutdown() } catch (_: Exception) {}
    }

    private companion object { const val TAG = "DeskVR-Jarvis" }
}
