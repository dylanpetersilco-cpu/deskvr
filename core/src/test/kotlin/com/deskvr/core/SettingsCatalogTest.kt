package com.deskvr.core

import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.os.SettingItem
import com.deskvr.core.os.SettingsCatalog
import com.deskvr.core.os.SettingsSection
import com.deskvr.core.ui.GlassIconData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCatalogTest {
    private val d = DeskVrSettings()

    @Test fun everySectionHasRowsAndAnIcon() {
        for (s in SettingsSection.entries) {
            assertTrue(s.label, SettingsCatalog.rows(s, d).isNotEmpty())
            assertTrue(s.icon, s.icon in GlassIconData.names)
        }
        assertEquals(SettingsCatalog.ITEMS.size, SettingsCatalog.ITEMS.map { it.section to it.label }.toSet().size)
    }

    @Test fun everyRowReadsAndWritesItsOwnSetting() {
        for (i in SettingsCatalog.ITEMS) when (i) {
            // ("Pinch open" can't go below "pinch closed", so its lowest end moves with the other slider.)
            is SettingItem.Slider -> for (v in listOfNotNull(i.min.takeIf { i.label != "Pinch open above" }, i.max, (i.min + i.max) / 2f)) {
                val back = i.get(i.set(d, v).clamped())
                // Whole-number settings round; everything else comes back as set.
                assertEquals("${i.label} at $v", v, back, maxOf(1f * (if (i.max > 10f) 1f else 0f), (i.max - i.min) * 0.002f))
            }
            is SettingItem.Switch -> { assertEquals(i.label, !i.get(d), i.get(i.set(d, !i.get(d)))) }
            is SettingItem.Choice -> {
                assertTrue(i.label, i.get(d) in i.options.indices)
                for (n in i.options.indices) assertEquals(i.label, n, i.get(i.set(d, n).clamped()))
            }
            is SettingItem.Text -> if (!i.number) assertEquals(i.label, "abc", i.get(i.set(d, "abc"))) else assertEquals(i.label, "1234", i.get(i.set(d, "1234")))
        }
    }

    @Test fun defaultsAreInsideTheirSliders() {
        for (i in SettingsCatalog.ITEMS.filterIsInstance<SettingItem.Slider>()) assertTrue(i.label, i.get(d) in i.min..i.max)
    }

    @Test fun resetKeepsPairingAndFavourites() {
        val s = d.copy(pcToken = "t", ipdMm = 70f, favorites = listOf("vr:JARVIS"), firstRunDone = true)
        val r = SettingsCatalog.reset(s)
        assertEquals("t", r.pcToken); assertEquals(listOf("vr:JARVIS"), r.favorites); assertTrue(r.firstRunDone)
        assertNotEquals(70f, r.ipdMm)
    }
}
