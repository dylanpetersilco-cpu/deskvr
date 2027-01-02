package com.deskvr.vr

import android.content.Context
import android.util.Log
import android.view.KeyEvent
import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.dex.DexApp
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.os.AppLibrary
import com.deskvr.core.os.AppOrigin
import com.deskvr.core.os.FileItem
import com.deskvr.core.os.FileKind
import com.deskvr.core.os.HomeState
import com.deskvr.core.os.HomeTab
import com.deskvr.core.os.HomeWall
import com.deskvr.core.os.look
import com.deskvr.core.os.LibraryApp
import com.deskvr.core.os.SettingItem
import com.deskvr.core.os.SettingsCatalog
import com.deskvr.core.os.SettingsSection
import com.deskvr.core.os.WallSpec
import com.deskvr.core.render.FrameSignature
import com.deskvr.core.screens.ContentFit
import com.deskvr.core.screens.WorldRect
import com.deskvr.core.ui.AnimValue
import com.deskvr.core.ui.CubicBezier
import com.deskvr.core.ui.GlassTokens
import com.deskvr.feedback.Feedback
import com.deskvr.gl.Draw
import com.deskvr.net.PcApi
import com.deskvr.os.HomeData
import com.deskvr.os.PictureCache
import com.deskvr.screens.ScreenEntity
import com.deskvr.ui.glass.Align
import com.deskvr.ui.glass.Frame
import com.deskvr.ui.glass.HomeBar
import com.deskvr.ui.glass.HomeSettingsPanel
import com.deskvr.ui.glass.TextStyle
import com.deskvr.ui.glass.UiCtx

/** What Home asks of the scene. GL thread. */
interface HomeActions {
    val settings: DeskVrSettings
    fun headPos(): Vec3
    fun headYaw(): Float
    fun openScreens(): List<ScreenEntity>
    fun titleOf(e: ScreenEntity): String
    fun openApp(app: LibraryApp, nowMs: Long)
    fun openPhoneApp(app: DexApp, nowMs: Long)
    fun openMedia(item: FileItem, folder: List<FileItem>, nowMs: Long)
    fun openPcFile(item: FileItem, nowMs: Long)
    fun showScreen(e: ScreenEntity)
    fun closeScreen(e: ScreenEntity)
    /** [done] false while a slider still moves: shown live, not saved yet. */
    fun changeSettings(s: DeskVrSettings, section: SettingsSection, done: Boolean)
    /** "lens", "calibrate", "phone" or "reset". */
    fun settingsAction(id: String, nowMs: Long)
    fun showKeyboard(show: Boolean)
    fun message(text: String, icon: String?)
    fun homeOpened()
    fun homeClosed()
}

/**
 * Home, DeskVR's own home screen (OS1-OS7, Dylan 22 Dec): a curved wall of floating apps around you, a bar of
 * sections under it, everything open as live cards, files, what is playing, and every setting. Opened with the
 * Spider-Man pose, the dock's Home button, the PC keyboard or Jarvis. The rules (what is on the wall, how it
 * moves) are in core.os; this draws them and turns pinches into actions. GL thread.
 */
class HomeOs(private val context: Context, pcApi: PcApi, private val feedback: Feedback, post: (() -> Unit) -> Unit, private val act: HomeActions) {
    private sealed class Tile {
        data class App(val app: LibraryApp, val on: Boolean) : Tile()
        data class Item(val file: FileItem) : Tile()
        data class Card(val screen: ScreenEntity) : Tile()
    }

    val state = HomeState()
    val wall = HomeWall()
    val bar = HomeBar(state)
    val panel = HomeSettingsPanel()
    val data = HomeData(context, pcApi, post)
    private val pictures = PictureCache(context, pcApi)

    val open: Boolean get() = state.open
    /** The open screens are on the wall as live cards, so their pictures must keep coming. */
    val showsCards: Boolean get() = state.open && state.tab == HomeTab.OPEN && !state.searching
    /** 0 = closed .. 1 = open; the open screens fade out against it. */
    val fade = AnimValue(0f, GlassTokens.Motion.baseMs)
    /** Your real room shows behind Home instead of its background (double tap on the goggles, or the dock's eye). */
    var roomBehind = false
    val yaw: Float get() = wall.yaw

