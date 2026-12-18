package com.deskvr.core.jarvis

import kotlin.math.sqrt

/** Small sound helpers for Jarvis's listener (no Android, so they are tested). */
object Pcm {
    /** 16-bit little-endian mono bytes -> samples. Returns the number of samples written into [out]. */
    fun bytesToShorts(bytes: ByteArray, count: Int, out: ShortArray): Int {
        val n = minOf(count / 2, out.size)
        for (i in 0 until n) out[i] = ((bytes[2 * i].toInt() and 0xFF) or (bytes[2 * i + 1].toInt() shl 8)).toShort()
        return n
    }

    /**
     * 48 kHz -> 16 kHz: the mean of each three samples (a simple low-pass that removes most of what would
     * fold back), which is all speech recognition at 16 kHz needs. [carry] keeps 0-2 leftover samples between
     * calls; returns the number of output samples.
     */
    class Down3 {
        private val carry = IntArray(2)
        private var carried = 0

        fun process(input: ShortArray, count: Int, out: ShortArray): Int {
            var o = 0
            var i = 0
            // Finish a triple started in the last call.
            if (carried > 0) {
                val need = 3 - carried
                if (count < need) {
                    for (k in 0 until count) carry[carried + k] = input[k].toInt()
                    carried += count
                    return 0
                }
                var sum = 0
                for (k in 0 until carried) sum += carry[k]
                for (k in 0 until need) sum += input[k]
                if (o < out.size) out[o++] = (sum / 3).toShort()
                i = need
                carried = 0
            }
            while (i + 3 <= count && o < out.size) {
                out[o++] = ((input[i] + input[i + 1] + input[i + 2]) / 3).toShort()
                i += 3
            }
            while (i < count && carried < 2) { carry[carried++] = input[i++].toInt() }
            return o
        }
    }

    /** Loudness 0..1 of [count] samples (RMS, scaled so normal speech near the phone reads ~0.3-0.8). */
    fun level(samples: ShortArray, count: Int): Float {
        if (count <= 0) return 0f
        var sum = 0.0
        for (i in 0 until count) { val v = samples[i].toDouble(); sum += v * v }
        val rms = sqrt(sum / count) / 32768.0
        return (rms * 6.0).coerceIn(0.0, 1.0).toFloat()
    }

    /**
     * Average word confidence from a Vosk result ("result":[{"conf":0.9,...},...]), or 1 when the result
     * carries none. Parsed by hand so core needs no JSON library.
     */
    fun averageConfidence(json: String): Float {
        val r = Regex("\"conf\"\\s*:\\s*([0-9.eE+-]+)")
        val values = r.findAll(json).mapNotNull { it.groupValues[1].toFloatOrNull() }.toList()
        return if (values.isEmpty()) 1f else values.average().toFloat().coerceIn(0f, 1f)
    }

    /** The "text" field of a Vosk result, or "". */
    fun text(json: String): String {
        val m = Regex("\"text\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json) ?: return ""
        return m.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\").trim()
    }
}
