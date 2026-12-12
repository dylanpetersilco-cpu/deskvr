package com.deskvr

import com.deskvr.content.UrlInput
import com.deskvr.net.LanOnlyCleartextInterceptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLogicTest {
    @Test fun addressBarInput() {
        assertEquals("https://example.com", UrlInput.toUrl("example.com"))
        assertEquals("http://192.168.1.5:8765", UrlInput.toUrl("http://192.168.1.5:8765"))
        assertTrue(UrlInput.toUrl("how tall is everest").startsWith("https://www.google.com/search?q=how+tall"))
    }

    @Test fun cleartextOnlyToPrivateLan() {
        assertTrue(LanOnlyCleartextInterceptor.isPrivateLan("192.168.1.20"))
        assertTrue(LanOnlyCleartextInterceptor.isPrivateLan("10.0.0.7"))
        assertTrue(LanOnlyCleartextInterceptor.isPrivateLan("172.16.4.1"))
        assertFalse(LanOnlyCleartextInterceptor.isPrivateLan("8.8.8.8"))
    }
}
