package com.deskvr.ui.glass

import com.deskvr.core.input.Key
import com.deskvr.core.input.KeyType
import com.deskvr.core.input.KeyboardLayout
import com.deskvr.core.input.KeyboardState
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.SnapLayout
import com.deskvr.core.screens.Scenes
import com.deskvr.core.ui.AnimValue
import com.deskvr.core.ui.DockLayout
import com.deskvr.core.ui.DockSlot
import com.deskvr.core.ui.GlassTokens
import com.deskvr.core.ui.LazyFollow
import com.deskvr.core.ui.Rect2
import com.deskvr.core.ui.TooltipPlacement
import com.deskvr.core.ui.UiMetrics
import java.util.Locale

private val C = GlassTokens.Color
private val S = GlassTokens.Space

/** What the dock and quick settings show; filled in by the scene each frame. */
class SystemStatus {
    var clock = "--:--"
    var batteryPct = -1
    var charging = false
    var pcConnected = false
    var pcConfigured = false
    var keyboardConnected = false
    var thermalText = "Phone temperature normal"
    var thermalWarn = false
}

// =====================================================================================================
// Dock
// =====================================================================================================

/** The floating pill dock: home, apps, tools and a quick-settings pill with clock and battery. */
class Dock(private val status: SystemStatus) : GlassPanel(800f, 76f) {
    var running: Set<String> = emptySet()
    var passthroughOn = true
    var keyboardOpen = false
    var layoutsOpen = false
    var environmentsOpen = false
    /** Some screens are pinned to spots in the room: the "Pin to room" button shows on. */
    var roomPinsOn = false
    var quickSettingsOpen = false
    /** A first-person recording is running: the Record button shows Stop, highlighted. */
    var recording = false
    /** Home, the wall of apps, is open. */
    var homeOpen = false
    /** Cinema mode is on (one huge screen). */
    var cinemaOn = false
    /** The tabletop model of your setup is open. */
    var tabletopOpen = false
    /** The floating third-person camera is in the room (true) and recording (cameraRecording). */
    var cameraPlaced = false
    var cameraRecording = false
    /** Wispr Flow is dictating on the PC (the Dictate button shows on). */
    var dictating = false

    private fun slots(ctx: UiCtx): List<DockSlot> {
        val sw = statusWidth(ctx)
        return listOf(
            DockSlot.Button("home", if (homeOpen) "Close Home" else "Home", "home"),
            DockSlot.Button("app.BROWSER", "Browser", "browser"),
            DockSlot.Button("app.CLAUDE", "Claude", "assistant"),
            DockSlot.Button("app.YOUTUBE", "YouTube", "video"),
            DockSlot.Button("app.PC_MONITOR", "PC Screen", "pc"),
            DockSlot.Button("app.JARVIS", "Jarvis", "mic"),
            DockSlot.Divider("d1"),
            DockSlot.Button("layouts", "Layouts and scenes", "layouts", tool = true),
            DockSlot.Button("keyboard", "Keyboard", "keyboard", tool = true),
            DockSlot.Button("dictate", if (dictating) "Stop dictating" else "Dictate (Wispr Flow)", "mic", tool = true),
            DockSlot.Button("passthrough", if (passthroughOn) "Passthrough on" else "Passthrough off", if (passthroughOn) "passthrough" else "passthroughOff", tool = true),
            DockSlot.Button("environment", "Environment", "environment", tool = true),
            DockSlot.Button("roompins", if (roomPinsOn) "Screens pinned to room: on" else "Pin screens to room: off", if (roomPinsOn) "pin" else "pinOff", tool = true),
            DockSlot.Button("recenter", "Recenter", "recenter", tool = true),
            DockSlot.Button("record", if (recording) "Stop recording" else "Record what you see", if (recording) "stop" else "record", tool = true),
            DockSlot.Button("cinema", if (cinemaOn) "Leave cinema mode" else "Cinema mode", "film", tool = true),
            DockSlot.Button("tabletop", if (tabletopOpen) "Close tabletop" else "Tabletop: move screens on a model", "tabletop", tool = true),
            DockSlot.Button("camera", if (cameraRecording) "Camera recording: stop" else if (cameraPlaced) "Camera: remove" else "Third-person camera", "camera3p", tool = true),
            DockSlot.Divider("d2"),
            DockSlot.Status("status", sw),
        )
    }

    private fun batteryText() = if (status.batteryPct >= 0) "${status.batteryPct}%" else ""
    private fun batteryIcon() = when {
        status.charging -> "batteryCharging"; status.batteryPct in 0..20 -> "batteryLow"; status.batteryPct >= 80 -> "batteryFull"; else -> "batteryMedium"
    }

    private fun statusWidth(ctx: UiCtx): Float {
        val b = ctx.batch
        return 24f + b.measure(status.clock, TextStyle.LABEL) + 12f + 20f + 8f + 20f + 6f + b.measure(batteryText(), TextStyle.LABEL) + 20f
    }