    private var tiles: List<Tile> = emptyList()
    private var note = ""
    private var shownAtMs = 0L
    private var replaceAtMs = 0L

    // Files
    private val folders = ArrayList<FileItem>()
    private var files: List<FileItem> = emptyList()
    private var filesNote = ""
    private var filesAsk = 0

    // A pinch on the wall
    private var pressedTile = -1
    private var pressedOn: Tile? = null
    private var pressDone = false
    private var holder: com.deskvr.core.hand.Hand? = null

    init {
        data.onChange = { if (state.open) rebuild(reset = false) }
    }

    // ------------------------------------------------------------------ opening and closing

    fun toggle(nowMs: Long) = if (state.open) close() else open(HomeTab.FAVORITES, nowMs)

    fun open(tab: HomeTab, nowMs: Long) {
        val was = state.open
        state.open(tab)
        place()
        shownAtMs = nowMs
        bar.visible = true
        data.pollSoon(); data.poll(nowMs, media = true); data.refresh()
        choose(tab)
        if (!was) { feedback.menuOpened(); act.homeOpened(); Log.i(TAG, "Home: open at ${tab.label}") }
    }

    fun close() {
        if (!state.open) return
        commitText(false)
        state.close(); roomBehind = false
        bar.visible = false; panel.visible = false
        wall.release(); pressedTile = -1; holder = null
        act.homeClosed()
        feedback.panelClosed()
        Log.i(TAG, "Home: closed")
    }

    /** Stands Home around where you are and face now. */
    private fun place() {
        val o = act.headPos(); val yaw = act.headYaw()
        wall.place(o, yaw)
        bar.placement = com.deskvr.ui.glass.PanelPlacement(yaw, rad(-21.5f), 1.1f, rad(14f), o)
        panel.placement = com.deskvr.ui.glass.PanelPlacement(yaw, rad(3f), 1.25f, 0f, o)
    }
    private fun rad(deg: Float) = Math.toRadians(deg.toDouble()).toFloat()

    /** After a recenter, once the view has turned: Home comes back in front of you. */
    fun recentered(nowMs: Long) { if (state.open) replaceAtMs = nowMs + 150L }

    private fun choose(tab: HomeTab) {
        commitText(false)
        state.choose(tab)
        if (tab == HomeTab.FILES) loadFolder(folders.lastOrNull())
        rebuild(reset = true)
    }

    // ------------------------------------------------------------------ what is on the wall

    private fun usable(a: LibraryApp) = (a.origin != AppOrigin.PC && a.id != AppLibrary.PC_SCREENS.id) || data.pcOnline

    /** [reset]: something else is shown, from its start. [enter]: the tiles float in (not while typing: they would flicker at every letter). */
    private fun rebuild(reset: Boolean, enter: Boolean = reset) {
        val s = act.settings
        val apps = state.tab.showsApps || state.searching
        tiles = when {
            apps -> state.apps(data.apps, s.favorites).map { Tile.App(it, usable(it)) }
            state.tab == HomeTab.OPEN -> act.openScreens().map { Tile.Card(it) }
            state.tab == HomeTab.FILES -> files.map { Tile.Item(it) }
            else -> emptyList()
        }
        wall.show(tiles.size, if (apps) WallSpec.ICONS else if (state.tab == HomeTab.OPEN) WallSpec.CARDS else WallSpec.FILES, reset)
        if (enter) shownAtMs = android.os.SystemClock.uptimeMillis()
        note = when {
            tiles.isNotEmpty() || state.tab == HomeTab.SETTINGS -> ""
            state.searching -> "Nothing called \"${state.query}\""
            state.tab == HomeTab.FAVORITES -> "No favorites yet. Pinch the star below, then the apps you want here."
            state.tab == HomeTab.OPEN -> "Nothing is open. Pinch an app to open it."
            state.tab == HomeTab.FILES -> filesNote
            state.tab == HomeTab.PC -> if (data.pcControlOff) "On the PC, tick \"Allow mouse and keyboard control\" in the DeskVR window." else "Start DeskVR on your PC to see its programs."
            else -> "Loading…"
        }
        panel.visible = state.open && state.tab == HomeTab.SETTINGS && !state.searching
    }

