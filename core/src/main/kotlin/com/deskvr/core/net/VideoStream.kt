package com.deskvr.core.net

/**
 * DeskVR video stream v1 (PC companion -> headset), carried in an HTTP response body or any byte
 * stream (Wi-Fi TCP, or TCP through `adb reverse` over the USB cable).
 *
 *   Stream header, 16 bytes: "DVRV" | version u8 (=1) | codec u8 (1 = H.264) | width u16 | height u16 | 6 reserved
 *   Then frames, each:       length u32 | flags u8 | 3 reserved | ptsMicros u64 | payload[length]
 *
 * Big-endian. Payload is H.264 Annex-B (start codes), one access unit per frame. Flags: bit0
 * keyframe, bit1 carries SPS/PPS (codec config). The pts is the capture time on the PC's clock, used
 * only for latency statistics. Mirrored by pc-server/deskvr_video.py.
 */
object VideoStream {
    const val HEADER_SIZE = 16
    const val FRAME_HEADER_SIZE = 16
    const val VERSION = 1
    const val CODEC_H264 = 1
    const val FLAG_KEYFRAME = 1
    const val FLAG_CONFIG = 2
    val MAGIC = byteArrayOf('D'.code.toByte(), 'V'.code.toByte(), 'R'.code.toByte(), 'V'.code.toByte())
}

data class VideoStreamHeader(val version: Int, val codec: Int, val width: Int, val height: Int)

class VideoFrame(val flags: Int, val ptsMicros: Long, val data: ByteArray) {
    val isKeyframe get() = flags and VideoStream.FLAG_KEYFRAME != 0
    val hasConfig get() = flags and VideoStream.FLAG_CONFIG != 0
}

class VideoStreamException(msg: String) : Exception(msg)

/** Incremental parser: feed arbitrary chunks, get the header once and then whole frames. */
class VideoStreamParser(private val maxFrameBytes: Int = 16 * 1024 * 1024) {
    private var buf = ByteArray(512 * 1024)
    private var len = 0
    var header: VideoStreamHeader? = null
        private set

    fun feed(data: ByteArray, offset: Int = 0, length: Int = data.size): List<VideoFrame> {
        ensure(len + length)
        System.arraycopy(data, offset, buf, len, length)
        len += length
        val out = ArrayList<VideoFrame>(2)
        var pos = 0
        if (header == null) {
            if (len < VideoStream.HEADER_SIZE) return out
            for (i in 0 until 4) if (buf[i] != VideoStream.MAGIC[i]) throw VideoStreamException("Not a DeskVR video stream")
            val version = buf[4].toInt() and 0xFF
            if (version != VideoStream.VERSION) throw VideoStreamException("Unsupported video stream version $version")
            header = VideoStreamHeader(version, buf[5].toInt() and 0xFF, u16(6), u16(8))
            pos = VideoStream.HEADER_SIZE
        }
        while (len - pos >= VideoStream.FRAME_HEADER_SIZE) {
            val size = u32(pos)
            if (size < 0 || size > maxFrameBytes) throw VideoStreamException("Frame of $size bytes is too large")
            if (len - pos - VideoStream.FRAME_HEADER_SIZE < size) break
            val flags = buf[pos + 4].toInt() and 0xFF
            val pts = u64(pos + 8)
            val start = pos + VideoStream.FRAME_HEADER_SIZE
            out += VideoFrame(flags, pts, buf.copyOfRange(start, start + size))
            pos = start + size
        }
        if (pos > 0) { System.arraycopy(buf, pos, buf, 0, len - pos); len -= pos }
        return out
    }

    private fun ensure(n: Int) { if (n > buf.size) buf = buf.copyOf(maxOf(n, buf.size * 2)) }
    private fun u16(i: Int) = ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
    private fun u32(i: Int): Int = ((buf[i].toInt() and 0xFF) shl 24) or ((buf[i + 1].toInt() and 0xFF) shl 16) or
        ((buf[i + 2].toInt() and 0xFF) shl 8) or (buf[i + 3].toInt() and 0xFF)
    private fun u64(i: Int): Long { var v = 0L; for (k in 0 until 8) v = (v shl 8) or (buf[i + k].toLong() and 0xFF); return v }

    companion object {
        /** Encodes a frame (used by tests and by anything that relays frames). */
        fun encodeFrame(flags: Int, ptsMicros: Long, payload: ByteArray): ByteArray {
            val out = ByteArray(VideoStream.FRAME_HEADER_SIZE + payload.size)
            val n = payload.size
            out[0] = (n ushr 24).toByte(); out[1] = (n ushr 16).toByte(); out[2] = (n ushr 8).toByte(); out[3] = n.toByte()
            out[4] = flags.toByte()
            for (k in 0 until 8) out[8 + k] = (ptsMicros ushr (56 - 8 * k)).toByte()
            System.arraycopy(payload, 0, out, VideoStream.FRAME_HEADER_SIZE, n)
            return out
        }

        fun encodeHeader(codec: Int, width: Int, height: Int): ByteArray {
            val out = ByteArray(VideoStream.HEADER_SIZE)
            System.arraycopy(VideoStream.MAGIC, 0, out, 0, 4)
            out[4] = VideoStream.VERSION.toByte(); out[5] = codec.toByte()
            out[6] = (width ushr 8).toByte(); out[7] = width.toByte(); out[8] = (height ushr 8).toByte(); out[9] = height.toByte()
            return out
        }
    }
}

/**
 * PC discovery on the local network (UDP port 47620). The headset broadcasts
 * "DESKVR-FIND 1"; each companion answers "DESKVR-HERE 1 <httpPort> <pairing:0|1> <pc name>".
 */
object PcDiscovery {
    const val PORT = 47620
    const val FIND = "DESKVR-FIND 1"

    data class Answer(val httpPort: Int, val pairingOpen: Boolean, val name: String)

    fun parseAnswer(text: String): Answer? {
        val p = text.trim().split(" ", limit = 5)
        if (p.size < 5 || p[0] != "DESKVR-HERE" || p[1] != "1") return null
        val port = p[2].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        return Answer(port, p[3] == "1", p[4].take(64))
    }
}
