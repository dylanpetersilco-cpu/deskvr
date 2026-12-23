package com.deskvr.core.os

import com.deskvr.core.dex.DexApp
import com.deskvr.core.jarvis.JarvisApp
import com.deskvr.core.jarvis.OpenTargets
import com.deskvr.core.menu.MenuConfig

/** Where an app in the library comes from. */
enum class AppOrigin(val label: String) { DESKVR("DeskVR"), WEB("Web"), PHONE("Phone"), PC("PC") }

/**
 * One thing you can open from Home. [id] never changes between sessions (favourites are saved by it):
 * "vr:<name>" a DeskVR screen or tool, "web:<address>", "phone:<package/activity>", "pc:<Start menu id>".
 * [icon] is a DeskVR glyph name, "" when the app has a picture of its own (or gets a letter tile).
 * [phonePackage] is the phone app of a website, whose installed icon the website may show.
 */
data class LibraryApp(val id: String, val label: String, val origin: AppOrigin, val icon: String = "", val phonePackage: String = "") {
    val target: String get() = id.substringAfter(':')
}

/** A program in the PC's Start menu, as the PC app lists it. */
data class PcApp(val id: String, val name: String)

/**
 * The one library behind Home (OS2): the phone's apps, the PC's programs and websites side by side, with
 * no laptop-or-phone mode. Pure logic, tested in AppLibraryTest.
 */
object AppLibrary {
    private fun vr(name: String, label: String, icon: String) = LibraryApp("vr:$name", label, AppOrigin.DESKVR, icon)

    val PC_SCREENS = vr("PC_MONITOR", "PC screens", "pc")
    val PHONE_SCREEN = vr("PHONE", "Phone", "phone")
    val PHONE_DESKTOP = vr("DEX_DESKTOP", "Phone desktop", "grid2x2")
    val JARVIS = vr("JARVIS", "Jarvis", "mic")
    val RECENTER = vr("recenter", "Recenter", "recenter")

    /** DeskVR's own screens and tools. Names in lower case are the dock's buttons. */
    val TOOLS: List<LibraryApp> = listOf(
        PC_SCREENS, PHONE_SCREEN, PHONE_DESKTOP, JARVIS, RECENTER,
        vr("environment", "Places", "environment"), vr("layouts", "Scenes", "layouts"), vr("cinema", "Cinema", "film"),
        vr("tabletop", "Tabletop", "tabletop"), vr("camera", "Camera", "camera3p"), vr("record", "Record", "record"),
        vr("keyboard", "Keyboard", "keyboard"),
    )

    private fun web(label: String, url: String, icon: String = "", pkg: String = "") = LibraryApp("web:$url", label, AppOrigin.WEB, icon, pkg)

    /** Every website DeskVR knows by name (the hand menu's, then Jarvis's list), each address once. */
    val WEBSITES: List<LibraryApp> = (
        MenuConfig.DEFAULT_ITEMS.filter { it.url.isNotEmpty() }.map { web(it.label, it.url, it.icon, it.androidPackage) } +
            JarvisApp.entries.map { web(it.label, it.url, "", it.androidPackage) } +
            OpenTargets.SITES.map { web(it.label, it.url, "", it.androidPackage) }
        ).distinctBy { it.id }.distinctBy { it.label.lowercase() }

    /** The nine buttons of the old hand menu: the favourites Home starts with (Dylan, 22 Dec). */
    val DEFAULT_FAVORITES: List<String> = MenuConfig.DEFAULT_ITEMS.map { item ->
        when {
            item.url.isNotEmpty() -> "web:${item.url}"
            item.kind == null -> RECENTER.id
            else -> "vr:${item.kind.name}"
        }
    }

    /** Everything, in alphabetical order. [ownPackage] (DeskVR itself) is left out. */
    fun build(phone: List<DexApp>, pc: List<PcApp>, ownPackage: String): List<LibraryApp> {
        val phoneApps = phone.filter { it.packageName != ownPackage }.map { LibraryApp("phone:${it.component}", it.label, AppOrigin.PHONE) }
        val pcApps = pc.filter { usefulPcApp(it.name) && it.id.isNotBlank() }.map { LibraryApp("pc:${it.id}", it.name, AppOrigin.PC) }
        return (TOOLS + WEBSITES + phoneApps + pcApps).distinctBy { it.id }
            .sortedWith(compareBy({ it.label.lowercase() }, { it.origin.ordinal }, { it.id }))
    }