    private fun loadFolder(folder: FileItem?) {
        val ask = ++filesAsk
        files = emptyList(); filesNote = "Loading…"
        data.files(folder) { list, why ->
            if (ask != filesAsk) return@files // another folder was opened meanwhile
            val first = files.isEmpty()
            files = list; filesNote = why
            if (state.open && state.tab == HomeTab.FILES) rebuild(reset = first)
        }
    }

    // ------------------------------------------------------------------ every frame

    fun step(nowMs: Long, dt: Float, waitingForPc: Boolean) {
        val s = act.settings
        fade.set(if (state.open) 1f else 0f)
        fade.step(dt * 1000f, s.reduceMotion)
        if (state.open || waitingForPc) data.poll(nowMs, media = state.open)
        pictures.step()
        if (!state.open) return
        if (replaceAtMs != 0L && nowMs >= replaceAtMs) { replaceAtMs = 0L; place() }
        if (showsCards && tiles.map { (it as? Tile.Card)?.screen } != act.openScreens()) rebuild(reset = false)
        // A pinch held in place opens its tile without waiting for the fingers to part.
        if (pressedTile >= 0 && !pressDone && wall.heldLongEnough(nowMs)) { pressDone = true; openPressed(pressedTile, nowMs) }
        wall.step(dt, s.reduceMotion)
        bar.at = if (wall.maxScroll > 0f) (wall.scroll / wall.maxScroll).coerceIn(0f, 1f) else 0f
        bar.shown = if (wall.columns > 0) (wall.spec.viewCols / wall.columns.toFloat()).coerceIn(0.12f, 1f) else 1f
        bar.canPage = wall.maxScroll > 0f && !panel.visible
        bar.folder = folders.lastOrNull()
        bar.playing = data.playing
        bar.hint = when {
            state.editing -> "Pinch apps to add them to Favorites or take them out"
            state.searching -> ""
            state.tab == HomeTab.FILES -> if (folders.isEmpty()) "Phone and PC" else folders.joinToString("  ›  ") { it.name }
            state.tab == HomeTab.OPEN -> "Pinch a screen to go to it, or its X to close it"
            data.pcControlOff && state.tab == HomeTab.PC -> "On the PC, tick \"Allow mouse and keyboard control\""
            else -> ""
        }
        panel.settings = s
    }

    /** What is being typed into Home, shown in the keyboard's bar; null = typing isn't for Home. */
    val typingText: String? get() = when {
        !state.open -> null
        panel.editing != null -> panel.buffer
        state.searching -> state.query
        else -> null
    }

    // ------------------------------------------------------------------ hands

    /** The tile or the wall under [ray]; the bar and the settings panel are ordinary panels. */
    fun hit(ray: Ray): Pair<Target, Float>? {
        if (!state.open || panel.visible) return null
        val h = wall.hit(ray)
        if (h != null) {
            val (i, t) = h
            val r = wall.tileRect(i)
            val at = if (tiles.getOrNull(i) is Tile.Card) r.intersect(ray, r.halfWidth) else null
            val close = at != null && at.localX > r.halfWidth - CLOSE_ZONE_M && at.localY > r.halfHeight - CLOSE_ZONE_M
            return Target.HomeTile(i, close) to t
        }
        return if (wall.onWall(ray)) Target.HomeWall to HomeWall.RADIUS_M else null
    }

    fun centerOf(t: Target): Vec3? = (t as? Target.HomeTile)?.let { if (it.index < tiles.size) wall.tileRect(it.index).center else null }

    fun press(hand: com.deskvr.core.hand.Hand, t: Target, ray: Ray, nowMs: Long) {
        val i = (t as? Target.HomeTile)?.index ?: -1
        if (t is Target.HomeTile && t.close) { closeCard(i); return }
        if (wall.held) return // the other hand already holds the wall
        holder = hand; pressedTile = i; pressedOn = tiles.getOrNull(i); pressDone = false
        wall.press(ray, nowMs)
        feedback.touch()
    }

    fun drag(hand: com.deskvr.core.hand.Hand, ray: Ray, nowMs: Long) { if (hand == holder) wall.drag(ray, nowMs) }

