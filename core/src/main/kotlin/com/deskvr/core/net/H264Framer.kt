package com.deskvr.core.net

/** One H.264 access unit from the PC: Annex-B bytes and the PC's capture time in microseconds. */
class H264AccessUnit(val data: ByteArray, val ptsUs: Long) {
    /** True if the unit carries an IDR slice (NAL type 5) or SPS (7): safe point to start decoding. */
    val isKeyframe: Boolean get() = nalTypes().any { it == 5 || it == 7 }

    /** NAL unit types in this access unit, in order. */
    fun nalTypes(): List<Int> {
        val out = ArrayList<Int>(4)
        var i = 0
        while (i + 3 < data.size) {
            val three = data[i] == 0.toByte() && data[i + 1] == 0.toByte() && data[i + 2] == 1.toByte()
            val four = i + 4 < data.size && data[i] == 0.toByte() && data[i + 1] == 0.toByte() &&
                data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()
            when {
                four -> { out += data[i + 4].toInt() and 0x1F; i += 5 }
                three -> { out += data[i + 3].toInt() and 0x1F; i += 4 }
                else -> i++
            }
        }
        return out
    }
}

/**
 * Incremental parser for the PC's /h264 stream: records of
 * `"DVR1" | length (4 bytes, big endian) | pts_us (8 bytes, big endian) | Annex-B bytes`.
 * Resynchronises on the magic if bytes are lost. Feed arbitrary chunks.
 */
class H264Framer(private val maxUnitBytes: Int = 4 * 1024 * 1024) {
    private var buf = ByteArray(512 * 1024)
    private var len = 0

    var resyncs = 0
        private set

    fun feed(data: ByteArray, offset: Int = 0, length: Int = data.size): List<H264AccessUnit> {
        ensure(len + length)
        System.arraycopy(data, offset, buf, len, length)
        len += length
        val out = ArrayList<H264AccessUnit>(2)
        while (true) {
            val start = findMagic()
            if (start < 0) {
                // Keep the last 3 bytes in case the magic is split across chunks.
                if (len > 3) { System.arraycopy(buf, len - 3, buf, 0, 3); len = 3 }
                break
            }
            if (start > 0) { resyncs++; consume(start) }
            if (len < HEADER) break
            val n = readInt(4)
            if (n < 0 || n > maxUnitBytes) { resyncs++; consume(1); continue }
            if (len < HEADER + n) break
            val pts = readLong(8)
            out += H264AccessUnit(buf.copyOfRange(HEADER, HEADER + n), pts)
            consume(HEADER + n)
        }
        return out
    }

    private fun findMagic(): Int {
        var i = 0
        while (i + 3 < len) {
            if (buf[i] == M0 && buf[i + 1] == M1 && buf[i + 2] == M2 && buf[i + 3] == M3) return i
            i++
        }
        return -1
    }

    private fun readInt(at: Int): Int =
        ((buf[at].toInt() and 0xFF) shl 24) or ((buf[at + 1].toInt() and 0xFF) shl 16) or
            ((buf[at + 2].toInt() and 0xFF) shl 8) or (buf[at + 3].toInt() and 0xFF)

    private fun readLong(at: Int): Long {
        var v = 0L
        for (k in 0 until 8) v = (v shl 8) or (buf[at + k].toLong() and 0xFF)
        return v
    }

    private fun consume(n: Int) {
        System.arraycopy(buf, n, buf, 0, len - n)
        len -= n
    }

    private fun ensure(cap: Int) {
        if (cap > buf.size) buf = buf.copyOf(maxOf(cap, buf.size * 2))
    }

    companion object {
        const val HEADER = 16
        private const val M0 = 'D'.code.toByte()
        private const val M1 = 'V'.code.toByte()
        private const val M2 = 'R'.code.toByte()
        private const val M3 = '1'.code.toByte()
    }
}

/** Which video format a PC screen uses. MJPEG always works; H.264 needs the PC encoder and a phone decoder. */
object CodecChoice {
    /** [preference] is the phone setting: "auto", "h264" or "mjpeg". */
    fun choose(pcOffers: List<String>, phoneHasDecoder: Boolean, preference: String, h264FailedBefore: Boolean): String {
        if (preference == "mjpeg" || !phoneHasDecoder || h264FailedBefore) return "mjpeg"
        return if ("h264" in pcOffers) "h264" else "mjpeg"
    }
}

/** A deskvr://pair?host=..&port=..&token=.. code from the PC's QR. */
data class PairingCode(val host: String, val port: Int, val token: String, val name: String = "") {
    companion object {
        /** Null if [text] is not a DeskVR pairing code. */
        fun parse(text: String): PairingCode? {
            val t = text.trim()
            if (!t.startsWith("deskvr://pair?")) return null
            val q = t.removePrefix("deskvr://pair?").split('&').mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null else it.substring(0, i) to java.net.URLDecoder.decode(it.substring(i + 1), "UTF-8")
            }.toMap()
            val host = q["host"]?.takeIf { it.isNotBlank() } ?: return null
            val port = q["port"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val token = q["token"]?.takeIf { it.isNotBlank() } ?: return null
            return PairingCode(host, port, token, q["name"] ?: "")
        }
    }
}