    override fun content(ctx: UiCtx, f: Frame) {
        val g = DockLayout.layout(slots(ctx), ctx.uiScale)
        widthDp = g.width; heightDp = g.height
        val ox = widthDp / 2f; val oy = heightDp / 2f
        glassBackground(ctx, f, radius = GlassTokens.Radius.pill)
        var tooltip: Pair<String, Rect2>? = null
        for ((slot, r0) in g.slots) {
            val r = Rect2(r0.x + ox, r0.y + oy, r0.w, r0.h)
            when (slot) {
                is DockSlot.Divider -> ctx.batch.roundRect(f, r.cx - 0.5f, r.y, 1f, r.h, 0.5f, 0x2EFFFFFFL)
                is DockSlot.Button -> {
                    button(slot.id, r, slot.label)
                    val st = Controls.state(ctx, this, slot.id)
                    val selected = when (slot.id) {
                        "passthrough" -> passthroughOn; "keyboard" -> keyboardOpen; "layouts" -> layoutsOpen; "record" -> recording; "environment" -> environmentsOpen; "roompins" -> roomPinsOn
                        "home" -> homeOpen; "cinema" -> cinemaOn; "tabletop" -> tabletopOpen; "camera" -> cameraPlaced; "dictate" -> dictating; else -> false
                    }
                    Controls.button(ctx, f, r, st, if (selected) ControlStyle.SELECTED else ControlStyle.GHOST, icon = slot.icon, iconSize = GlassTokens.Size.dockGlyph)
                    if (slot.id.removePrefix("app.") in running) ctx.batch.circle(f, r.cx, r.bottom + 5f, GlassTokens.Size.dockDot / 2f, C.textPrimary)
                    if (ctx.anim.hoveredFor(slot.id, ctx.nowMs) > GlassTokens.Motion.tooltipDelayMs) tooltip = slot.label to r
                }
                is DockSlot.Status -> {
                    button("status", r, "Quick settings")
                    val st = Controls.state(ctx, this, "status")
                    val style = if (quickSettingsOpen) ControlStyle.SELECTED else ControlStyle.DEFAULT
                    Controls.button(ctx, f, r, st, style)
                    val fg = if (quickSettingsOpen) C.onSelected else C.textPrimary
                    var x = r.x + 20f
                    x += ctx.batch.text(f, status.clock, x, r.cy, TextStyle.LABEL, fg, z = 1f) + 12f
                    ctx.batch.icon(f, if (status.pcConnected) "pcLink" else if (status.pcConfigured) "wifiOff" else "wifi", x + 10f, r.cy, 20f,
                        if (status.pcConnected && !quickSettingsOpen) C.success else fg, z = 1f); x += 28f
                    ctx.batch.icon(f, batteryIcon(), x + 10f, r.cy, 20f, if (status.batteryPct in 0..15 && !quickSettingsOpen) C.warning else fg, z = 1f); x += 26f
                    ctx.batch.text(f, batteryText(), x, r.cy, TextStyle.LABEL, fg, z = 1f)
                }
            }
        }
        tooltip?.let { (label, r) ->
            val tw = ctx.batch.measure(label, TextStyle.CAPTION) + 24f
            val t = TooltipPlacement.place(r, tw, 34f, 0f, widthDp, gap = 16f)
            ctx.batch.shadow(f, t.x, t.y, t.w, t.h, 17f, 8f, 3f, 0.35f, z = 2f)
            ctx.batch.roundRect(f, t.x, t.y, t.w, t.h, 17f, C.toastBackdrop, ctx.panelStroke, 1f, z = 2f)
            ctx.batch.text(f, label, t.cx, t.cy, TextStyle.CAPTION, C.textPrimary, Align.CENTER, z = 2.2f)
        }
    }
}

// =====================================================================================================
// Quick settings
// =====================================================================================================

class QuickSettingsPanel(private val status: SystemStatus) : GlassPanel(760f, 400f) {
    var passthroughOn = true
    var lowPower = false
    var refreshHz = 120
    /** The straight-line grid is showing (Lens check). */
    var lensCheck = false
    val values = HashMap<String, Float>()

    private data class SliderDef(val id: String, val label: String, val icon: String, val min: Float, val max: Float, val fmt: (Float) -> String)
    private val defs = listOf(
        SliderDef("volume", "Volume", "volume", 0f, 1f) { "${(it * 100).toInt()}%" },
        SliderDef("opacity", "Passthrough", "brightness", 0f, 1f) { "${(it * 100).toInt()}%" },
        SliderDef("ipd", "Eye distance", "ipd", 55f, 75f) { String.format(Locale.US, "%.1f mm", it) },
        // One control for the lens correction (DECISIONS 141): k2 follows k1 at the preset's ratio.
        // View width = the field of view the eyes are drawn with; it must match the goggles' lenses or the world
        // slides and stretches as the head turns (DECISIONS 142).
        SliderDef("fov", "View width", "lens", 60f, 120f) { "${it.toInt()}°" },
        SliderDef("lens", "Lens shape", "lens", com.deskvr.core.render.LensCheck.MIN, com.deskvr.core.render.LensCheck.MAX) { String.format(Locale.US, "%.2f", it) },
        SliderDef("renderScale", "Sharpness", "renderScale", 0.6f, 2.0f) { "${(it * 100).toInt()}%" },
    )

    fun set(id: String, v: Float) { values[id] = v }
    fun sliderRange(id: String) = defs.firstOrNull { it.id == id }?.let { it.min..it.max }