    /** The pinch ended. [lost]: the hand vanished, so nothing opens. */
    fun release(hand: com.deskvr.core.hand.Hand, nowMs: Long, lost: Boolean) {
        if (hand != holder) return
        holder = null
        val i = pressedTile
        val tap = wall.release()
        pressedTile = -1
        if (tap && !lost && !pressDone && i >= 0) openPressed(i, nowMs)
    }

    /** "Select" and "Jarvis, click" on a tile. */
    fun activate(t: Target.HomeTile, nowMs: Long) { if (t.close) closeCard(t.index) else openTile(t.index, nowMs) }

    private fun closeCard(i: Int) {
        val c = tiles.getOrNull(i) as? Tile.Card ?: return
        feedback.click()
        act.closeScreen(c.screen)
        rebuild(reset = false)
    }

    /** Only what was under the finger: the list may have been refreshed since. */
    private fun openPressed(i: Int, nowMs: Long) { if (tiles.getOrNull(i) == pressedOn) openTile(i, nowMs) }

    private fun openTile(i: Int, nowMs: Long) {
        val t = tiles.getOrNull(i) ?: return
        feedback.click()
        when (t) {
            is Tile.App -> {
                if (state.editing) {
                    act.changeSettings(act.settings.copy(favorites = AppLibrary.toggled(act.settings.favorites, t.app.id)), SettingsSection.SCREENS, done = true)
                    rebuild(reset = false)
                    return
                }
                Log.i(TAG, "Home: open ${t.app.id}")
                if (!t.on) {
                    act.message(if (data.pcControlOff) "On the PC, tick \"Allow mouse and keyboard control\" in the DeskVR window first."
                        else "${t.app.label} is on your PC, and the PC isn't answering. Start DeskVR there and plug the cable in.", "pc")
                    data.pollSoon()
                    return
                }
                close()
                act.openApp(t.app, nowMs)
            }
            is Tile.Card -> { close(); act.showScreen(t.screen) }
            is Tile.Item -> {
                val f = t.file
                when {
                    f.path == HomeData.FILES_APP -> data.phoneFilesApp()?.let { close(); act.openPhoneApp(it, nowMs) }
                        ?: act.message("This phone has no Files app DeskVR knows.", "alert")
                    f.kind == FileKind.FOLDER -> { folders += f; loadFolder(f); rebuild(reset = true) }
                    f.onPc -> { close(); act.openPcFile(f, nowMs) }
                    else -> { val all = files; close(); act.openMedia(f, all, nowMs) }
                }
            }
        }
    }

    fun onBar(id: String, nowMs: Long) {
        when {
            id.startsWith("tab.") -> HomeTab.entries.firstOrNull { it.name == id.removePrefix("tab.") }?.let { t ->
                if (t == HomeTab.FILES && state.tab == t) folders.clear() // pressed again: back to the start
                act.showKeyboard(false)
                choose(t)
            }
            id == "search" -> { state.startSearch(); rebuild(reset = true); act.showKeyboard(true) }
            id == "search.clear" -> { state.clearSearch(); act.showKeyboard(false); rebuild(reset = true) }
            id == "edit" -> { state.toggleEditing(); rebuild(reset = !state.editing) }
            id == "files.back" -> { folders.removeLastOrNull(); loadFolder(folders.lastOrNull()); rebuild(reset = true) }
            id == "prev" -> wall.page(-1)
            id == "next" -> wall.page(1)
            id.startsWith("media.") -> data.media(id.removePrefix("media."))
        }
    }

    // ------------------------------------------------------------------ settings

    private fun item(id: String): Pair<Int, SettingItem>? =
        id.removePrefix("set.").substringBefore('.').toIntOrNull()?.let { i -> SettingsCatalog.ITEMS.getOrNull(i)?.let { i to it } }

