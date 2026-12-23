package com.deskvr.core

import com.deskvr.core.dex.DexApp
import com.deskvr.core.math.Quat
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.menu.MenuConfig
import com.deskvr.core.os.AppLibrary
import com.deskvr.core.os.AppOrigin
import com.deskvr.core.os.FileItem
import com.deskvr.core.os.FileKind
import com.deskvr.core.os.Files
import com.deskvr.core.os.HomeState
import com.deskvr.core.os.HomeTab
import com.deskvr.core.os.HomeWall
import com.deskvr.core.os.LibraryApp
import com.deskvr.core.os.MediaDump
import com.deskvr.core.os.PcApp
import com.deskvr.core.os.WallSpec
import com.deskvr.core.ui.GlassIconData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeOsTest {
    private val phone = listOf(DexApp("Spotify", "com.spotify.music/com.spotify.music.MainActivity"), DexApp("DeskVR", "com.deskvr/com.deskvr.MainActivity"))
    private val pc = listOf(PcApp("VSCode.Id", "Visual Studio Code"), PcApp("x", "Uninstall Foo"), PcApp("Chrome", "Google Chrome"))
    private val all = AppLibrary.build(phone, pc, "com.deskvr")

    // ---------------------------------------------------------------- library

    @Test fun phonePcAndWebShareOneLibrary() {
        for (o in AppOrigin.entries) assertTrue(o.name, all.any { it.origin == o })
        assertTrue(all.none { it.label == "DeskVR" || it.label.startsWith("Uninstall") })
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals(all.map { it.label.lowercase() }.sorted(), all.map { it.label.lowercase() })
        assertEquals("com.spotify.music/com.spotify.music.MainActivity", all.first { it.label == "Spotify" && it.origin == AppOrigin.PHONE }.target)
    }

    @Test fun theOldNineButtonsAreTheFirstFavourites() {
        val fav = AppLibrary.favorites(all, AppLibrary.DEFAULT_FAVORITES)
        assertEquals(MenuConfig.DEFAULT_ITEMS.size, fav.size)
        assertEquals("Browser", fav.first().label)
        assertEquals("Recenter", fav.last().label)
    }

    @Test fun favouritesKeepTheirOrderAndSurviveAMissingApp() {
        val ids = AppLibrary.toggled(listOf("pc:Chrome", "phone:gone/gone.Main"), "vr:JARVIS")
        assertEquals(listOf("Google Chrome", "Jarvis"), AppLibrary.favorites(all, ids).map { it.label })
        assertEquals(listOf("phone:gone/gone.Main", "vr:JARVIS"), AppLibrary.toggled(ids, "pc:Chrome"))
    }

    @Test fun searchPutsTheBestMatchFirst() {
        assertEquals("Visual Studio Code", AppLibrary.search(all, "vsc").first().label)
        assertEquals("Visual Studio Code", AppLibrary.search(all, "code").first().label)
        assertEquals("Google Chrome", AppLibrary.search(all, "chrome").first().label)
        assertEquals("Claude", AppLibrary.search(all, " CLAUDE ").first().label)
        assertTrue(AppLibrary.search(all, "zzzqq").isEmpty())
    }

    @Test fun everyIconNameExists() {
        val names = AppLibrary.TOOLS.map { it.icon } + AppLibrary.WEBSITES.map { it.icon }.filter { it.isNotEmpty() } +
            HomeTab.entries.map { it.icon } + FileKind.entries.map { it.icon }
        for (n in names) assertTrue("no icon $n", n in GlassIconData.names)
    }

    @Test fun letterTiles() {
        assertEquals("7", AppLibrary.letter("(7-Zip)"))
        assertEquals("?", AppLibrary.letter("--"))
        assertEquals(AppLibrary.plate(LibraryApp("phone:a/b", "Spotify", AppOrigin.PHONE)), AppLibrary.plate(LibraryApp("pc:x", "spotify", AppOrigin.PC)))
    }

    // ---------------------------------------------------------------- home state

    @Test fun searchLooksThroughEverythingFromAnySection() {
        val h = HomeState()
        h.open(); assertEquals(HomeTab.FAVORITES, h.tab)
        h.choose(HomeTab.FILES); h.startSearch(); h.type("spot")
        assertEquals("Spotify", h.apps(all, emptyList()).first().label)
        repeat(9) { h.backspace() }; assertEquals("", h.query)
        h.choose(HomeTab.PC)
        assertTrue(h.apps(all, emptyList()).all { it.origin == AppOrigin.PC || it.id == AppLibrary.PC_SCREENS.id })
        assertFalse(h.searching)
    }

    // ---------------------------------------------------------------- wall

    private fun wall(n: Int, spec: WallSpec = WallSpec.ICONS, origin: Vec3 = Vec3(1f, 0.2f, -0.5f), yaw: Float = 0.7f) =
        HomeWall().apply { place(origin, yaw); show(n, spec, reset = true) }

    private fun aim(w: HomeWall, i: Int) = Ray(w.origin, (w.tileRect(i).center - w.origin).normalized())

    private fun ray(w: HomeWall, yawDeg: Float) = Ray(w.origin, Quat.fromYaw(w.yaw - Math.toRadians(yawDeg.toDouble()).toFloat()).rotate(Vec3.FORWARD))

    @Test fun everyVisibleTileFacesYouCanBePinchedAndNoneOverlap() {
        for (spec in listOf(WallSpec.ICONS, WallSpec.FILES, WallSpec.CARDS)) for (n in listOf(1, 4, 9, 40)) {
            val w = wall(n, spec)
            for (i in w.visible()) {
                if (w.tileAlpha(i) < 0.5f) continue
                assertEquals("$spec tile $i of $n", i, w.hit(aim(w, i))!!.first)
                val r = w.tileRect(i)
                assertTrue(r.normal.dot((w.origin - r.center).normalized()) > 0.999f)
                assertTrue("upright", r.right.y == 0f || kotlin.math.abs(r.right.y) < 1e-5f)
                // Corners stay inside this tile's own cell, so neighbours can't touch.
                assertTrue(spec.halfWDeg * 2 < spec.colDeg && spec.halfHDeg * 2 < spec.rowDeg)
            }
        }
    }

    @Test fun aFewTilesAreCentredAndDoNotScroll() {
        val w = wall(3)
        assertEquals(0f, w.maxScroll, 0f)
        val c = w.tileRect(1).center - w.origin
        val ahead = Quat.fromYaw(w.yaw).rotate(Vec3.FORWARD)
        assertTrue(c.normalized().dot(ahead) > 0.998f) // straight ahead, a touch above eye level
        assertEquals(IntRange.EMPTY, wall(0).visible())
    }

    @Test fun flickingScrollsAndSettlesOnAColumn() {
        val w = wall(90)
        w.press(ray(w, 20f), 0)
        var t = 0L
        for (d in 1..8) { t += 33; w.drag(ray(w, 20f - d * 3f), t) }
        assertFalse("a flick opens nothing", w.release())
        val atRelease = w.scroll
        assertTrue(atRelease > 1f)
        repeat(400) { w.step(1 / 60f) }
        assertTrue("glides on", w.scroll > atRelease)
        assertEquals(Math.round(w.scroll).toFloat(), w.scroll, 1e-3f)
        assertFalse(w.moving)
    }

    @Test fun theEndsSpringBack() {
        val w = wall(90)
        w.press(ray(w, 0f), 0); w.drag(ray(w, 5f), 33); w.drag(ray(w, 40f), 500)
        assertTrue(w.scroll < 0f)
        w.release(); repeat(300) { w.step(1 / 60f) }
        assertEquals(0f, w.scroll, 1e-3f)
        repeat(30) { w.page(1); repeat(120) { w.step(1 / 60f) } }
        assertEquals(w.maxScroll, w.scroll, 1e-3f)
    }

    @Test fun aLongDriftingPinchStillOpensTheTile() {
        val w = wall(90)
        w.press(ray(w, 10f), 0)
        w.drag(ray(w, 11f), 100); w.drag(ray(w, 12.5f), 300)
        assertFalse(w.heldLongEnough(300))
        assertTrue(w.heldLongEnough(360))
        assertEquals("nothing slid", 0f, w.scroll, 0f)
        assertTrue(w.release())
    }

    @Test fun refreshingTheListKeepsYourPlace() {
        val w = wall(90); w.page(1); repeat(200) { w.step(1 / 60f) }
        val at = w.scroll; assertTrue(at > 0f)
        w.show(95, WallSpec.ICONS, reset = false); assertEquals(at, w.scroll, 0f)
        w.show(3, WallSpec.ICONS, reset = false); assertEquals(0f, w.scroll, 0f)
    }

    // ---------------------------------------------------------------- files

    @Test fun filesSortFoldersFirstAndNumbersInOrder() {
        fun f(n: String, dir: Boolean = false) = FileItem(n, n, Files.kindOf(n, dir), true)
        val s = Files.sorted(listOf(f("part 10.mp4"), f("part 2.mp4"), f("Zed", true), f("a.JPG")))
        assertEquals(listOf("Zed", "a.JPG", "part 2.mp4", "part 10.mp4"), s.map { it.name })
        assertEquals(FileKind.PHOTO, s[1].kind)
        assertEquals("video:part 2.mp4", Files.mediaSource(s[2]))
        assertNull(Files.mediaSource(s[0]))
        val (album, at) = Files.album(s, s[2])
        assertEquals(3, album.size); assertEquals(1, at)
    }

    // ---------------------------------------------------------------- now playing

    @Test fun readsThePlayingSessionFromTheDump() {
        val dump = """
            MEDIA SESSION SERVICE (dumpsys media_session)
              Sessions Stack - have 2 sessions:
                YouTube com.google.android.youtube/YouTube/12 (userId=0)
                  package=com.google.android.youtube
                  active=true
                  state=PlaybackState {state=PAUSED(2), position=1000, buffered position=0, speed=0.0}
                  metadata: size=5, description=A video, Someone, null
                spotify-media-session com.spotify.music/spotify-media-session/3 (userId=0)
                  package=com.spotify.music
                  state=PlaybackState {state=PLAYING(3), position=5, buffered position=0, speed=1.0}
                  metadata: size=9, description=Hello, Goodbye, The Beatles, 1
        """.trimIndent()
        val n = MediaDump.parse(dump) { it.substringAfterLast('.') }!!
        assertEquals("Hello, Goodbye", n.title); assertEquals("The Beatles", n.artist); assertTrue(n.playing); assertEquals("music", n.app)
        val old = MediaDump.parse("package=a.b\nstate=PlaybackState {state=3, position=1}\nmetadata:size=1, description=Song, null, null")!!
        assertEquals("Song", old.title); assertEquals("", old.artist); assertTrue(old.playing)
        assertNull(MediaDump.parse("package=a.b\nstate=null\nmetadata:size=0, description=null"))
        assertNull(MediaDump.parse(""))
    }

    @Test fun aFewTilesStandInOneRow() {
        val w = HomeWall()
        w.show(3, WallSpec.ICONS, reset = true)
        val y = (0..2).map { w.tileRect(it).center.y }
        assertTrue(y.max() - y.min() < 0.05f)
        assertTrue(w.tileRect(0).center.x < w.tileRect(2).center.x)
        w.show(30, WallSpec.ICONS, reset = true)
        assertEquals(3, w.spec.rows)
    }
}