    override fun content(ctx: UiCtx, f: Frame) {
        val pad = S.lg
        glassBackground(ctx, f)
        val b = ctx.batch
        b.text(f, "Quick settings", pad, pad + 15f, TextStyle.TITLE, C.textPrimary)
        val batt = if (status.batteryPct >= 0) "  ·  ${status.batteryPct}%" else ""
        b.text(f, status.clock + batt, widthDp - pad, pad + 15f, TextStyle.LABEL, ctx.textSecondary, Align.RIGHT)

        val top = pad + 30f + S.md
        val colW = (widthDp - 2 * pad - S.lg) / 2f
        // Left column: tiles
        val tileW = (colW - S.sm) / 2f; val tileH = 68f
        fun tile(i: Int, id: String, on: Boolean, icon: String, title: String, sub: String, subColor: Long? = null) {
            val r = Rect2(pad + (i % 2) * (tileW + S.sm), top + (i / 2) * (tileH + S.sm), tileW, tileH)
            button(id, r, title)
            Controls.tile(ctx, f, r, Controls.state(ctx, this, id), on, icon, title, sub, subColor)
        }
        tile(0, "tile.passthrough", passthroughOn, if (passthroughOn) "passthrough" else "passthroughOff", "Passthrough", if (passthroughOn) "On" else "Off")
        tile(1, "tile.lowpower", lowPower, "lowPower", "Low power", if (lowPower) "On" else "Off")
        tile(2, "tile.keyboard", false, "bluetooth", "Keyboard", if (status.keyboardConnected) "Bluetooth connected" else "Not connected",
            if (status.keyboardConnected) C.success else null)
        tile(3, "tile.pc", false, "pcLink", "PC", when { status.pcConnected -> "Connected"; status.pcConfigured -> "Tap to connect"; else -> "Not set up" },
            if (status.pcConnected) C.success else null)

        var y = top + 2 * tileH + S.sm + S.md
        // thermal row
        b.icon(f, "thermometer", pad + 12f, y + 24f, 22f, if (status.thermalWarn) C.warning else ctx.textSecondary)
        b.text(f, status.thermalText, pad + 32f, y + 24f, TextStyle.BODY, if (status.thermalWarn) C.warning else C.textPrimary, maxW = colW - 32f - 190f)
        val seg = Rect2(pad + colW - 184f, y, 184f, 48f)
        val st60 = Controls.state(ctx, this, "hz60"); val st120 = Controls.state(ctx, this, "hz120")
        val rr = Controls.segmented(ctx, f, seg, listOf("60 Hz", "120 Hz"), if (refreshHz >= 90) 1 else 0, listOf(st60, st120))
        button("hz60", rr[0].inflate(4f)); button("hz120", rr[1].inflate(4f))
        y += 48f + S.md
        val bw = (colW - S.sm) / 2f
        val rs = Rect2(pad, y, bw, 52f); val re = Rect2(pad + bw + S.sm, y, bw, 52f)
        button("settings", rs, "Settings"); button("exit", re, "Exit VR")
        Controls.button(ctx, f, rs, Controls.state(ctx, this, "settings"), icon = "settings", label = "Settings")
        Controls.button(ctx, f, re, Controls.state(ctx, this, "exit"), ControlStyle.DANGER_TEXT, icon = "exit", label = "Exit VR")
        val leftBottom = y + 52f

        // Right column: sliders
        val sx = pad + colW + S.lg
        val rowH = 50f
        for ((i, d) in defs.withIndex()) {
            val r = Rect2(sx, top + i * rowH, colW, rowH)
            val v = values[d.id] ?: d.min
            val frac = (v - d.min) / (d.max - d.min)
            val track = Controls.slider(ctx, f, r, Controls.state(ctx, this, d.id), d.label, d.fmt(v), frac, labelW = 128f, valueW = 86f)
            sliderRegion(d.id, d.label, track, GlassTokens.Size.sliderHit.coerceAtMost(rowH), d.min, d.max, "%.2f")
        }
        // Lens check: straight lines fill the view while you slide Lens shape until they look straight.
        val lr = Rect2(sx, top + defs.size * rowH + S.sm, colW, 52f)
        val lensLabel = if (lensCheck) "Done checking lens" else "Lens check"
        button("lenscheck", lr, lensLabel)
        Controls.button(ctx, f, lr, Controls.state(ctx, this, "lenscheck"), if (lensCheck) ControlStyle.PRIMARY else ControlStyle.DEFAULT, icon = "lens", label = lensLabel)
        heightDp = maxOf(leftBottom, lr.y + lr.h) + pad
    }
}

// =====================================================================================================
// Layouts popover
// =====================================================================================================

class LayoutsPanel : GlassPanel(980f, 470f) {
    /** Scene names (Work, Film, Gaming, ...), one line per slot ("2 PC + 1 web · Space" or "Empty"), and the open one. */
    var names: List<String> = List(Scenes.SLOTS) { Scenes.defaultName(it) }
    var summaries: List<String> = List(Scenes.SLOTS) { "Empty" }
    var active: Int = -1

    private val items = listOf(
        Triple(SnapLayout.ROW_OF_3.name, "Row of 3", "rowOf3"),
        Triple(SnapLayout.GRID_2X2.name, "2 × 2 grid", "grid2x2"),
        Triple(SnapLayout.CENTER_PLUS_SIDES.name, "Centre + sides", "centerSides"),
        Triple(SnapLayout.DESK_GRID_2X3.name, "Desk 2 × 3", "grid2x2"),
        Triple(SnapLayout.DESK_ARC.name, "Desk arc", "rowOf3"),
        Triple("gather", "Gather", "gather"),
        Triple("test", "Test pattern", "testPattern"),
    )

    private val titleH = 34f
    private val hintH = 30f

    override fun content(ctx: UiCtx, f: Frame) {
        glassBackground(ctx, f)
        val pad = S.md
        val layoutH = 110f
        val saveH = 72f
        val sceneH = heightDp - 2 * pad - layoutH - titleH - saveH - hintH - 2 * S.xs
        // Row 1: arrange the open screens.
        val w = (widthDp - 2 * pad - (items.size - 1) * S.xs) / items.size
        items.forEachIndexed { i, (id, label, icon) ->
            tile(ctx, f, id, Rect2(pad + i * (w + S.xs), pad, w, layoutH), label, null, icon, false)
        }
        // Scenes: the whole world (screens, sizes, apps, place). Open one, or save what you see into one.
        val ty = pad + layoutH + S.xs
        ctx.batch.text(f, "Scenes", pad, ty + titleH / 2f + 4f, TextStyle.LABEL, C.textPrimary, Align.LEFT, maxW = widthDp / 2f)
        val cols = Scenes.SLOTS + 1
        val wc = (widthDp - 2 * pad - (cols - 1) * S.xs) / cols
        val sy = ty + titleH
        for (i in 0 until Scenes.SLOTS) {
            val x = pad + i * (wc + S.xs)
            val name = names.getOrElse(i) { Scenes.defaultName(i) }
            tile(ctx, f, "ws.load.$i", Rect2(x, sy, wc, sceneH), name, summaries.getOrElse(i) { "" }, "layouts", i == active)
            tile(ctx, f, "ws.save.$i", Rect2(x, sy + sceneH + S.xs, wc, saveH), "Save here", null, "save", false, small = true)
        }
        tile(ctx, f, "showall", Rect2(pad + Scenes.SLOTS * (wc + S.xs), sy, wc, sceneH + S.xs + saveH), "Show all", "Bring back minimized screens", "maximize", false)
        ctx.batch.text(f, "Swipe an open palm sideways for the next scene, or say \"Jarvis, switch to Film\"",
            widthDp / 2f, heightDp - pad - hintH / 2f + 4f, TextStyle.CAPTION, ctx.textSecondary, Align.CENTER, maxW = widthDp - 2 * pad)
    }