    fun onPanel(id: String, nowMs: Long) {
        when {
            id.startsWith("sec.") -> { commitText(false); SettingsSection.entries.getOrNull(id.removePrefix("sec.").toIntOrNull() ?: -1)?.let { panel.section = it } }
            id == "page.prev" -> panel.page--
            id == "page.next" -> panel.page++
            id.startsWith("act.") -> { commitText(false); act.settingsAction(id.removePrefix("act."), nowMs) }
            id.startsWith("set.") -> {
                val (i, it) = item(id) ?: return
                val s = act.settings
                when (it) {
                    is SettingItem.Switch -> act.changeSettings(it.set(s, !it.get(s)), it.section, done = true)
                    is SettingItem.Choice -> {
                        val n = it.options.size
                        val step = if (id.endsWith(".prev")) n - 1 else 1
                        act.changeSettings(it.set(s, (it.get(s).coerceAtLeast(0) + step) % n), it.section, done = true)
                    }
                    is SettingItem.Text -> { commitText(false); panel.editing = i; panel.buffer = it.get(s); act.showKeyboard(true) }
                    is SettingItem.Slider -> Unit
                }
            }
        }
    }

    private var slid: Pair<String, Float>? = null

    /** A slider moves under the pinch; [done]: let go, so it is kept (at the last place seen, not where the opening hand drifts). */
    fun onSlider(id: String, value: Float, done: Boolean) {
        val (i, it) = item(id) ?: return
        if (it !is SettingItem.Slider) return
        val v = if (done) slid?.takeIf { s -> s.first == id }?.second ?: value else value
        slid = if (done) null else id to v
        val next = it.set(act.settings, v)
        if (it.onRelease && !done) { panel.preview = i to next; return }
        panel.preview = null
        act.changeSettings(next, it.section, done)
    }

    private fun commitText(keep: Boolean) {
        val i = panel.editing ?: return
        val text = panel.buffer
        panel.editing = null; panel.buffer = ""
        val it = SettingsCatalog.ITEMS[i] as? SettingItem.Text ?: return
        if (keep) act.changeSettings(it.set(act.settings, text), it.section, done = true)
        act.showKeyboard(false)
    }

    // ------------------------------------------------------------------ typing

    /** Text for Home (typing on any keyboard while Home is open searches). */
    fun type(text: String) {
        if (panel.editing != null) { panel.buffer = (panel.buffer + text.filter { !it.isISOControl() }).take(200); return }
        if (!state.searching) state.startSearch()
        state.type(text)
        rebuild(reset = true, enter = false)
    }

    fun key(event: KeyEvent, nowMs: Long) {
        if (event.action != KeyEvent.ACTION_DOWN) return
        when (event.keyCode) {
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> when {
                panel.editing != null -> commitText(true)
                state.query.isNotEmpty() && tiles.isNotEmpty() -> openTile(0, nowMs)
            }
            KeyEvent.KEYCODE_DEL -> if (panel.editing != null) panel.buffer = panel.buffer.dropLast(1)
                else if (state.query.isNotEmpty()) { state.backspace(); rebuild(reset = true, enter = false) }
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BACK -> when {
                panel.editing != null -> commitText(false)
                state.searching -> onBar("search.clear", nowMs)
                else -> close()
            }
            else -> { val c = event.unicodeChar; if (c != 0 && !event.isCtrlPressed && !event.isAltPressed) type(String(Character.toChars(c))) }
        }
    }

    /** The floating keyboard was put away: what was typed stays searched, a setting is kept. */
    fun keyboardClosed() { if (panel.editing != null) commitText(true); if (state.typing) { state.stopTyping(); rebuild(reset = false) } }

    // ------------------------------------------------------------------ drawing

    private class Pic(val rect: WorldRect, val texture: Int, val alpha: Float, val off: Boolean, val vFlip: Boolean, val serial: Long, val corner: Float)
    private val pics = ArrayList<Pic>()
    private val over = ArrayList<() -> Unit>()

