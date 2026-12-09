package com.deskvr.core

import com.deskvr.core.input.PcInput
import com.deskvr.core.net.PcDiscovery
import com.deskvr.core.net.VideoStream
import com.deskvr.core.net.VideoStreamException
import com.deskvr.core.net.VideoStreamParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionProtocolTest {

    private fun stream(vararg frames: Pair<Int, ByteArray>): ByteArray {
        var out = VideoStreamParser.encodeHeader(VideoStream.CODEC_H264, 1920, 1080)
        frames.forEachIndexed { i, (flags, data) -> out += VideoStreamParser.encodeFrame(flags, 1_000_000L * i + 7, data) }
        return out
    }

    @Test fun parsesHeaderAndFramesAcrossArbitraryChunks() {
        val f1 = ByteArray(300) { it.toByte() }
        val f2 = ByteArray(70_000) { (it * 7).toByte() }
        val bytes = stream(3 to f1, 0 to f2, 0 to ByteArray(0))
        for (chunk in intArrayOf(1, 5, 16, 17, 999, bytes.size)) {
            val p = VideoStreamParser()
            val got = ArrayList<com.deskvr.core.net.VideoFrame>()
            var i = 0
            while (i < bytes.size) { val n = minOf(chunk, bytes.size - i); got += p.feed(bytes, i, n); i += n }
            assertEquals(1920, p.header!!.width); assertEquals(1080, p.header!!.height)
            assertEquals(3, got.size)
            assertTrue(got[0].isKeyframe && got[0].hasConfig)
            assertTrue(got[0].data.contentEquals(f1)); assertTrue(got[1].data.contentEquals(f2))
            assertEquals(1_000_007L, got[1].ptsMicros)
            assertEquals(0, got[2].data.size)
        }
    }

    @Test(expected = VideoStreamException::class) fun rejectsNonDeskVrStreams() {
        VideoStreamParser().feed("HTTP/1.1 200 OK\r\n\r\n....".toByteArray())
    }

    @Test(expected = VideoStreamException::class) fun rejectsAbsurdFrameSizes() {
        val bad = VideoStreamParser.encodeHeader(1, 10, 10) + byteArrayOf(0x7F, 0, 0, 0) + ByteArray(12)
        VideoStreamParser(maxFrameBytes = 1024).feed(bad)
    }

    @Test fun discoveryAnswers() {
        val a = PcDiscovery.parseAnswer("DESKVR-HERE 1 8765 1 DYLAN-PC  ")!!
        assertEquals(8765, a.httpPort); assertTrue(a.pairingOpen); assertEquals("DYLAN-PC", a.name)
        assertEquals("My Gaming PC", PcDiscovery.parseAnswer("DESKVR-HERE 1 9000 0 My Gaming PC")!!.name)
        assertNull(PcDiscovery.parseAnswer("DESKVR-HERE 2 8765 1 x"))
        assertNull(PcDiscovery.parseAnswer("DESKVR-HERE 1 99999 1 x"))
        assertNull(PcDiscovery.parseAnswer("hello"))
    }

    @Test fun inputMessagesClampAndEncode() {
        val m = PcInput.down(2, 1.5f, -0.2f, PcInput.Button.RIGHT)
        assertEquals("""{"type":"down","monitor":2,"x":1.0,"y":0.0,"button":"right"}""", PcInput.toJson(m))
        assertEquals("""{"type":"text","text":"a\"b\\c\n"}""", PcInput.toJson(PcInput.text("a\"b\\c\n")))
        val k = PcInput.toJson(PcInput.key("c", ctrl = true))
        assertTrue(k.contains("\"ctrl\":true") && k.contains("\"alt\":false"))
    }

    @Test fun dragScrollsLikeATouchscreen() {
        val acc = PcInput.ScrollAccumulator(notchFraction = 0.05f)
        // Content dragged up by 12% of the screen: page scrolls down 2 notches (negative wheel), 2% kept.
        assertEquals(Pair(0, -2), acc.add(0f, -0.12f))
        assertEquals(Pair(0, -1), acc.add(0f, -0.04f))
        // Dragged left: scroll right.
        assertEquals(Pair(1, 0), acc.add(-0.06f, 0f))
    }
}
