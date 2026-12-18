package com.deskvr.core

import com.deskvr.core.jarvis.GeminiTts
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class GeminiTtsTest {
    @Test fun requestCarriesTextVoiceAndAudioOnly() {
        val j = GeminiTts.requestJson("Opening \"YouTube\"\nnow", "Charon")
        assertTrue(j, j.contains("\"text\":\"Opening \\\"YouTube\\\"\\nnow\""))
        assertTrue(j.contains("\"responseModalities\":[\"AUDIO\"]"))
        assertTrue(j.contains("\"voiceConfig\":{\"voice\":\"Charon\"}"))
        val old = GeminiTts.requestJson("Hi", "Kore", legacy = true)
        assertTrue(old.contains("\"prebuiltVoiceConfig\":{\"voiceName\":\"Kore\"}"))
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash-tts:generateContent", GeminiTts.url(""))
    }

    private fun wav(pcm: ByteArray, rate: Int): ByteArray {
        val b = java.io.ByteArrayOutputStream()
        fun le(v: Int, n: Int) { for (i in 0 until n) b.write((v shr (8 * i)) and 0xff) }
        b.write("RIFF".toByteArray()); le(36 + pcm.size, 4); b.write("WAVE".toByteArray())
        b.write("fmt ".toByteArray()); le(16, 4); le(1, 2); le(1, 2); le(rate, 4); le(rate * 2, 4); le(2, 2); le(16, 2)
        b.write("data".toByteArray()); le(pcm.size, 4); b.write(pcm)
        return b.toByteArray()
    }

    @Test fun readsWavAnswers() {
        val pcm = ByteArray(480) { (it % 7).toByte() }
        val body = """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/wav","data":"${Base64.getEncoder().encodeToString(wav(pcm, 24000))}"}}]}}]}"""
        val a = GeminiTts.parse(body)!!
        assertEquals(24000, a.sampleRate)
        assertArrayEquals(pcm, a.pcm)
    }

    @Test fun readsHeaderlessPcmAnswers() {
        val pcm = ByteArray(100) { 3 }
        val body = """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;codec=pcm;rate=24000","data":"${Base64.getEncoder().encodeToString(pcm)}"}}]}}]}"""
        val a = GeminiTts.parse(body)!!
        assertEquals(24000, a.sampleRate)
        assertArrayEquals(pcm, a.pcm)
    }

    @Test fun errorsAndEmptyAnswers() {
        assertNull(GeminiTts.parse("""{"candidates":[]}"""))
        assertEquals("API key not valid. Please pass a valid API key.",
            GeminiTts.errorMessage("""{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}"""))
    }
}