    private fun tile(ctx: UiCtx, f: Frame, id: String, r: Rect2, label: String, sub: String?, icon: String, selected: Boolean, small: Boolean = false) {
        button(id, r, label)
        val s = Controls.state(ctx, this, id)
        Controls.button(ctx, f, r, s, if (selected) ControlStyle.SELECTED else ControlStyle.GHOST, radius = GlassTokens.Radius.card)
        val lift = com.deskvr.core.ui.ControlVisual.of(s.hover, s.press, ctx.reduceMotion).liftMm
        val fg = if (selected) C.onSelected else C.textPrimary
        if (small) {
            ctx.batch.icon(f, icon, r.cx, r.cy - 10f, GlassTokens.Size.iconMd, fg, z = lift + 0.5f)
            ctx.batch.text(f, label, r.cx, r.cy + 20f, TextStyle.CAPTION, fg, Align.CENTER, maxW = r.w - 8f, z = lift + 0.5f)
            return
        }
        val iconY = if (sub == null) r.cy - 14f else r.cy - 30f
        ctx.batch.icon(f, icon, r.cx, iconY, GlassTokens.Size.iconLg, fg, z = lift + 0.5f)
        ctx.batch.text(f, label, r.cx, iconY + 40f, if (sub == null) TextStyle.CAPTION else TextStyle.LABEL, fg, Align.CENTER, maxW = r.w - 8f, z = lift + 0.5f)
        if (sub != null) ctx.batch.text(f, sub, r.cx, iconY + 66f, TextStyle.CAPTION, if (selected) C.onSelected else ctx.textSecondary,
            Align.CENTER, maxW = r.w - 8f, z = lift + 0.5f)
    }
}

// =====================================================================================================
// Environments popover
// =====================================================================================================

/** Pick where you are: your real room (camera) or a virtual place. Rows of five cards. */
class EnvironmentsPanel : GlassPanel(1000f, 230f) {
    /** core.env.Environment name of the chosen place. */
    var chosen: String = "ROOM"
    /** A place is being prepared (about a second the first time). */
    var preparing: String? = null
    var doubleTapOn = true
    /** "Your room, rebuilt": the glowing outline of your real room in the places. */
    var roomOutlineOn = true

    private val pad = S.md
    private val hintH = 34f
    private val cardH = 124f
    /** Cards per row: 5, so the places sit in three rows and every card stays big enough to pinch. */
    private val perRow = 5

    init {
        val rows = (com.deskvr.core.env.Environment.entries.size + perRow - 1) / perRow
        heightDp = 2 * pad + rows * cardH + (rows - 1) * S.xs + hintH
    }

    override fun content(ctx: UiCtx, f: Frame) {
        glassBackground(ctx, f)
        val items = com.deskvr.core.env.Environment.entries
        val w = (widthDp - 2 * pad - (perRow - 1) * S.xs) / perRow
        items.forEachIndexed { i, env ->
            val id = "env.${env.name}"
            val row = i / perRow
            val col = i % perRow
            // Centre a short last row.
            val inRow = minOf(perRow, items.size - row * perRow)
            val x0 = (widthDp - (inRow * w + (inRow - 1) * S.xs)) / 2f
            val r = Rect2(x0 + col * (w + S.xs), pad + row * (cardH + S.xs), w, cardH)
            button(id, r, env.label)
            val s = Controls.state(ctx, this, id)
            val selected = env.name == chosen
            Controls.button(ctx, f, r, s, if (selected) ControlStyle.SELECTED else ControlStyle.GHOST, radius = GlassTokens.Radius.card)
            val lift = com.deskvr.core.ui.ControlVisual.of(s.hover, s.press, ctx.reduceMotion).liftMm
            val fg = if (selected) C.onSelected else C.textPrimary
            ctx.batch.icon(f, env.icon, r.cx, r.cy - 28f, GlassTokens.Size.iconLg, fg, z = lift + 0.5f)
            ctx.batch.text(f, env.label, r.cx, r.cy + 8f, TextStyle.LABEL, fg, Align.CENTER, maxW = r.w - 12f, z = lift + 0.5f)
            val sub = if (preparing == env.name) "Getting ready..." else env.blurb
            ctx.batch.text(f, sub, r.cx, r.cy + 34f, TextStyle.CAPTION, if (selected) C.onSelected else ctx.textSecondary, Align.CENTER,
                maxW = r.w - 12f, z = lift + 0.5f)
        }
        val hint = if (doubleTapOn) "Double-tap your goggles to see your real room, and again to go back"
            else "Double-tap to see your room is off (Settings)"
        // Room outline on/off, at the right of the hint row.
        val tw = 250f
        val tr = Rect2(widthDp - pad - tw, heightDp - pad - hintH, tw, hintH)
        button("room_outline", tr, "Room outline")
        val ts = Controls.state(ctx, this, "room_outline")
        Controls.button(ctx, f, tr, ts, if (roomOutlineOn) ControlStyle.SELECTED else ControlStyle.GHOST, radius = GlassTokens.Radius.card)
        ctx.batch.text(f, if (roomOutlineOn) "Room outline: on" else "Room outline: off", tr.cx, tr.cy + 4f, TextStyle.CAPTION,
            if (roomOutlineOn) C.onSelected else C.textPrimary, Align.CENTER, maxW = tw - 12f, z = 0.5f)
        ctx.batch.text(f, hint, (widthDp - tw - S.xs) / 2f, heightDp - pad - hintH / 2f + 4f, TextStyle.CAPTION, ctx.textSecondary, Align.CENTER, maxW = widthDp - 2 * pad - tw - S.xs)
    }
}

// =====================================================================================================
// Tabletop (under the floating model of your setup)
// =====================================================================================================

/** Under the tabletop model: keep or undo the moves, and open or save whole layouts (the workspaces). */
class TabletopPanel : GlassPanel(1120f, 150f) {
    var names: List<String> = List(Scenes.SLOTS) { Scenes.defaultName(it) }
    var summaries: List<String> = List(Scenes.SLOTS) { "Empty" }
    var active: Int = -1
    /** Shown above the buttons: what to do. */
    var hint = "Pinch a little screen and drag it. Close your hand or press Done to keep it."