    /** Plates, shadows and names (behind the pictures). [hovered]: tiles under a fingertip. */
    fun composeUnder(ctx: UiCtx, hovered: Set<Target.HomeTile>, backdrop: Float) {
        this.backdrop = backdrop
        pics.clear(); over.clear()
        val o = fade.value
        if (o <= 0.01f) return
        val b = ctx.batch
        header(ctx, o)
        if (note.isNotEmpty() && state.open) {
            val q = com.deskvr.core.math.Quat.fromYaw(wall.yaw)
            val f = Frame(wall.origin + q.rotate(Vec3(0f, 0.05f, -HomeWall.RADIUS_M)), q.rotate(Vec3.RIGHT), Vec3.UP, 900f, 80f, HomeWall.RADIUS_M * 0.001f, 1f, o)
            val w = minOf(b.measure(note, TextStyle.HEADLINE) + 56f, 900f)
            b.roundRect(f, 450f - w / 2f, 8f, w, 64f, 32f, ctx.panelTint, ctx.panelStroke, ctx.panelStrokeW, glass = true)
            b.text(f, note, 450f, 40f, TextStyle.HEADLINE, GlassTokens.Color.textPrimary, Align.CENTER, maxW = w - 40f)
        }
        if (panel.visible) return
        val favorites = act.settings.favorites.toSet()
        for (i in wall.visible()) {
            val t = tiles.getOrNull(i) ?: continue
            // Tiles come in one after the other, from the middle outward.
            val col = i / wall.spec.rows - wall.scroll - (minOf(wall.columns, wall.spec.viewCols) - 1) / 2f
            val wait = kotlin.math.abs(col) * 28f + (i % wall.spec.rows) * 18f
            val inK = if (ctx.reduceMotion) 1f else CubicBezier.STANDARD.ease(((ctx.nowMs - shownAtMs - wait) / 240f).coerceIn(0f, 1f))
            val a = wall.tileAlpha(i) * o * inK
            if (a <= 0.01f) continue
            val hoverT = hovered.firstOrNull { it.index == i }
            val hov = ctx.anim.hover("home.$i", hoverT != null, ctx.nowMs)
            val pressed = pressedTile == i && wall.held
            val r0 = wall.tileRect(i)
            val k = (if (ctx.reduceMotion) 1f else (0.8f + 0.2f * inK)) * (1f + (if (t is Tile.Card) 0.05f else 0.12f) * hov) * (if (pressed) 0.95f else 1f)
            val lift = 0.04f * hov
            val r = r0.copy(center = r0.center + r0.normal * lift, halfWidth = r0.halfWidth * k, halfHeight = r0.halfHeight * k)
            val m = 0.001f * (r0.center - wall.origin).length()
            val f0 = Frame.around(r.center, r.right, r.up, r.halfWidth, r.halfHeight, m)
            val f = f0.withAlpha(a)
            draw(ctx, t, i, f, r, a, hov, hoverT?.close == true, favorites)
        }
    }

    /** How much of Home's own background shows, 0..1. */
    private var backdrop = 0f
    private var time = ""
    private var day = ""
    private var clockMs = 0L

    /** The time and the day over the wall, the way a phone's home screen greets you. */
    private fun header(ctx: UiCtx, alpha: Float) {
        if (time.isEmpty() || ctx.nowMs - clockMs > 1000L) {
            clockMs = ctx.nowMs
            val now = java.util.Date()
            time = android.text.format.DateFormat.getTimeFormat(context).format(now)
            day = android.text.format.DateFormat.format("EEEE, MMMM d", now).toString()
        }
        val pc = if (!data.pcPaired) "" else if (data.pcOnline) "PC connected" else "PC not connected"
        val q = com.deskvr.core.math.Quat.fromYaw(wall.yaw)
        val dir = q.rotate(Vec3(0f, kotlin.math.sin(rad(HEADER_PITCH_DEG)), -kotlin.math.cos(rad(HEADER_PITCH_DEG))))
        val f = Frame(wall.origin + dir * HomeWall.RADIUS_M, q.rotate(Vec3.RIGHT), Vec3.UP, 700f, 76f, HomeWall.RADIUS_M * 0.001f, 1f, alpha)
        val b = ctx.batch
        val sub = if (pc.isEmpty()) day else "$day   ·   $pc"
        val tw = b.measure(time, TextStyle.DISPLAY, 1.15f); val sw = b.measure(sub, TextStyle.LABEL)
        val w = tw + sw + 72f
        val x = (700f - w) / 2f
        b.roundRect(f, x, 8f, w, 60f, 30f, ctx.panelTint, 0x40FFFFFFL, 1f, glass = true, strokeBottom = 0x0CFFFFFFL)
        b.text(f, time, x + 26f, 38f, TextStyle.DISPLAY, GlassTokens.Color.textPrimary, z = 0.4f, sizeMul = 1.15f)
        b.text(f, sub, x + 26f + tw + 20f, 39f, TextStyle.LABEL, ctx.textSecondary, z = 0.4f)
    }