    /** Start-menu entries that aren't programs you'd open: uninstallers, readme files, help pages. */
    fun usefulPcApp(name: String): Boolean {
        val n = name.trim().lowercase()
        return n.isNotEmpty() && PC_CLUTTER.none { n.contains(it) }
    }
    private val PC_CLUTTER = listOf("uninstall", "readme", "read me", "release notes", "documentation", "license", "licence")

    /** The favourites in their own order; ones no longer installed are skipped (and come back if reinstalled). */
    fun favorites(all: List<LibraryApp>, ids: List<String>): List<LibraryApp> {
        val byId = all.associateBy { it.id }
        return ids.mapNotNull { byId[it] }
    }

    fun toggled(ids: List<String>, id: String): List<String> = if (id in ids) ids - id else ids + id

    /**
     * Apps matching what was typed, best first: the whole name, then names starting with it, then a word
     * starting with it, then first letters ("vsc" = Visual Studio Code), then anywhere inside.
     */
    fun search(all: List<LibraryApp>, query: String): List<LibraryApp> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return all
        return all.mapNotNull { a -> score(a.label.lowercase(), q)?.let { a to it } }
            .sortedWith(compareBy({ it.second }, { it.first.label.length }, { it.first.label.lowercase() }))
            .map { it.first }
    }

    private fun score(name: String, q: String): Int? {
        val words = name.split(' ', '-', '.', '_', ':').filter { it.isNotEmpty() }
        return when {
            name == q -> 0
            name.startsWith(q) -> 1
            words.any { it.startsWith(q) } -> 2
            q.length >= 2 && words.joinToString("") { it.take(1) }.startsWith(q) -> 3
            q.length >= 2 && name.contains(q) -> 4
            else -> null
        }
    }

    /** The big letter on an app without a picture. */
    fun letter(label: String): String = label.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"

    /** The plate behind a letter or glyph, top and bottom colour (0xAARRGGBB), always the same for the same app. */
    fun plate(app: LibraryApp): Pair<Long, Long> = shade(TOOL_PLATES[app.target.takeIf { app.origin == AppOrigin.DESKVR }] ?: PLATES[Math.floorMod(app.label.lowercase().hashCode(), PLATES.size)])

    /** [color] a little lighter, and a good deal darker: a plate lit from above. */
    fun shade(color: Long): Pair<Long, Long> = mix(color, 0xFFFFFF, 0.14f) to mix(color, 0x05070C, 0.34f)

    private fun mix(c: Long, with: Long, k: Float): Long = 0xFF000000L or listOf(16, 8, 0).fold(0L) { acc, s ->
        val a = (c shr s) and 0xFF; val b = (with shr s) and 0xFF
        acc or ((a + ((b - a) * k).toLong()).coerceIn(0, 255) shl s)
    }

    /** DeskVR's own screens and tools: one steady colour each, so they are found by colour as well as by sign. */
    private val TOOL_PLATES = mapOf(
        "PC_MONITOR" to 0xFF2F6FE4L, "PHONE" to 0xFF2E9E5BL, "DEX_DESKTOP" to 0xFF1C8C94L, "JARVIS" to 0xFF1295B8L, "recenter" to 0xFF5A6A86L,
        "environment" to 0xFF2C8F6FL, "layouts" to 0xFF6B57D8L, "cinema" to 0xFFB23A4EL, "tabletop" to 0xFFB9762AL, "camera" to 0xFF8A4FC0L,
        "record" to 0xFFD0433DL, "keyboard" to 0xFF4C5A73L,
    )
    private val PLATES = listOf(0xFF3B6FE0L, 0xFF7A4FD6L, 0xFFB8468FL, 0xFFC2553FL, 0xFF9A6B1FL, 0xFF3F8A4BL, 0xFF1F8A8AL, 0xFF5B6475L)
}