    override fun content(ctx: UiCtx, f: Frame) {
        glassBackground(ctx, f)
        val pad = S.md
        val hintH = 30f
        val items = listOf(Triple("tt.done", "Done", "check"), Triple("tt.cancel", "Undo moves", "back")) +
            (0 until Scenes.SLOTS).map { Triple("tt.load.$it", names.getOrElse(it) { Scenes.defaultName(it) }, "layouts") } +
            Triple("tt.save", if (active in 0 until Scenes.SLOTS) "Save to ${names.getOrElse(active) { "" }}" else "Save scene", "save")
        val rowH = heightDp - 2 * pad - hintH
        val w = (widthDp - 2 * pad - (items.size - 1) * S.xs) / items.size
        ctx.batch.text(f, hint, widthDp / 2f, pad + hintH / 2f - 2f, TextStyle.CAPTION, ctx.textSecondary, Align.CENTER, maxW = widthDp - 2 * pad)
        items.forEachIndexed { i, (id, label, icon) ->
            val r = Rect2(pad + i * (w + S.xs), pad + hintH, w, rowH)
            button(id, r, label)
            val st = Controls.state(ctx, this, id)
            val selected = id == "tt.load.$active"
            Controls.button(ctx, f, r, st, when { id == "tt.done" -> ControlStyle.PRIMARY; selected -> ControlStyle.SELECTED; else -> ControlStyle.GHOST },
                radius = GlassTokens.Radius.card)
            val lift = com.deskvr.core.ui.ControlVisual.of(st.hover, st.press, ctx.reduceMotion).liftMm
            val fg = if (id == "tt.done" || selected) C.onSelected else C.textPrimary
            ctx.batch.icon(f, icon, r.cx, r.cy - 12f, GlassTokens.Size.iconMd, fg, z = lift + 0.5f)
            ctx.batch.text(f, label, r.cx, r.cy + 20f, TextStyle.CAPTION, fg, Align.CENTER, maxW = r.w - 8f, z = lift + 0.5f)
        }
    }
}

// =====================================================================================================
// Third-person camera (under the floating camera)
// =====================================================================================================

/** Controls for the floating camera: record from it, how it frames you, lens, put it back, remove it. */
class CameraPanel : GlassPanel(860f, 150f) {
    var recording = false
    var recordingText = ""
    var framingLabel = "Me + my screens"
    var lensLabel = "Normal lens"

    override fun content(ctx: UiCtx, f: Frame) {
        glassBackground(ctx, f)
        val pad = S.md
        val hintH = 30f
        val hint = if (recording) "Recording from the camera  $recordingText" else "Pinch the camera and drag it anywhere. It keeps pointing at you."
        ctx.batch.text(f, hint, widthDp / 2f, pad + hintH / 2f - 2f, TextStyle.CAPTION, if (recording) C.danger else ctx.textSecondary,
            Align.CENTER, maxW = widthDp - 2 * pad)
        val items = listOf(
            Triple("cam.rec", if (recording) "Stop" else "Record", if (recording) "stop" else "record"),
            Triple("cam.framing", framingLabel, "camera3p"),
            Triple("cam.lens", lensLabel, "lens"),
            Triple("cam.reset", "Behind my shoulder", "recenter"),
            Triple("cam.remove", "Remove camera", "close"),
        )
        val rowH = heightDp - 2 * pad - hintH
        val w = (widthDp - 2 * pad - (items.size - 1) * S.xs) / items.size
        items.forEachIndexed { i, (id, label, icon) ->
            val r = Rect2(pad + i * (w + S.xs), pad + hintH, w, rowH)
            button(id, r, label)
            val st = Controls.state(ctx, this, id)
            val style = if (id == "cam.rec") (if (recording) ControlStyle.DANGER else ControlStyle.PRIMARY) else ControlStyle.GHOST
            Controls.button(ctx, f, r, st, style, radius = GlassTokens.Radius.card)
            val lift = com.deskvr.core.ui.ControlVisual.of(st.hover, st.press, ctx.reduceMotion).liftMm
            val fg = if (id == "cam.rec") C.onSelected else C.textPrimary
            ctx.batch.icon(f, icon, r.cx, r.cy - 12f, GlassTokens.Size.iconMd, fg, z = lift + 0.5f)
            ctx.batch.text(f, label, r.cx, r.cy + 20f, TextStyle.CAPTION, fg, Align.CENTER, maxW = r.w - 8f, z = lift + 0.5f)
        }
    }
}

// =====================================================================================================
// Keyboard
// =====================================================================================================

class KeyboardPanel : GlassPanel(780f, 430f) {
    val state = KeyboardState()
    var suggestions: List<String> = emptyList()
    var listening = false
    /** What is being typed into Home (search, a setting), shown in the bar; null = typing goes to a screen. */
    var typingInto: String? = null
    private val pad = S.md
    private val barH = GlassTokens.Size.suggestionHeight
    private val keyGap = GlassTokens.Size.keyGap
    private val keyH = GlassTokens.Size.keyHeight
    private val keyTop get() = pad + barH + S.xs

    init { heightDp = keyTop + KeyboardLayout.ROWS * (keyH + keyGap) - keyGap + pad }

    private fun unit() = (widthDp - 2 * pad + keyGap) / KeyboardLayout.COLUMNS

    fun keyRect(k: Key): Rect2 {
        val u = unit()
        return Rect2(pad + k.x * u, keyTop + k.row * (keyH + keyGap), k.width * u - keyGap, keyH)
    }

    /** Key under normalised panel coordinates, or null. */
    fun keyAt(uu: Float, vv: Float): Key? {
        val x = uu * widthDp; val y = vv * heightDp
        return KeyboardLayout.keys.firstOrNull { keyRect(it).inflate(keyGap / 2f).contains(x, y) }
    }

