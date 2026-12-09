package com.deskvr.core.net

import java.security.MessageDigest

/**
 * The PC companion's TLS certificate is self-made, so the headset pins it instead of asking a
 * certificate authority: the SHA-256 of the certificate (DER) is learned from the pairing QR code
 * (or on first connection after pairing by code) and every later connection must match it.
 * Mirrors pc-server/deskvr_tls.py.
 */
object CertPin {
    /** Lower-case hex without separators, or "" if [text] is not a SHA-256 fingerprint. */
    fun normalize(text: String?): String {
        val h = text.orEmpty().filter { it.isLetterOrDigit() }.lowercase()
        return if (h.length == 64 && h.all { it in '0'..'9' || it in 'a'..'f' }) h else ""
    }

    fun fingerprint(der: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }

    /** True when [pin] is set and equals [fingerprintHex] (constant time). */
    fun matches(pin: String, fingerprintHex: String): Boolean {
        val a = normalize(pin); val b = normalize(fingerprintHex)
        if (a.isEmpty() || b.isEmpty()) return false
        return MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
    }

    /** Short code to compare with the PC window: first 48 bits as "ABCD-EF12-3456". */
    fun checkCode(fingerprintHex: String): String {
        val h = normalize(fingerprintHex).uppercase()
        if (h.isEmpty()) return ""
        return h.substring(0, 12).chunked(4).joinToString("-")
    }
}

/**
 * Estimates the PC clock minus the phone clock from `/time` round trips (Cristian's algorithm:
 * the sample with the shortest round trip is the most trustworthy; its error is at most half of it).
 * Used to measure how old a video frame is when the phone has decoded it.
 */
class ClockSync {
    /** One round trip: phone time sent, PC time answered, phone time received (all microseconds). */
    data class Sample(val sentUs: Long, val serverUs: Long, val receivedUs: Long) {
        val rttUs get() = receivedUs - sentUs
        val offsetUs get() = serverUs - (sentUs + receivedUs) / 2
    }

    private val samples = ArrayList<Sample>()

    fun add(s: Sample) {
        if (s.rttUs < 0) return
        samples += s
        if (samples.size > 16) samples.removeAt(0)
    }

    private val best get() = samples.minByOrNull { it.rttUs }

    /** PC clock minus phone clock, or null before any sample. */
    val offsetUs: Long? get() = best?.offsetUs

    /** Worst-case error of [offsetUs]. */
    val errorUs: Long? get() = best?.let { it.rttUs / 2 }

    /** Age of a frame stamped [ptsUs] on the PC clock, when the phone clock reads [phoneNowUs]. */
    fun ageUs(ptsUs: Long, phoneNowUs: Long): Long? = offsetUs?.let { phoneNowUs + it - ptsUs }
}
