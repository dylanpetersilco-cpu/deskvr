package com.deskvr.core

import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.config.PcConnection
import com.deskvr.core.net.AnnexB
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class AnnexBTest {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun splitsFourAndThreeByteStartCodes() {
        val data = b(0, 0, 0, 1, 0x67, 1, 2, 0, 0, 0, 1, 0x68, 3, 0, 0, 1, 0x65, 9, 9)
        assertEquals(listOf(7, 8, 5), AnnexB.types(data))
        val ps = AnnexB.parameterSets(data)
        assertNotNull(ps); ps!!
        assertArrayEquals(b(0, 0, 0, 1, 0x67, 1, 2), ps.first)
        assertArrayEquals(b(0, 0, 0, 1, 0x68, 3), ps.second)
    }

    @Test
    fun noParameterSetsInAPFrame() {
        assertNull(AnnexB.parameterSets(b(0, 0, 0, 1, 0x41, 7, 7)))
        assertEquals(emptyList<Int>(), AnnexB.types(b(1, 2, 3)))
    }

    @Test
    fun usbUsesLoopback() {
        // The USB-C cable is the default connection (school Wi-Fi blocks device-to-device traffic).
        val s = DeskVrSettings(pcHost = " 192.168.1.20 ")
        assertEquals(PcConnection.USB, s.pcConnection)
        assertEquals("127.0.0.1", s.pcEffectiveHost)
        assertEquals("192.168.1.20", s.copy(pcConnection = PcConnection.WIFI).pcEffectiveHost)
    }

    @Test
    fun pcVideoSettingsClamp() {
        val s = DeskVrSettings(pcFps = 500, pcBitrateKbps = 5, defaultDiagonalIn = 3f).clamped()
        assertEquals(60, s.pcFps)
        assertEquals(1000, s.pcBitrateKbps)
        assertEquals(5f, s.defaultDiagonalIn, 0f)
        assertEquals(0, DeskVrSettings(pcBitrateKbps = 0).clamped().pcBitrateKbps)
    }
}