    override fun content(ctx: UiCtx, f: Frame) {
        glassBackground(ctx, f)
        val b = ctx.batch
        // Suggestion bar
        var x = pad
        if (typingInto == null) suggestions.take(3).forEachIndexed { i, s ->
            val w = b.measure(s, TextStyle.BODY) + 36f
            val r = Rect2(x, pad, w.coerceAtLeast(GlassTokens.Size.targetMin), barH)
            button("sugg$i", r, s)
            val st = Controls.state(ctx, this, "sugg$i")
            Controls.button(ctx, f, r, st, if (i == 0) ControlStyle.DEFAULT else ControlStyle.GHOST, label = s, textStyle = TextStyle.BODY)
            x += r.w + S.xs
        }
        if (typingInto != null) b.text(f, typingInto + "▏", pad + 8f, pad + barH / 2f, TextStyle.LABEL, C.textPrimary, maxW = widthDp - 2 * pad - barH - 16f)
        else if (suggestions.isEmpty()) b.text(f, if (listening) "Listening…" else "Pinch a key to type into the focused screen", pad + 8f, pad + barH / 2f,
            TextStyle.CAPTION, if (listening) C.textAccent else ctx.textSecondary)
        val close = Rect2(widthDp - pad - barH, pad, barH, barH)
        button("kbclose", close, "Close keyboard")
        Controls.button(ctx, f, close, Controls.state(ctx, this, "kbclose"), ControlStyle.GHOST, icon = "close")

        for (k in KeyboardLayout.keys) {
            val id = keyId(k.row, k.x)
            val r = keyRect(k)
            val st = Controls.state(ctx, this, id)
            val on = (k.type == KeyType.SHIFT && state.shift) || (k.type == KeyType.CAPS && state.caps) || (k.type == KeyType.MIC && listening)
            val v = com.deskvr.core.ui.ControlVisual.of(st.hover, st.press, ctx.reduceMotion)
            val base = if (k.type == KeyType.CHAR || k.type == KeyType.SPACE) 0x1FFFFFFFL else 0x10FFFFFFL
            val fill = when {
                on -> C.selectedFill
                else -> Controls.lerpColor(Controls.lerpColor(base, 0x42FFFFFFL, st.hover), 0x0AFFFFFFL, st.press)
            }
            val fg = if (on) C.onSelected else C.textPrimary
            b.roundRect(f, r.x, r.y, r.w, r.h, GlassTokens.Radius.key, fill, z = v.liftMm * 0.5f, scale = 1f + (v.scale - 1f) * 0.5f)
            val icon = when (k.type) {
                KeyType.SHIFT -> "shift"; KeyType.CAPS -> "caps"; KeyType.BACKSPACE -> "backspace"; KeyType.ENTER -> "enter"; KeyType.MIC -> "mic"
                KeyType.SPACE -> null; KeyType.CLOSE -> "close"; KeyType.CHAR -> null
            }
            if (icon != null) b.icon(f, icon, r.cx, r.cy, GlassTokens.Size.iconMd, fg, z = v.liftMm * 0.5f + 0.3f)
            else if (k.type == KeyType.SPACE) b.roundRect(f, r.cx - 40f, r.cy + 8f, 80f, 3f, 2f, Controls.withAlpha(fg, 0.5f), z = 0.3f)
            else b.text(f, state.label(k), r.cx, r.cy, TextStyle.KEY, fg, Align.CENTER, z = v.liftMm * 0.5f + 0.3f)
        }
    }

    companion object { fun keyId(row: Int, x: Float) = "k$row:$x" }
}

// =====================================================================================================
// Dialog
// =====================================================================================================

class DialogPanel : GlassPanel(460f, 220f) {
    var title = ""
    var body = ""
    var cancelLabel = "Cancel"
    var okLabel = "OK"
    var danger = false
    var onOk: (() -> Unit)? = null

    fun show(title: String, body: String, okLabel: String, danger: Boolean, cancelLabel: String = "Cancel", onOk: () -> Unit) {
        this.title = title; this.body = body; this.okLabel = okLabel; this.danger = danger; this.cancelLabel = cancelLabel; this.onOk = onOk
        visible = true
    }

    override fun content(ctx: UiCtx, f: Frame) {
        val pad = S.lg
        val b = ctx.batch
        val lines = wrap(b, body, TextStyle.BODY, widthDp - 2 * pad)
        heightDp = pad + 30f + S.xs + lines.size * 24f + S.lg + GlassTokens.Size.targetPrimary + pad
        glassBackground(ctx, f)
        b.text(f, title, pad, pad + 15f, TextStyle.TITLE, C.textPrimary)
        lines.forEachIndexed { i, l -> b.text(f, l, pad, pad + 30f + S.xs + 12f + i * 24f, TextStyle.BODY, ctx.textSecondary) }
        val by = heightDp - pad - GlassTokens.Size.targetPrimary
        val bw = (widthDp - 2 * pad - S.sm) / 2f
        val rc = Rect2(pad, by, bw, GlassTokens.Size.targetPrimary); val ro = Rect2(pad + bw + S.sm, by, bw, GlassTokens.Size.targetPrimary)
        button("dlg.cancel", rc, cancelLabel); button("dlg.ok", ro, okLabel)
        Controls.button(ctx, f, rc, Controls.state(ctx, this, "dlg.cancel"), label = cancelLabel)
        Controls.button(ctx, f, ro, Controls.state(ctx, this, "dlg.ok"), if (danger) ControlStyle.DANGER else ControlStyle.PRIMARY, label = okLabel)
    }

    companion object {
        fun wrap(b: GlassBatch, text: String, style: TextStyle, maxW: Float): List<String> {
            val out = ArrayList<String>()
            var line = ""
            for (word in text.split(' ')) {
                val cand = if (line.isEmpty()) word else "$line $word"
                if (b.measure(cand, style) <= maxW || line.isEmpty()) line = cand else { out += line; line = word }
            }
            if (line.isNotEmpty()) out += line
            return out
        }
    }
}

// =====================================================================================================
// Toasts (the only head-following UI, with a lazy follow)
// =====================================================================================================

class ToastStack {
    private class Toast(val text: String, val icon: String?, val tint: Long, val start: Long, val anim: AnimValue = AnimValue(0f, GlassTokens.Motion.slowMs, spring = true))
    private val toasts = ArrayList<Toast>()
    private val follow = LazyFollow()