    private fun draw(ctx: UiCtx, t: Tile, i: Int, f: Frame, r: WorldRect, a: Float, hov: Float, onClose: Boolean, favorites: Set<String>) {
        val b = ctx.batch
        val w = f.widthDp; val h = f.heightDp
        val colW = Math.toRadians(wall.spec.colDeg.toDouble()).toFloat() * 1000f
        val on = (t as? Tile.App)?.on != false
        val text = if (on) GlassTokens.Color.textPrimary else GlassTokens.Color.textDisabled
        var key: String; val glyph: String; val label: String; val plate: Pair<Long, Long>; var second = ""
        when (t) {
            is Tile.App -> {
                label = t.app.label; glyph = t.app.icon
                key = when (t.app.origin) {
                    AppOrigin.PHONE -> "app:${t.app.target}"
                    AppOrigin.PC -> t.app.id
                    AppOrigin.WEB -> { second = "web:${t.app.target}"; if (t.app.phonePackage.isNotEmpty()) "pkg:${t.app.phonePackage}" else second }
                    AppOrigin.DESKVR -> ""
                }
                plate = AppLibrary.plate(t.app)
            }
            is Tile.Item -> {
                label = t.file.name; glyph = t.file.look().icon; plate = AppLibrary.shade(t.file.look().color)
                key = when (t.file.kind) {
                    FileKind.PHOTO, FileKind.VIDEO, FileKind.MUSIC -> if (t.file.onPc) (if (t.file.kind == FileKind.MUSIC) "" else "pcfile:${t.file.path}") else "media:${t.file.path}"
                    else -> ""
                }
            }
            is Tile.Card -> { label = act.titleOf(t.screen) + if (t.screen.state.minimized) " (minimized)" else ""; glyph = "window"; key = ""; plate = PLATE to PLATE }
        }
        val card = (t as? Tile.Card)?.screen
        // Apps and folders are circles; photos, videos and screens keep corners, so their picture isn't cut.
        val round = t is Tile.App || (t is Tile.Item && key.isEmpty())
        val radius = if (round) w * PictureCache.ICON_CORNER else 14f
        // Under a fingertip a tile comes forward: a bright rim, and its shadow falls further and softer.
        if (hov > 0.01f) b.glow(f, 0f, 0f, w, h, radius, 30f, GlassTokens.Color.accent, hov * 0.55f)
        b.shadow(f, 2f, 2f, w - 4f, h - 4f, radius, 14f + 14f * hov, 9f + 9f * hov, 0.62f)
        // A website shows its installed app's icon, else the site's own.
        if (second.isNotEmpty() && key != second && pictures.missing(key)) key = second
        val tex = card?.content?.texture ?: if (key.isEmpty()) 0 else pictures.get(key)
        // An icon fills its tile; pictures, glyphs and letters sit on a plate lit from above.
        if (tex == 0 || t !is Tile.App) b.roundRect(f, 0f, 0f, w, h, radius, if (on) plate.first else OFF_PLATE, 0x40FFFFFFL, 1.2f,
            fillBottom = if (on) plate.second else OFF_PLATE, strokeBottom = 0x14FFFFFFL)
        else over += { b.roundRect(f, 0f, 0f, w, h, radius, 0x00FFFFFFL, 0x40FFFFFFL, 1.2f, z = 2f, strokeBottom = 0x0FFFFFFFL) }
        if (tex == 0) {
            if (glyph.isNotEmpty()) b.icon(f, glyph, w / 2f, h / 2f, w.coerceAtMost(h) * 0.46f, text, z = 0.6f)
            else b.text(f, AppLibrary.letter(label), w / 2f, h / 2f, TextStyle.DISPLAY, text, Align.CENTER, z = 0.6f, sizeMul = 1.7f)
        } else if (card != null) {
            val (sx, sy) = ContentFit.scale(w / h, card.content.contentAspect ?: card.state.size.aspect)
            pics += Pic(r.copy(center = r.center + r.normal * 0.0015f, halfWidth = r.halfWidth * sx * 0.975f, halfHeight = r.halfHeight * sy * 0.96f), tex, a, false,
                card.content.topRowFirst, card.content.frameSerial, 0.04f)
        } else {
            val inset = if (t is Tile.App) 1f else 0.95f
            pics += Pic(r.copy(center = r.center + r.normal * 0.0015f, halfWidth = r.halfWidth * inset, halfHeight = r.halfHeight * inset), tex, a, !on, true, 0L, 0f)
        }
        val under = when (t) {
            is Tile.App -> if (state.searching || state.tab == HomeTab.ALL || state.tab == HomeTab.FAVORITES) t.app.origin.label.takeIf { t.app.origin != AppOrigin.DESKVR } else null
            is Tile.Item -> t.file.detail.ifEmpty { null }
            is Tile.Card -> null
        }
        // Over your real room the name needs a dark strip (a wall may be white); over Home's own background it doesn't.
        val nameW = minOf(maxOf(b.measure(label, TextStyle.LABEL), under?.let { b.measure(it, TextStyle.CAPTION) } ?: 0f), colW - 26f)
        val stripW = nameW + 22f
        if (backdrop < 0.99f) b.roundRect(f, (w - stripW) / 2f, h + 7f, stripW, if (under != null) 48f else 28f, 13f, (0xB3 * (1f - backdrop)).toLong() shl 24 or 0x101419L)
        b.text(f, label, w / 2f, h + 21f, TextStyle.LABEL, text, Align.CENTER, maxW = nameW + 2f, z = 0.4f)
        if (under != null) b.text(f, under, w / 2f, h + 42f, TextStyle.CAPTION, if (on) 0xFFE6ECF5L else text, Align.CENTER, maxW = nameW + 2f, z = 0.4f)
        // On top of the pictures.
        if (card != null) over += {
            b.circle(f, w - 16f, 16f, if (onClose) 21f else 18f, if (onClose) GlassTokens.Color.dangerFill else 0xE6202530L, z = 4f)
            b.icon(f, "close", w - 16f, 16f, 18f, 0xFFFFFFFFL, z = 5f)
        }
        if (t is Tile.App && state.editing) over += {
            val fav = t.app.id in favorites
            b.circle(f, w - 17f, 17f, 17f, if (fav) GlassTokens.Color.accentStrong else 0xE6202530L, z = 4f)
            b.icon(f, if (fav) "check" else "favorite", w - 17f, 17f, 18f, 0xFFFFFFFFL, z = 5f)
        }
        if (t is Tile.Item && t.file.kind == FileKind.VIDEO && tex != 0) over += {
            b.circle(f, w / 2f, h / 2f, 22f, 0xB3000000L, z = 4f)
            b.icon(f, "play", w / 2f, h / 2f, 24f, 0xFFFFFFFFL, z = 5f)
        }
    }

