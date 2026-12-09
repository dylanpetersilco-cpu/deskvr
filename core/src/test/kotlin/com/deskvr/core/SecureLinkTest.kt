package com.deskvr.core

import com.deskvr.core.net.CertPin
import com.deskvr.core.net.ClockSync
import com.deskvr.core.net.PairingCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecureLinkTest {
    private val fp = "ab".repeat(32)

    @Test fun qrCarriesFingerprint() {
        // Exactly what pc-server's deskvr_common.pairing_uri(..., fingerprint) writes.
        val p = PairingCode.parse("deskvr://pair?host=192.168.1.20&port=8765&code=042917&name=PC&fp=$fp")!!
        assertEquals(fp, p.fingerprint)
        assertEquals("", PairingCode.parse("deskvr://pair?host=1.2.3.4&port=80&code=123456&fp=zz")!!.fingerprint)
    }

    @Test fun pinMatchesOnlyTheSameCertificate() {
        assertTrue(CertPin.matches(fp, fp.uppercase()))
        assertTrue(CertPin.matches(fp.chunked(2).joinToString(":"), fp))
        assertFalse(CertPin.matches(fp, "cd".repeat(32)))
        assertFalse(CertPin.matches("", fp))
        assertFalse(CertPin.matches(fp, "abc"))
    }

    @Test fun checkCodeMatchesPcFormat() {
        // pc-server/tests/test_tls.py: tls.check_code("ab" * 32) == "ABAB-ABAB-ABAB"
        assertEquals("ABAB-ABAB-ABAB", CertPin.checkCode(fp))
        assertEquals("", CertPin.checkCode("nope"))
    }

    @Test fun fingerprintIsSha256OfDer() {
        // sha256("abc")
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", CertPin.fingerprint("abc".toByteArray()))
    }

    @Test fun focusMessageMatchesCompanion() {
        // pc-server/server.py run_control_server handles {"type": "focus", "monitor": N}.
        assertEquals(mapOf("type" to "focus", "monitor" to 3), com.deskvr.core.input.PcInput.focus(3))
    }

    @Test fun clockSyncUsesShortestRoundTrip() {
        val c = ClockSync()
        assertNull(c.offsetUs)
        // PC clock is 5 s ahead. A slow sample (asymmetric delay) and a fast one.
        c.add(ClockSync.Sample(sentUs = 0, serverUs = 5_000_000 + 90_000, receivedUs = 100_000))
        c.add(ClockSync.Sample(sentUs = 1_000_000, serverUs = 6_002_000, receivedUs = 1_004_000))
        assertEquals(5_000_000L, c.offsetUs)
        assertEquals(2_000L, c.errorUs)
        // A frame captured on the PC at 7.000 s (PC clock), decoded when the phone reads 2.040 s: 40 ms old.
        assertEquals(40_000L, c.ageUs(7_000_000, 2_040_000))
    }
}