    fun show(text: String, nowMs: Long, icon: String? = null, tint: Long = C.textPrimary) {
        toasts.removeAll { it.text == text }
        toasts += Toast(text, icon, tint, nowMs).also { it.anim.set(1f) }
        while (toasts.size > 3) toasts.removeAt(0)
    }

    val active get() = toasts.isNotEmpty()

    fun compose(ctx: UiCtx, headYaw: Float, headPitch: Float, dtSec: Float) {
        follow.update(headYaw, headPitch, dtSec)
        val life = GlassTokens.Motion.toastMs
        toasts.removeAll { ctx.nowMs - it.start > life + 400 }
        val dist = GlassTokens.Layout.toastDistanceM
        val m = UiMetrics.metersPerDp(dist, ctx.uiScale)
        var stackY = 0f
        for (t in toasts.asReversed()) {
            t.anim.step(ctx.dtMs, ctx.reduceMotion)
            val age = ctx.nowMs - t.start
            val fadeOut = if (age > life) 1f - ((age - life) / 400f).coerceIn(0f, 1f) else 1f
            val alpha = t.anim.value.coerceIn(0f, 1f) * fadeOut
            if (alpha <= 0.01f) continue
            val w = ctx.batch.measure(t.text, TextStyle.LABEL) + (if (t.icon != null) 64f else 48f)
            val h = GlassTokens.Size.toastHeight
            val pitch = follow.pitch + Math.toRadians(GlassTokens.Layout.toastPitchDeg.toDouble()).toFloat() + stackY * m / dist
            val pose = ScreenPose(follow.yaw, pitch, dist)
            val scale = if (ctx.reduceMotion) 1f else 0.85f + 0.15f * t.anim.value
            val f = Frame(pose.center, pose.right, pose.up, w, h, m, scale, alpha)
            ctx.batch.shadow(f, 0f, 0f, w, h, h / 2f, 12f, 6f, 0.4f)
            ctx.batch.roundRect(f, 0f, 0f, w, h, h / 2f, if (ctx.highContrast) C.glassTintHighContrast else C.toastBackdrop, ctx.panelStroke, ctx.panelStrokeW)
            var x = 20f
            if (t.icon != null) { ctx.batch.icon(f, t.icon, x + 11f, h / 2f, 22f, t.tint); x += 34f }
            ctx.batch.text(f, t.text, x, h / 2f, TextStyle.LABEL, C.textPrimary)
            stackY += h + S.xs
        }
    }
}

// =====================================================================================================
// Performance HUD (small glass card, lazy-follows like toasts, upper left)
// =====================================================================================================

class HudCard {
    var lines: List<String> = emptyList()
    var warning = false
    var visible = false
    private val follow = LazyFollow(deadzoneDeg = 18f, rateHz = 1.5f)

    fun compose(ctx: UiCtx, headYaw: Float, headPitch: Float, dtSec: Float) {
        follow.update(headYaw, headPitch, dtSec)
        if (!visible || lines.isEmpty()) return
        val dist = 1.0f
        val m = UiMetrics.metersPerDp(dist, ctx.uiScale)
        val w = (lines.maxOf { ctx.batch.measure(it, TextStyle.CAPTION) } + 32f).coerceAtLeast(160f)
        val h = lines.size * 20f + 24f
        val pose = ScreenPose(follow.yaw + Math.toRadians(14.0).toFloat(), follow.pitch + Math.toRadians(12.0).toFloat(), dist)
        val f = Frame(pose.center, pose.right, pose.up, w, h, m)
        ctx.batch.roundRect(f, 0f, 0f, w, h, GlassTokens.Radius.control, if (warning) C.hudWarning else ctx.panelTint, ctx.panelStroke, 1f, glass = !warning)
        lines.forEachIndexed { i, l -> ctx.batch.text(f, l, 16f, 22f + i * 20f, TextStyle.CAPTION, C.textPrimary) }
    }
}

/** Facing direction helper for world-space glyph frames (cursor, menu). */
fun billboard(center: Vec3, widthDp: Float, heightDp: Float, m: Float, scale: Float = 1f, alpha: Float = 1f): Frame {
    val toHead = (-center).normalized()
    var right = Vec3.UP.cross(toHead)
    right = if (right.length() < 1e-4f) Vec3.RIGHT else right.normalized()
    val up = toHead.cross(right)
    return Frame(center, right, up, widthDp, heightDp, m, scale, alpha)
}

// =====================================================================================================
// PC picker: "Add all monitors", desk layout preset, then one tile per monitor / app window
// =====================================================================================================

/** One choosable PC source. [open] = already shown in VR. */
data class PcPickItem(val id: String, val title: String, val sub: String, val icon: String, val open: Boolean)

class PcPickerPanel : GlassPanel(760f, 400f) {
    var items: List<PcPickItem> = emptyList()
    var gridLayout = false
    var message: String = ""
    /** Virtual Display Driver monitors on the PC (0 = driver not installed). */
    var virtualCount = 0

