package com.deskvr.core

import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.ui.AnimValue
import com.deskvr.core.ui.Contrast
import com.deskvr.core.ui.ControlVisual
import com.deskvr.core.ui.CubicBezier
import com.deskvr.core.ui.DockLayout
import com.deskvr.core.ui.DockSlot
import com.deskvr.core.ui.GlassIconData
import com.deskvr.core.ui.GlassTokens
import com.deskvr.core.ui.LazyFollow
import com.deskvr.core.ui.Rect2
import com.deskvr.core.ui.SdfGenerator
import com.deskvr.core.ui.TooltipPlacement
import com.deskvr.core.ui.UiMetrics
import com.deskvr.core.ui.WindowChromeLayout
import com.deskvr.core.ui.WordSuggestions
import com.deskvr.core.ui.tooClose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GlassUiTest {

    // ---------------------------------------------------------------- tokens

    /** Minimal JSON reader for the test (objects, arrays, strings, numbers). */
    private class MiniJson(private val s: String) {
        private var i = 0
        fun parse(): Any? { ws(); return value() }
        private fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun value(): Any? {
            ws()
            return when (s[i]) {
                '{' -> obj(); '[' -> arr(); '"' -> str()
                't' -> { i += 4; true }; 'f' -> { i += 5; false }; 'n' -> { i += 4; null }
                else -> num()
            }
        }
        private fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>(); i++; ws()
            if (s[i] == '}') { i++; return m }
            while (true) { ws(); val k = str(); ws(); i++; m[k] = value(); ws(); if (s[i++] == '}') return m }
        }
        private fun arr(): List<Any?> {
            val l = ArrayList<Any?>(); i++; ws()
            if (s[i] == ']') { i++; return l }
            while (true) { l += value(); ws(); if (s[i++] == ']') return l }
        }
        private fun str(): String { val sb = StringBuilder(); i++; while (s[i] != '"') { if (s[i] == '\\') i++; sb.append(s[i++]) }; i++; return sb.toString() }
        private fun num(): Double { val st = i; while (i < s.length && (s[i].isDigit() || s[i] in "+-.eE")) i++; return s.substring(st, i).toDouble() }
    }

    private fun tokensFile(): File {
        val p = System.getProperty("deskvr.tokens")
        return if (p != null) File(p) else File("../design/tokens.json")
    }

    @Test fun generatedTokensMatchJson() {
        @Suppress("UNCHECKED_CAST")
        val root = MiniJson(tokensFile().readText()).parse() as Map<String, Any?>
        var checked = 0
        fun walk(prefix: String, obj: Map<String, Any?>) {
            val cls = Class.forName(prefix)
            for ((k, v) in obj) {
                when (v) {
                    is Map<*, *> -> { @Suppress("UNCHECKED_CAST") walk(prefix + "$" + k.replaceFirstChar { it.uppercase() }, v as Map<String, Any?>) }
                    is String -> if (v.startsWith("#")) {
                        val h = v.removePrefix("#")
                        val expected = (h.substring(6, 8) + h.substring(0, 6)).toLong(16)
                        assertEquals("$prefix.$k", expected, cls.getField(k).getLong(null)); checked++
                    }
                    is Double -> { assertEquals("$prefix.$k", v.toFloat(), cls.getField(k).getFloat(null), 1e-6f); checked++ }
                    else -> Unit
                }
            }
        }
        walk("com.deskvr.core.ui.GlassTokens", root)
        assertTrue("checked $checked tokens", checked > 100)
    }

    // ---------------------------------------------------------------- contrast

    @Test fun textContrastPassesOverWorstCaseBackdrops() {
        val c = GlassTokens.Color
        for (backdrop in listOf(0xFFFFFFFFL, 0xFF000000L, 0xFF808080L, 0xFFFFE6B0L)) {
            val glass = Contrast.glassOver(backdrop)
            val raised = Contrast.over(c.surfaceRaised, glass)
            for ((name, fg, bg) in listOf(
                Triple("primary", c.textPrimary, glass), Triple("secondary", c.textSecondary, glass),
                Triple("secondary on raised", c.textSecondary, raised), Triple("accent text", c.textAccent, glass),
                Triple("danger", c.danger, glass), Triple("warning", c.warning, glass), Triple("success raised", c.success, raised),
            )) {
                val ratio = Contrast.ratio(Contrast.over(fg, bg), bg)
                assertTrue("$name over ${backdrop.toString(16)} = $ratio", ratio >= 4.5)
            }
        }
        assertTrue(Contrast.ratio(c.onAccent, c.accentStrong) >= 4.5)
        assertTrue(Contrast.ratio(c.onSelected, c.selectedFill) >= 4.5)
        assertTrue(Contrast.ratio(0xFFFFFFFFL, c.dangerFill) >= 4.5)
        // Non-text: focus ring at least 3:1 against glass over a white wall.
        assertTrue(Contrast.ratio(c.focusRing, Contrast.glassOver(0xFFFFFFFFL)) >= 3.0)
    }

    @Test fun highContrastGlassIsDarker() {
        val normal = Contrast.glassOver(0xFFFFFFFFL)
        val hc = Contrast.glassOver(0xFFFFFFFFL, GlassTokens.Color.glassTintHighContrast)
        assertTrue(Contrast.luminance(hc) < Contrast.luminance(normal))
    }

    // ---------------------------------------------------------------- metrics and scale

    @Test fun dpIsAngular() {
        assertEquals(0.048f, UiMetrics.dpToMeters(48f, 1f), 1e-6f)
        assertEquals(0.0432f, UiMetrics.dpToMeters(48f, 0.9f), 1e-6f)
        assertEquals(UiMetrics.dpToDegrees(48f), Math.toDegrees(2 * Math.atan(0.0432 / 2 / 0.9)).toFloat(), 1e-3f)
        // label text is about 1 degree tall at 1 m
        assertEquals(1.03f, UiMetrics.dpToDegrees(GlassTokens.Type.Label.size), 0.05f)
    }

    @Test fun uiScaleClampsAndScales() {
        assertEquals(0.8f, UiMetrics.clampScale(0.1f), 0f)
        assertEquals(1.4f, UiMetrics.clampScale(9f), 0f)
        assertEquals(UiMetrics.dpToMeters(10f, 1f) * 1.4f, UiMetrics.dpToMeters(10f, 1f, 3f), 1e-6f)
        val s = DeskVrSettings(uiScale = 2f, uiSoundVolume = 3f).clamped()
        assertEquals(1.4f, s.uiScale, 0f); assertEquals(1f, s.uiSoundVolume, 0f)
        assertFalse(DeskVrSettings(lowPowerMode = true).effective().glassBlur)
    }

    @Test fun targetsNeverShrinkBelowMinimum() {
        for (scale in listOf(0.8f, 0.9f, 1f, 1.2f, 1.4f)) {
            for (dp in listOf(20f, 40f, 48f, 60f)) {
                val unscaled = UiMetrics.clampTarget(dp, scale)
                assertTrue("dp=$dp scale=$scale", unscaled * UiMetrics.clampScale(scale) >= GlassTokens.Size.targetMin - 1e-3f)
                assertTrue(unscaled >= dp)
            }
        }
        // At 1 m the minimum target is at least the brief's 3 cm (preferred 4 cm).
        assertTrue(UiMetrics.dpToMeters(GlassTokens.Size.targetMin, 1f) >= 0.04f)
    }

    // ---------------------------------------------------------------- dock

    private fun dockSlots(statusW: Float = 150f) = listOf(
        DockSlot.Button("home", "Home", "home"), DockSlot.Button("browser", "Browser", "browser"),
        DockSlot.Button("claude", "Claude", "assistant"), DockSlot.Button("youtube", "YouTube", "video"),
        DockSlot.Button("pc", "PC Screen", "pc"), DockSlot.Divider("d1"),
        DockSlot.Button("layouts", "Layouts", "layouts", tool = true), DockSlot.Button("keyboard", "Keyboard", "keyboard", tool = true),
        DockSlot.Button("passthrough", "Passthrough", "passthrough", tool = true), DockSlot.Button("recenter", "Recenter", "recenter", tool = true),
        DockSlot.Divider("d2"), DockSlot.Status("status", statusW),
    )

    @Test fun dockSizingIsSymmetricAndOrdered() {
        val g = DockLayout.layout(dockSlots())
        val first = g.slots.first().second; val last = g.slots.last().second
        assertEquals(-first.x, last.right, 1e-3f)
        assertTrue(g.width > last.right - first.x)
        for (i in 1 until g.slots.size) assertTrue(g.slots[i].second.x >= g.slots[i - 1].second.right)
        assertEquals("browser", g.hit(g.rectOf("browser")!!.cx, 0f)?.id)
        assertEquals(null, g.hit(g.rectOf("d1")!!.cx, 0f))
        assertEquals(60f, g.rectOf("home")!!.w, 0f)
        // Dock at 0.9 m stays within a comfortable ~45 degrees wide.
        val deg = UiMetrics.dpToDegrees(g.width)
        assertTrue("dock is $deg degrees wide", deg < 50f)
    }

    @Test fun dockGrowsWhenScaledDownToKeepTargets() {
        val small = DockLayout.layout(dockSlots(), uiScale = 0.8f)
        assertEquals(60f, small.rectOf("home")!!.w, 1e-3f) // 60*0.8 = 48 = min, so unchanged
        val big = DockLayout.layout(dockSlots(), uiScale = 1.4f)
        assertEquals(60f, big.rectOf("home")!!.w, 1e-3f)
    }

    @Test fun neighbouringDockTargetsAreSpaced() {
        val g = DockLayout.layout(dockSlots())
        val buttons = g.slots.filter { it.first is DockSlot.Button }.map { it.second }
        for (i in 1 until buttons.size) assertTrue(buttons[i].x - buttons[i - 1].right >= 8f - 1e-3f)
    }

    // ---------------------------------------------------------------- tooltip

    @Test fun tooltipCentresUnderAnchorAndClamps() {
        val mid = TooltipPlacement.place(Rect2(-30f, -30f, 60f, 60f), 100f, 32f, -400f, 400f)
        assertEquals(0f, mid.cx, 1e-3f); assertEquals(30f + 14f, mid.y, 1e-3f)
        val atRight = TooltipPlacement.place(Rect2(340f, -30f, 60f, 60f), 120f, 32f, -400f, 400f)
        assertEquals(400f, atRight.right, 1e-3f)
        val atLeft = TooltipPlacement.place(Rect2(-400f, -30f, 60f, 60f), 120f, 32f, -400f, 400f)
        assertEquals(-400f, atLeft.x, 1e-3f)
        val tooWide = TooltipPlacement.place(Rect2(0f, 0f, 10f, 10f), 900f, 32f, -400f, 400f)
        assertEquals(0f, tooWide.cx, 1e-3f)
    }

    // ---------------------------------------------------------------- motion

    @Test fun standardEaseMatchesCurveShape() {
        val e = CubicBezier.STANDARD
        assertEquals(0f, e.ease(0f), 0f); assertEquals(1f, e.ease(1f), 0f)
        assertTrue(e.ease(0.25f) > 0.5f) // fast start, calm end
        var prev = 0f
        for (i in 1..20) { val v = e.ease(i / 20f); assertTrue(v >= prev - 1e-4f); prev = v }
    }

    @Test fun animValueTweensAndSprings() {
        val a = AnimValue(0f, durationMs = 180f)
        a.set(1f); repeat(10) { a.step(20f) }
        assertEquals(1f, a.value, 1e-4f)
        val s = AnimValue(0f, spring = true); s.set(1f)
        var maxV = 0f
        repeat(120) { s.step(1000f / 120f); maxV = maxOf(maxV, s.value) }
        assertTrue("spring overshoots a little: $maxV", maxV > 1.01f && maxV < 1.3f)
        assertEquals(1f, s.value, 0.01f)
        val r = AnimValue(0f, spring = true); r.set(1f)
        var maxR = 0f
        repeat(60) { r.step(1000f / 120f, reduceMotion = true); maxR = maxOf(maxR, r.value) }
        assertTrue("reduce motion: no overshoot", maxR <= 1.0001f)
        assertEquals(1f, r.value, 1e-3f)
    }

    @Test fun controlVisualStates() {
        val idle = ControlVisual.of(0f, 0f, false)
        assertEquals(1f, idle.scale, 0f); assertEquals(0f, idle.liftMm, 0f)
        val hover = ControlVisual.of(1f, 0f, false)
        assertTrue(hover.scale in 1.04f..1.08f); assertTrue(hover.liftMm > 0f); assertTrue(hover.brightness > 1f)
        val press = ControlVisual.of(1f, 1f, false)
        assertTrue(press.scale < hover.scale); assertTrue(press.liftMm < 0f); assertTrue(press.brightness < 1f)
        val reduced = ControlVisual.of(1f, 0f, true)
        assertEquals(1f, reduced.scale, 0f); assertEquals(0f, reduced.liftMm, 0f)
    }

    @Test fun toastFollowIgnoresSmallTurnsThenCatchesUp() {
        val f = LazyFollow(deadzoneDeg = 10f, rateHz = 2f)
        f.update(0f, 0f, 0.016f)
        repeat(60) { f.update(Math.toRadians(5.0).toFloat(), 0f, 1f / 60f) }
        assertEquals(0f, f.yaw, 1e-6f)
        repeat(240) { f.update(Math.toRadians(40.0).toFloat(), 0f, 1f / 60f) }
        assertEquals(Math.toRadians(40.0).toFloat(), f.yaw, 0.05f)
    }

    // ---------------------------------------------------------------- window chrome

    @Test fun chromeLayoutKeepsTargetsAndOrder() {
        val ids = listOf("back", "reload", "address", "rotate", "size", "curve")
        val g = WindowChromeLayout.layout(0.35f, 0.2f, 1.2f, 1f, ids)
        val m = g.metersPerDp
        assertTrue(g.grabHit.y + g.grabHit.h < -0.2f) // below the window
        assertTrue(g.topPill.y > 0.2f)              // above the window
        assertTrue(g.close.x > g.grabBar.right)     // close is right of the grab bar
        assertTrue(g.close.w / m >= GlassTokens.Size.targetMin - 1e-3f)
        val xs = g.topButtons.map { it.second }
        for (i in 1 until xs.size) assertTrue(xs[i].x > xs[i - 1].right)
        assertTrue(xs.last().right <= g.topPill.right + 1e-5f)
        assertEquals(4, g.corners.size)
        // Chrome scales with distance (constant angular size)
        val far = WindowChromeLayout.layout(0.35f, 0.2f, 2.4f, 1f, ids)
        assertEquals(g.close.w * 2f, far.close.w, 1e-5f)
    }

    @Test fun spacingCheck() {
        assertTrue(tooClose(Rect2(0f, 0f, 48f, 48f), Rect2(50f, 0f, 48f, 48f)))
        assertFalse(tooClose(Rect2(0f, 0f, 48f, 48f), Rect2(60f, 0f, 48f, 48f)))
    }

    // ---------------------------------------------------------------- keyboard suggestions, icons, sdf

    @Test fun suggestions() {
        assertEquals(listOf("help", "hello"), WordSuggestions.suggest("hel", 2))
        assertTrue(WordSuggestions.suggest("Yo").all { it.first().isUpperCase() })
        assertTrue(WordSuggestions.suggest("").isEmpty())
        assertEquals("wor", WordSuggestions.currentWord("hello wor"))
        assertEquals("", WordSuggestions.currentWord("hello "))
    }

    @Test fun everyIconTheUiUsesExists() {
        val used = listOf("home", "browser", "assistant", "video", "pc", "layouts", "keyboard", "passthrough", "passthroughOff",
            "recenter", "close", "mic", "settings", "back", "reload", "rotate", "size", "curve", "shift", "caps", "backspace", "enter",
            "exit", "volume", "ipd", "lens", "brightness", "thermometer", "lowPower", "bluetooth", "pcLink", "wifi", "wifiOff",
            "batteryFull", "batteryMedium", "batteryLow", "rowOf3", "grid2x2", "centerSides", "gather", "testPattern", "check", "alert", "renderScale")
        for (u in used) assertTrue(u, u in GlassIconData.names)
        assertTrue(GlassIconData.paths.values.all { ps -> ps.all { it.startsWith("M") || it.startsWith("m") } })
    }

    @Test fun sdfOfDiscIsSignedDistance() {
        val n = 32; val r = 8f
        val cov = FloatArray(n * n) { i -> val x = i % n - 15.5f; val y = i / n - 15.5f; if (x * x + y * y <= r * r) 1f else 0f }
        val sdf = SdfGenerator.generate(cov, n, n, spread = 4f)
        fun at(x: Int, y: Int) = sdf[y * n + x].toInt() and 0xFF
        assertEquals(255, at(16, 16))       // deep inside
        assertEquals(0, at(0, 0))           // far outside
        val edge = at(16 + 8, 16)           // about on the edge
        assertTrue("edge=$edge", edge in 96..160)
        assertTrue(at(16 + 6, 16) > edge && at(16 + 10, 16) < edge)
    }
}