    /** Badges and close buttons (in front of the pictures). */
    fun composeOver() { for (d in over) d(); over.clear() }

    /** The icons and pictures themselves, between the two layers. Call with depth writing off. */
    fun drawPictures(draw: Draw) {
        for (p in pics) draw.texturedRect(p.rect, p.texture, alpha = p.alpha, tint = if (p.off) OFF_TINT else null, cornerRadius = p.corner, vFlip = p.vFlip)
    }

    /** Everything [drawPictures] depends on, for the "did anything change" check. */
    fun sign(sig: FrameSignature, content: FrameSignature) {
        for (p in pics) {
            sig.add(p.rect.center).add(p.rect.halfWidth).add(p.rect.halfHeight).add(p.alpha).add(p.off)
            content.add(p.texture).add(p.serial)
        }
    }

    fun onContextLost() { pictures.onContextLost(); pics.clear() }
    fun release() { pictures.release(); data.release() }

    companion object {
        private const val TAG = "DeskVR-Home"
        private const val PLATE = 0xFF272E3BL
        private const val OFF_PLATE = 0xFF1E222AL
        /** The corner of an open screen's card that closes it, metres from the corner (easy to hit at 1.3 m). */
        private const val CLOSE_ZONE_M = 0.055f
        private const val HEADER_PITCH_DEG = 24.2f
        private val OFF_TINT = floatArrayOf(0.45f, 0.45f, 0.5f, 0.55f)
    }
}
