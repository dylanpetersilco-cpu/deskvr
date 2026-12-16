package com.deskvr.core

import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.config.StartMode
import com.deskvr.core.dex.Dex
import com.deskvr.core.dex.DexApp
import com.deskvr.core.dex.DexAppCatalog
import com.deskvr.core.dex.DexDesktopSize
import com.deskvr.core.dex.DexDisplaySpec
import com.deskvr.core.dex.DexLaunch
import com.deskvr.core.dex.DexSetup
import com.deskvr.core.dex.DexSetupState
import com.deskvr.core.dex.DexTouch
import com.deskvr.core.menu.MenuConfig
import com.deskvr.core.screens.ContentResolution
import com.deskvr.core.screens.LayoutCodec
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.ScreenLimits
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DexTest {
    private fun st(id: Int, kind: ScreenKind) =
        ScreenState(id, kind, ScreenPose(0f, 0f, 1.2f), ScreenSize(27f, 15f), source = if (kind == ScreenKind.DEX_APP) Dex.appSource("a.b/a.b.Main") else Dex.DESKTOP_SOURCE)

    @Test fun startModeDefaultsToPc() {
        assertEquals(StartMode.PC, DeskVrSettings().startMode)
        assertEquals(DexDesktopSize.BIGGER_TEXT, DeskVrSettings().dexDesktop)
    }

    @Test fun componentValidation() {
        assertTrue(Dex.isComponent("com.android.chrome/com.google.android.apps.chrome.Main"))
        assertTrue(Dex.isComponent("a.b/a.b.Outer\$Inner"))
        assertFalse(Dex.isComponent("com.x"))
        assertFalse(Dex.isComponent("/com.x.Main"))
        assertFalse(Dex.isComponent("com.x/"))
        assertFalse(Dex.isComponent("com.x/Main;reboot"))
        assertFalse(Dex.isComponent("com.x/Ma in"))
        assertFalse(Dex.isComponent("a/b/c"))
    }

    @Test fun sourcesRoundTrip() {
        val c = "com.spotify.music/com.spotify.music.MainActivity"
        assertEquals(c, Dex.componentOf(Dex.appSource(c)))
        assertNull(Dex.componentOf(Dex.DESKTOP_SOURCE))
        assertNull(Dex.componentOf("dex:app:bad component"))
    }

    @Test fun displaySpecs() {
        val d = DexDisplaySpec.desktop(DexDesktopSize.BIGGER_TEXT)
        assertEquals(16f / 9f, d.aspect, 1e-3f)
        assertEquals(DexDesktopSize.MORE_SPACE.dpi, DexDisplaySpec.appWindow(DexDesktopSize.MORE_SPACE).dpi)
        assertEquals(1.6f, DexDisplaySpec.appWindow(DexDesktopSize.BIGGER_TEXT).aspect, 1e-3f)
    }

    @Test fun touchMapsCornersInsideTheDisplay() {
        val s = DexDisplaySpec(1600, 900, 220)
        assertEquals(0f to 0f, DexTouch.toPixel(0f, 0f, s))
        assertEquals(800f to 450f, DexTouch.toPixel(0.5f, 0.5f, s))
        val (x, y) = DexTouch.toPixel(1f, 1f, s)
        assertEquals(1599f, x, 1e-3f); assertEquals(899f, y, 1e-3f)
        assertEquals(0f to 0f, DexTouch.toPixel(-0.2f, -3f, s))
    }

    @Test fun catalogOrdersRecentsThenAlphabetical() {
        val apps = listOf(
            DexApp("YouTube", "com.google.android.youtube/.Main".replace("/.", "/com.google.android.youtube.")),
            DexApp("calculator", "com.calc/com.calc.Main"),
            DexApp("Bank", "com.bank/com.bank.Main"),
            DexApp("DeskVR", "com.deskvr/com.deskvr.MainActivity"),
            DexApp("Bank", "com.bank/com.bank.Main"), // duplicate
            DexApp("Notes", "com.notes/com.notes.Main"),
        )
        val ordered = DexAppCatalog.order(apps, listOf("com.notes/com.notes.Main", "gone.app/gone.app.Main"), "com.deskvr")
        assertEquals(listOf("Notes", "Bank", "calculator", "YouTube"), ordered.map { it.label })
    }

    @Test fun catalogPages() {
        val apps = (1..30).map { DexApp("App %02d".format(it), "p$it.x/p$it.x.Main") }
        assertEquals(3, DexAppCatalog.pageCount(apps.size))
        assertEquals(1, DexAppCatalog.pageCount(0))
        assertEquals(12, DexAppCatalog.page(apps, 0).size)
        assertEquals(6, DexAppCatalog.page(apps, 2).size)
        assertEquals(DexAppCatalog.page(apps, 2), DexAppCatalog.page(apps, 99))
    }

    @Test fun recentsMoveToFront() {
        val r = DexAppCatalog.touched(listOf("a/a.A", "b/b.B", "c/c.C"), "c/c.C")
        assertEquals(listOf("c/c.C", "a/a.A", "b/b.B"), r)
        assertEquals(8, (1..20).fold(emptyList<String>()) { acc, i -> DexAppCatalog.touched(acc, "p$i/p$i.M") }.size)
    }

    @Test fun launchCommandIsAnArgumentListOnTheRightDisplay() {
        val cmd = DexLaunch.forApp("com.calc/com.calc.Main", 7, freeform = true)
        assertEquals(listOf("am", "start", "--user", "current", "--display", "7", "--windowingMode", "5",
            "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
            "-f", Dex.FLAG_NEW_TASK.toString(), "-n", "com.calc/com.calc.Main"), cmd)
        assertFalse(DexLaunch.forApp("com.calc/com.calc.Main", 3, freeform = false).contains("--windowingMode"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun launchRefusesNonComponents() { DexLaunch.forApp("com.x/Main; reboot", 3, true) }

    @Test fun urlsOnlyHttp() {
        assertTrue(DexLaunch.isWebUrl("https://claude.ai/"))
        assertFalse(DexLaunch.isWebUrl("intent://x#Intent;end"))
        assertFalse(DexLaunch.isWebUrl("https://a b"))
        assertFalse(DexLaunch.isWebUrl("file:///sdcard/x"))
        val cmd = DexLaunch.forUrl("https://m.youtube.com/", 4, freeform = true)
        assertEquals("https://m.youtube.com/", cmd.last())
        assertTrue(cmd.containsAll(listOf("--display", "4", "android.intent.action.VIEW")))
    }

    @Test fun amFailureDetection() {
        assertFalse(DexLaunch.failed(0, "Starting: Intent { act=android.intent.action.MAIN }"))
        assertTrue(DexLaunch.failed(0, "Starting: Intent {}\nError: Activity class {x/y} does not exist."))
        assertTrue(DexLaunch.failed(0, "java.lang.SecurityException: Permission Denial"))
        assertTrue(DexLaunch.failed(255, ""))
        assertEquals("Activity class {x/y} does not exist.", DexLaunch.reason("Starting\nError: Activity class {x/y} does not exist."))
    }

    @Test fun setupStates() {
        assertEquals(DexSetupState.NOT_INSTALLED, DexSetup.state(false, false, 0, false, false))
        assertEquals(DexSetupState.NOT_RUNNING, DexSetup.state(true, false, 0, false, false))
        assertEquals(DexSetupState.TOO_OLD, DexSetup.state(true, true, 11, false, false))
        assertEquals(DexSetupState.NEEDS_PERMISSION, DexSetup.state(true, true, 13, false, false))
        assertEquals(DexSetupState.DENIED, DexSetup.state(true, true, 13, false, true))
        assertEquals(DexSetupState.READY, DexSetup.state(true, true, 13, true, false))
        for (s in DexSetupState.entries) assertTrue(DexSetup.steps(s).isNotEmpty())
    }

    @Test fun headlineSaysHowToRestartShizuku() {
        assertEquals(null, DexSetup.headline(DexSetupState.READY))
        for (s in DexSetupState.entries.filter { it != DexSetupState.READY }) assertTrue(!DexSetup.headline(s).isNullOrBlank())
        // After a phone restart: both ways to start it again are named.
        val line = DexSetup.headline(DexSetupState.NOT_RUNNING)!!
        assertTrue("Start-Shizuku.cmd" in line && "Open Shizuku" in line)
        assertTrue(DexSetup.steps(DexSetupState.NOT_RUNNING).any { "Start-Shizuku.cmd" in it })
    }

    @Test fun limitsOneDesktopAndFourDisplays() {
        val one = listOf(st(1, ScreenKind.DEX_DESKTOP))
        assertFalse(ScreenLimits.canAdd(one, ScreenKind.DEX_DESKTOP))
        assertTrue(ScreenLimits.canAdd(one, ScreenKind.DEX_APP))
        val four = one + (2..4).map { st(it, ScreenKind.DEX_APP) }
        assertFalse(ScreenLimits.canAdd(four, ScreenKind.DEX_APP))
        // Web screens don't count against phone displays.
        assertTrue(ScreenLimits.canAdd(four, ScreenKind.BROWSER))
        assertTrue(st(1, ScreenKind.DEX_APP).isDex && !st(1, ScreenKind.DEX_APP).isWeb)
    }

    @Test fun dexScreensSurviveTheLayoutCodec() {
        val states = listOf(st(1, ScreenKind.DEX_DESKTOP), st(2, ScreenKind.DEX_APP).copy(resolution = ContentResolution(1280, 800)))
        val back = LayoutCodec.decode(LayoutCodec.encode(states))
        assertEquals(listOf(ScreenKind.DEX_DESKTOP, ScreenKind.DEX_APP), back.map { it.kind })
        assertEquals(Dex.appSource("a.b/a.b.Main"), back[1].source)
    }

    @Test fun dexMenuKeepsSameSlotsWithApps() {
        assertEquals(MenuConfig.DEFAULT_ITEMS.size, MenuConfig.DEX_ITEMS.size)
        assertTrue(MenuConfig.DEX_ITEMS.size <= MenuConfig.MAX_SLOTS)
        assertTrue(MenuConfig.DEX_ITEMS.any { it.kind == ScreenKind.DEX_DESKTOP })
        assertTrue(MenuConfig.DEX_ITEMS.none { it.kind == ScreenKind.PC_MONITOR })
    }
}
