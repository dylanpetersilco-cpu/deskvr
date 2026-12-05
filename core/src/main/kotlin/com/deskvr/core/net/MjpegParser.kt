package com.deskvr.core.net

/**
 * Incremental parser for an MJPEG multipart stream (multipart/x-mixed-replace).
 * Uses each part's Content-Length header when present, otherwise scans for the JPEG
 * start (FF D8) and end (FF D9) markers. Feed arbitrary chunks; complete JPEGs are emitted.
 */
class MjpegParser(private val maxFrameBytes: Int = 8 * 1024 * 1024) {
    private var buf = ByteArray(256 * 1024)
    private var len = 0

    var droppedBytes = 0L
        private set

    /** Appends data and returns any complete JPEG frames (each a fresh array). */
    fun feed(data: ByteArray, offset: Int = 0, length: Int = data.size): List<ByteArray> {
        ensure(len + length)
        System.arraycopy(data, offset, buf, len, length)
        len += length
        val frames = ArrayList<ByteArray>(1)
        while (true) {
            val f = extract() ?: break
            frames += f
        }
        if (len > maxFrameBytes) { droppedBytes += len; len = 0 } // garbage protection
        return frames
    }

    private fun extract(): ByteArray? {
        val soi = indexOf(0xFF.toByte(), 0xD8.toByte(), 0)
        if (soi < 0) {
            // Keep only a possible trailing 0xFF.
            if (len > 1) { consume(len - 1) }
            return null
        }
        val contentLength = findContentLength(soi)
        if (contentLength != null && contentLength > 0) {
            if (soi + contentLength > len) return null
            val frame = buf.copyOfRange(soi, soi + contentLength)
            consume(soi + contentLength)
            return frame
        }
        val eoi = indexOf(0xFF.toByte(), 0xD9.toByte(), soi + 2)
        if (eoi < 0) return null
        val end = eoi + 2
        val frame = buf.copyOfRange(soi, end)
        consume(end)
        return frame
    }

    /** Looks back from the JPEG start for a "Content-Length:" header belonging to this part. */
    private fun findContentLength(soi: Int): Int? {
        val from = maxOf(0, soi - 512)
        val header = String(buf, from, soi - from, Charsets.ISO_8859_1)
        val idx = header.lastIndexOf("Content-Length:", ignoreCase = true)
        if (idx < 0) return null
        val rest = header.substring(idx + 15)
        val num = rest.trimStart().takeWhile { it.isDigit() }
        return num.toIntOrNull()
    }

    private fun indexOf(a: Byte, b: Byte, start: Int): Int {
        var i = start
        while (i < len - 1) {
            if (buf[i] == a && buf[i + 1] == b) return i
            i++
        }
        return -1
    }

    private fun consume(n: Int) {
        System.arraycopy(buf, n, buf, 0, len - n)
        len -= n
    }

    private fun ensure(cap: Int) {
        if (cap <= buf.size) return
        var n = buf.size
        while (n < cap) n *= 2
        buf = buf.copyOf(n)
    }
}
