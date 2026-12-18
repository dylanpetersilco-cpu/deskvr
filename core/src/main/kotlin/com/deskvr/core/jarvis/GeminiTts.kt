package com.deskvr.core.jarvis

import java.util.Base64

/**
 * Jarvis's Gemini voice (18 Dec, Dylan: "give Jarvis the Gemini API key so it has a cool voice"): the request
 * and the answer of Google's Gemini text-to-speech (generateContent with AUDIO output), kept free of Android so
 * it can be tested. The app sends it (app jarvis.GeminiVoice) and falls back to the phone's own voice whenever
 * there is no key, no network, or no answer in time.
 *
 * API: https://ai.google.dev/gemini-api/docs/generate-content/speech-generation (checked 18 Dec 2026).
 * Answer: base64 audio in candidates[0].content.parts[0].inlineData.data, a WAV (24 kHz mono 16-bit) or, from
 * the older preview models, the same PCM without a header.
 */
object GeminiTts {
    const val HOST = "https://generativelanguage.googleapis.com/v1beta/models/"
    /** Newest Gemini speech model when this was written; Settings can name another. */
    const val DEFAULT_MODEL = "gemini-3.8-flash-tts"
    /** A calm, clear, slightly deep prebuilt voice ("Charon: informative"). */
    const val DEFAULT_VOICE = "Charon"
    const val SAMPLE_RATE = 24_000

    /** How Jarvis should sound (the model's style prompt). Original wording: not an impression of anyone. */
    const val STYLE = "calm, composed and quietly confident, a polished personal AI assistant; crisp and unhurried"

    /** Prebuilt voices offered in Settings (name to how Google describes it). */
    val VOICES = listOf(
        "Charon" to "Informative", "Iapetus" to "Clear", "Algenib" to "Gravelly", "Orus" to "Firm",
        "Alnilam" to "Firm", "Rasalgethi" to "Informative", "Sadaltager" to "Knowledgeable", "Gacrux" to "Mature",
        "Schedar" to "Even", "Kore" to "Firm", "Zephyr" to "Bright", "Puck" to "Upbeat",
    )

    fun url(model: String): String = HOST + model.trim().ifEmpty { DEFAULT_MODEL } + ":generateContent"

    /**
     * Body of the request. [legacy] = the field names of the 2025 preview models (prebuiltVoiceConfig), used
     * once if the current shape is refused, so a model chosen in Settings from either generation works.
     */
    fun requestJson(text: String, voice: String, legacy: Boolean = false): String {
        val v = esc(voice.trim().ifEmpty { DEFAULT_VOICE })
        return if (!legacy) {
            """{"contents":[{"role":"user","parts":[{"text":${q(text)},"speech_metadata":{"style":${q(STYLE)}}}]}],""" +
                """"generationConfig":{"responseModalities":["AUDIO"],"speechConfig":{"voiceConfig":{"voice":"$v"}}}}"""
        } else {
            // The older models take the style as words in front of the line.
            """{"contents":[{"parts":[{"text":${q("Say in a $STYLE voice: $text")}}]}],""" +
                """"generationConfig":{"responseModalities":["AUDIO"],"speechConfig":{"voiceConfig":{"prebuiltVoiceConfig":{"voiceName":"$v"}}}}}"""
        }
    }

    /** 16-bit mono PCM and its sample rate. */
    class Audio(val pcm: ByteArray, val sampleRate: Int)

    /** The speech in an answer, or null if there is none. A WAV header is read and removed. */
    fun parse(json: String): Audio? {
        val m = DATA.find(json) ?: return null
        val bytes = try { Base64.getDecoder().decode(m.groupValues[1].replace("\\n", "").replace("\\/", "/")) } catch (_: IllegalArgumentException) { return null }
        if (bytes.size < 2) return null
        return unwrapWav(bytes) ?: Audio(bytes, rateFromMime(json))
    }

    /** The error message Google sent back, for the log (never contains the key). */
    fun errorMessage(json: String): String? = MESSAGE.find(json)?.groupValues?.get(1)

    /** Removes a RIFF/WAVE header; null when [b] is not a WAV. */
    fun unwrapWav(b: ByteArray): Audio? {
        if (b.size < 12 || String(b, 0, 4, Charsets.US_ASCII) != "RIFF" || String(b, 8, 4, Charsets.US_ASCII) != "WAVE") return null
        var p = 12
        var rate = SAMPLE_RATE
        while (p + 8 <= b.size) {
            val id = String(b, p, 4, Charsets.US_ASCII)
            val len = le32(b, p + 4)
            val body = p + 8
            if (id == "fmt " && body + 8 <= b.size) rate = le32(b, body + 4)
            if (id == "data") {
                val end = if (len <= 0 || body + len > b.size) b.size else body + len
                return Audio(b.copyOfRange(body, end), rate)
            }
            p = body + len + (len and 1)
            if (len < 0) break
        }
        return null
    }

    private fun rateFromMime(json: String): Int = RATE.find(json)?.groupValues?.get(1)?.toIntOrNull() ?: SAMPLE_RATE

    private fun le32(b: ByteArray, i: Int): Int =
        (b[i].toInt() and 0xff) or ((b[i + 1].toInt() and 0xff) shl 8) or ((b[i + 2].toInt() and 0xff) shl 16) or ((b[i + 3].toInt() and 0xff) shl 24)

    private val DATA = Regex("\"data\"\\s*:\\s*\"([A-Za-z0-9+/=\\\\n]+)\"")
    private val RATE = Regex("rate=(\\d+)")
    private val MESSAGE = Regex("\"message\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

    private fun q(s: String) = "\"" + esc(s) + "\""
    private fun esc(s: String): String = buildString {
        for (c in s) when (c) {
            '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
            else -> if (c < ' ') append(String.format("\\u%04x", c.code)) else append(c)
        }
    }
}
