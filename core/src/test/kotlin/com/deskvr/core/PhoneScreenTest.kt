package com.deskvr.core

import com.deskvr.core.dex.Dex
import com.deskvr.core.dex.DexDisplaySpec
import com.deskvr.core.menu.MenuConfig
import com.deskvr.core.menu.WebMenuController
import com.deskvr.core.screens.LayoutCodec
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.ScreenLimits
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState
import com.deskvr.core.ui.GlassIconData
import com.deskvr.core.hand.Hand
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone screen (18 Dec): the phone's own home screen and apps on a phone-shaped screen in VR. */
class PhoneScreenTest {
    private fun st(id: Int, kind: ScreenKind) = ScreenState(id, kind, ScreenPose(0f, 0f, 1.2f), ScreenSize(9f, 19f),
        source = if (kind == ScreenKind.PHONE) Dex.PHONE_SOURCE else Dex.DESKTOP_SOURCE)

    @Test fun phoneSpecIsUprightAtThePhonesOwnShape() {
        // S23 in landscape (the VR view) at FHD+: the phone screen is the same picture held upright.
        val s = DexDisplaySpec.phone(2340, 1080, 420)
        assertEquals(DexDisplaySpec(1080, 2340, 420), s)
        assertTrue(s.aspect < 1f)
        // A phone running QHD+ is scaled to 1080 across, density with it, so apps lay out the same.
        val q = DexDisplaySpec.phone(1440, 3120, 560)
        assertEquals(1080, q.width); assertEquals(2340, q.height); assertEquals(420, q.dpi)
        // Nonsense from the system falls back to the S23's own numbers.
        assertEquals(DexDisplaySpec.PHONE_FALLBACK, DexDisplaySpec.phone(0, 0, 0))
        assertEquals(DexDisplaySpec.PHONE_FALLBACK, DexDisplaySpec.phone(1080, 2340, 5000))
        // Sizes stay even (video surfaces want even sizes).
        val odd = DexDisplaySpec.phone(1081, 2401, 400)
        assertEquals(0, odd.width % 2); assertEquals(0, odd.height % 2)
    }

    @Test fun onePhoneScreenSharingThePhonesDisplayBudget() {
        assertTrue(ScreenLimits.canAdd(emptyList(), ScreenKind.PHONE))
        assertFalse(ScreenLimits.canAdd(listOf(st(1, ScreenKind.PHONE)), ScreenKind.PHONE))
        // DeX mode with the desktop and three app windows: no room left for a fifth phone display.
        val full = listOf(st(1, ScreenKind.DEX_DESKTOP)) + (2..4).map { st(it, ScreenKind.DEX_APP) }
        assertFalse(ScreenLimits.canAdd(full, ScreenKind.PHONE))
        assertTrue(ScreenLimits.canAdd(full.dropLast(1), ScreenKind.PHONE))
        assertTrue(st(1, ScreenKind.PHONE).isDex)
        assertFalse(st(1, ScreenKind.PHONE).isWeb)
        // PC screens are unaffected by an open phone screen.
        assertTrue(ScreenLimits.canAdd(listOf(st(1, ScreenKind.PHONE)), ScreenKind.PC_MONITOR))
    }

    @Test fun phoneScreenSurvivesTheLayoutCodec() {
        val back = LayoutCodec.decode(LayoutCodec.encode(listOf(st(1, ScreenKind.PHONE))))
        assertEquals(ScreenKind.PHONE, back.single().kind)
        assertEquals(Dex.PHONE_SOURCE, back.single().source)
    }

    @Test fun phoneIsOnTheMenuInBothModesAndEveryButtonIsHittable() {
        for (items in listOf(MenuConfig.DEFAULT_ITEMS, MenuConfig.DEX_ITEMS)) {
            assertTrue(items.any { it.kind == ScreenKind.PHONE })
            assertTrue(items.size <= MenuConfig.MAX_SLOTS)
            assertEquals("Recenter", items.last().label)
            val m = WebMenuController(items)
            m.open(Hand.LEFT, Vec3(-0.2f, 0f, -0.45f), 0f, 0)
            val eye = Vec3(0f, 0.05f, 0f)
            for (i in items.indices) assertEquals(i, m.hitTest(Ray(eye, (m.buttonCenter(i) - eye).normalized())))
        }
        assertTrue("phone" in GlassIconData.names)
        assertTrue("home" in GlassIconData.names && "grid2x2" in GlassIconData.names)
    }

    @Test fun portraitPhoneScreenOpensAtAReadableSize() {
        val size = ScreenSize.fromDiagonal(20f, DexDisplaySpec.PHONE_FALLBACK.aspect)
        assertTrue(size.heightIn > size.widthIn)
        assertEquals(20f, kotlin.math.sqrt(size.widthIn * size.widthIn + size.heightIn * size.heightIn), 0.1f)
    }
}