    override fun content(ctx: UiCtx, f: Frame) {
        val pad = S.lg
        val b = ctx.batch
        val cols = 3
        val tileH = 68f
        val shown = items.take(MAX_TILES)
        val rows = (shown.size + cols - 1) / cols
        val top = pad + 30f + S.md
        heightDp = top + 2 * (GlassTokens.Size.targetPrimary + S.md) + rows * (tileH + S.sm) + (if (message.isNotEmpty()) 28f else 0f) + pad
        glassBackground(ctx, f)
        b.text(f, "Show from your PC", pad, pad + 15f, TextStyle.TITLE, C.textPrimary)
        // Top row: Add all monitors + layout preset toggle + close
        val bw = (widthDp - 2 * pad - 2 * S.sm) / 3f
        val rAll = Rect2(pad, top, bw, GlassTokens.Size.targetPrimary)
        val rGrid = Rect2(pad + bw + S.sm, top, bw, GlassTokens.Size.targetPrimary)
        val rArc = Rect2(pad + 2 * (bw + S.sm), top, bw, GlassTokens.Size.targetPrimary)
        button("pc.all", rAll, "Add all monitors"); button("pc.grid", rGrid, "Desk 2 × 3"); button("pc.arc", rArc, "Desk arc")
        Controls.button(ctx, f, rAll, Controls.state(ctx, this, "pc.all"), ControlStyle.PRIMARY, icon = "plus", label = "Add all monitors")
        Controls.button(ctx, f, rGrid, Controls.state(ctx, this, "pc.grid"), if (gridLayout) ControlStyle.SELECTED else ControlStyle.DEFAULT, icon = "grid2x2", label = "Desk 2 × 3")
        Controls.button(ctx, f, rArc, Controls.state(ctx, this, "pc.arc"), if (!gridLayout) ControlStyle.SELECTED else ControlStyle.DEFAULT, icon = "rowOf3", label = "Desk arc")
        // Second row: how many virtual Windows monitors the PC has (the PC asks you to confirm).
        val top2 = top + GlassTokens.Size.targetPrimary + S.md
        val hw = (widthDp - 2 * pad - S.sm) / 2f
        val rLess = Rect2(pad, top2, hw, GlassTokens.Size.targetPrimary)
        val rMore = Rect2(pad + hw + S.sm, top2, hw, GlassTokens.Size.targetPrimary)
        val lessLabel = if (virtualCount > 1) "Fewer virtual (${virtualCount - 1})" else "Fewer virtual"
        val moreLabel = if (virtualCount > 0) "More virtual (${virtualCount + 1})" else "Add 3 virtual monitors"
        button("pc.vless", rLess, lessLabel); button("pc.vmore", rMore, moreLabel)
        Controls.button(ctx, f, rLess, Controls.state(ctx, this, "pc.vless"), ControlStyle.DEFAULT, icon = "minus", label = lessLabel)
        Controls.button(ctx, f, rMore, Controls.state(ctx, this, "pc.vmore"), ControlStyle.DEFAULT, icon = "plus", label = moreLabel)
        val y0 = top2 + GlassTokens.Size.targetPrimary + S.md
        val tileW = (widthDp - 2 * pad - (cols - 1) * S.sm) / cols
        shown.forEachIndexed { i, it ->
            val r = Rect2(pad + (i % cols) * (tileW + S.sm), y0 + (i / cols) * (tileH + S.sm), tileW, tileH)
            button(it.id, r, it.title)
            Controls.tile(ctx, f, r, Controls.state(ctx, this, it.id), it.open, it.icon, it.title, if (it.open) "Showing" else it.sub, null)
        }
        if (message.isNotEmpty()) b.text(f, message, pad, heightDp - pad - 6f, TextStyle.CAPTION, ctx.textSecondary, maxW = widthDp - 2 * pad)
    }

    companion object { const val MAX_TILES = 12 }
}

// =====================================================================================================
// The phone screen's and phone desktop's app list
// =====================================================================================================

/** One app tile: [id] is "dexapp:N" (index into the scene's ordered list). */
data class DexAppTile(val id: String, val label: String)

/**
 * The phone's apps (recent first, then A-Z) a page at a time, for the phone screen and the phone desktop. A
 * pinch on a tile opens the app on the desktop, or in its own floating window when "Own window" is chosen.
 * Generic icons only: no app logos are drawn (brand marks stay out of DeskVR's UI).
 */
class DexAppsPanel : GlassPanel(760f, 400f) {
    var tiles: List<DexAppTile> = emptyList()
    var page = 0
    var pages = 1
    var ownWindow = false
    /** Opened from the phone screen: apps open there, so the desktop / own-window choice is hidden. */
    var forPhone = false
    var message: String = ""

    override fun content(ctx: UiCtx, f: Frame) {
        val pad = S.lg
        val b = ctx.batch
        val cols = 3
        val tileH = 60f
        val rows = (tiles.size + cols - 1) / cols
        val top = pad + 30f + S.md
        heightDp = top + (GlassTokens.Size.targetPrimary + S.md) + rows.coerceAtLeast(1) * (tileH + S.sm) + 28f + pad
        glassBackground(ctx, f)
        b.text(f, if (forPhone) "Open on your phone screen" else "Phone apps", pad, pad + 15f, TextStyle.TITLE, C.textPrimary)
        b.text(f, "Page ${page + 1} of $pages", widthDp - pad - 110f, pad + 15f, TextStyle.CAPTION, ctx.textSecondary)
        // Top row: where apps open, and paging. Big targets: aimed with one hand while holding the phone.
        val bw = (widthDp - 2 * pad - 3 * S.sm) / 4f
        val ids = listOf("dex.desk", "dex.own", "dex.prev", "dex.next")
        val labels = listOf("On desktop", "Own window", "Back", "More")
        val icons = listOf("pc", "window", "back", "chevronRight")
        for (i in 0 until 4) {
            if (forPhone && i < 2) continue // apps always open full screen on the phone screen
            val r = Rect2(pad + i * (bw + S.sm), top, bw, GlassTokens.Size.targetPrimary)
            button(ids[i], r, labels[i])
            val style = when (i) {
                0 -> if (!ownWindow) ControlStyle.SELECTED else ControlStyle.DEFAULT
                1 -> if (ownWindow) ControlStyle.SELECTED else ControlStyle.DEFAULT
                else -> ControlStyle.DEFAULT
            }
            Controls.button(ctx, f, r, Controls.state(ctx, this, ids[i]), style, icon = icons[i], label = labels[i])
        }
        val y0 = top + GlassTokens.Size.targetPrimary + S.md
        val tileW = (widthDp - 2 * pad - (cols - 1) * S.sm) / cols
        tiles.forEachIndexed { i, t ->
            val r = Rect2(pad + (i % cols) * (tileW + S.sm), y0 + (i / cols) * (tileH + S.sm), tileW, tileH)
            button(t.id, r, t.label)
            Controls.tile(ctx, f, r, Controls.state(ctx, this, t.id), false, if (forPhone) "phone" else "window", t.label.take(24),
                if (forPhone) "Phone screen" else if (ownWindow) "Own window" else "Desktop", null)
        }
        if (message.isNotEmpty()) b.text(f, message, pad, heightDp - pad - 6f, TextStyle.CAPTION, ctx.textSecondary, maxW = widthDp - 2 * pad)
    }
}
