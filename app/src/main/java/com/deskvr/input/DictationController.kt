package com.deskvr.input

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Voice dictation through Android's SpeechRecognizer. Main thread only. */
class DictationController(
    private val context: Context,
    private val onText: (String) -> Unit,
    private val onState: (listening: Boolean, message: String?) -> Unit,
) {
    private var recognizer: SpeechRecognizer? = null
    var listening = false
        private set

    val available: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    fun toggle() = if (listening) stop() else start()

    fun start() {
        if (!available) { onState(false, "Voice dictation isn't available on this phone"); return }
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also { recognizer = it }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { listening = true; onState(true, "Listening… speak now") }
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onError(error: Int) {
                listening = false
                val msg = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Didn't catch that"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission needed"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Dictation needs a network connection"
                    else -> "Dictation error ($error)"
                }
                onState(false, msg)
            }
            override fun onResults(results: Bundle?) {
                listening = false
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!text.isNullOrBlank()) onText(text)
                onState(false, null)
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        r.startListening(intent)
        listening = true
        onState(true, "Listening… speak now")
    }

    fun stop() { recognizer?.stopListening(); listening = false; onState(false, null) }

    fun release() { recognizer?.destroy(); recognizer = null }
}
