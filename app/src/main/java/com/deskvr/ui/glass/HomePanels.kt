package com.deskvr.ui.glass

import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.os.FileItem
import com.deskvr.core.os.HomeState
import com.deskvr.core.os.HomeTab
import com.deskvr.core.os.NowPlaying
import com.deskvr.core.os.SettingItem
import com.deskvr.core.os.SettingsCatalog
import com.deskvr.core.os.SettingsSection
import com.deskvr.core.ui.GlassTokens
import com.deskvr.core.ui.Rect2

private val C = GlassTokens.Color
private val S = GlassTokens.Space

/** Under Home's wall: the sections, then search and paging, then what is playing. */
class HomeBar(private val state: HomeState) : GlassPanel(1100f, 152f) {
    override val maxUiScale = 1f
    var canPage = false
    /** Where the wall stands between its ends (0..1), and how much of it is in view. */
    var at = 0f
    var shown = 1f
    var folder: FileItem? = null
    var playing: NowPlaying? = null
    /** Short line in the middle of the second row (Files: where you are; Settings: a hint). */
    var hint = ""

    override fun content(ctx: UiCtx, f: Frame) {
        glassBackground(ctx, f)
        val pad = S.sm
        val rowH = 60f
        val tabs = HomeTab.entries
        val w = (widthDp - 2 * pad - (tabs.size - 1) * S.xxs) / tabs.size
        tabs.forEachIndexed { i, t ->
            val r = Rect2(pad + i * (w + S.xxs), pad, w, rowH)
            val id = "tab.${t.name}"
            button(id, r, t.label)
            Controls.button(ctx, f, r, Controls.state(ctx, this, id), if (t == state.tab && !state.searching) ControlStyle.SELECTED else ControlStyle.GHOST,
                icon = t.icon, label = t.label, iconSize = GlassTokens.Size.iconSm)
        }
        val y = pad + rowH + S.xs
        var x = pad
        fun small(id: String, icon: String, label: String, style: ControlStyle = ControlStyle.DEFAULT, on: Boolean = true) {
            val r = Rect2(x, y, 60f, rowH)
            if (on) button(id, r, label)
            Controls.button(ctx, f, r, Controls.state(ctx, this, id, disabled = !on), style, icon = icon)
            x += 60f + S.xs
        }
        if (state.tab == HomeTab.FILES && !state.searching) small("files.back", "back", "Back", on = folder != null)
        if (state.tab.showsApps || state.searching) {
            // The search box: pinch it, then type (or just type on a keyboard).
            val r = Rect2(x, y, 290f, rowH)
            button("search", r, "Search")
            val s = Controls.state(ctx, this, "search")
            ctx.batch.roundRect(f, r.x, r.y, r.w, r.h, r.h / 2f, if (state.typing) C.selectedFill else Controls.lerpColor(ctx.raised, C.surfaceHover, s.hover), z = 0.2f)
            val fg = if (state.typing) C.onSelected else if (state.query.isEmpty()) ctx.textSecondary else C.textPrimary
            ctx.batch.icon(f, "search", r.x + 28f, r.cy, GlassTokens.Size.iconSm, fg, z = 0.4f)
            ctx.batch.text(f, if (state.typing) state.query + "▏" else state.query.ifEmpty { "Search apps and sites" }, r.x + 48f, r.cy, TextStyle.BODY, fg, maxW = r.w - 64f, z = 0.4f)
            x += r.w + S.xs
            if (state.searching) small("search.clear", "close", "Clear search")
            else small("edit", "favorite", if (state.editing) "Done choosing favorites" else "Choose favorites", if (state.editing) ControlStyle.SELECTED else ControlStyle.DEFAULT)
        }
        if (canPage) {
            small("prev", "chevronLeft", "Left")
            // How far along the wall you are.
            val track = 84f; val knob = track * shown
            ctx.batch.roundRect(f, x, y + rowH / 2f - 3f, track, 6f, 3f, 0x2EFFFFFFL, z = 0.2f)
            ctx.batch.roundRect(f, x + (track - knob) * at, y + rowH / 2f - 3f, knob, 6f, 3f, 0xE6FFFFFFL, z = 0.4f)
            x += track + S.xs
            small("next", "chevronRight", "Right")
        }

        // Now playing, at the right end.
        val p = playing
        var right = widthDp - pad
        if (p != null) {
            for ((id, icon) in listOf("media.next" to "next", "media.toggle" to if (p.playing) "pause" else "play", "media.previous" to "previous")) {
                val r = Rect2(right - 60f, y, 60f, rowH)
                button(id, r, icon)
                Controls.button(ctx, f, r, Controls.state(ctx, this, id), if (id == "media.toggle") ControlStyle.PRIMARY else ControlStyle.DEFAULT, icon = icon)
                right -= 60f + S.xs
            }
            val tw = minOf(300f, right - x - S.md)
            if (tw > 80f) {
                ctx.batch.text(f, p.title, right - S.xs, y + 20f, TextStyle.LABEL, C.textPrimary, Align.RIGHT, maxW = tw)
                val sub = listOf(p.artist, p.app, if (p.onPc) "PC" else "Phone").filter { it.isNotBlank() }.joinToString(" · ")
                ctx.batch.text(f, sub, right - S.xs, y + 43f, TextStyle.CAPTION, ctx.textSecondary, Align.RIGHT, maxW = tw)
                right -= tw + S.md
            }
        }
        if (hint.isNotEmpty() && right - x > 120f) ctx.batch.text(f, hint, x + S.xs, y + rowH / 2f, TextStyle.CAPTION, ctx.textSecondary, maxW = right - x - S.md)
    }
}

/** Home > Settings: every setting DeskVR has (core SettingsCatalog), the sections on the left. */
class HomeSettingsPanel : GlassPanel(1180f, 600f) {
    override val maxUiScale = 1f
    var settings = DeskVrSettings()
    var section = SettingsSection.LENSES
        set(v) { field = v; page = 0 }
    var page = 0
    /** The text setting being typed into (its place in the catalogue) and what is typed so far. */
    var editing: Int? = null
    var buffer = ""
    /** Where a slider that only applies when you let go stands meanwhile. */
    var preview: Pair<Int, DeskVrSettings>? = null

    private fun rows(): List<SettingItem> = SettingsCatalog.rows(section, settings)
    val pages: Int get() = ((rows().size + ROWS - 1) / ROWS).coerceAtLeast(1)

    override fun content(ctx: UiCtx, f: Frame) {
        glassBackground(ctx, f)
        val pad = S.md
        val b = ctx.batch
        val listW = 300f
        val sh = (heightDp - 2 * pad - (SettingsSection.entries.size - 1) * 2f) / SettingsSection.entries.size
        for ((i, sec) in SettingsSection.entries.withIndex()) {
            val r = Rect2(pad, pad + i * (sh + 2f), listW, sh)
            val id = "sec.$i"
            button(id, r, sec.label)
            val on = sec == section
            Controls.button(ctx, f, r, Controls.state(ctx, this, id), if (on) ControlStyle.SELECTED else ControlStyle.GHOST)
            val fg = if (on) C.onSelected else C.textPrimary
            b.icon(f, sec.icon, r.x + 24f, r.cy, GlassTokens.Size.iconSm, fg, z = 1f)
            b.text(f, sec.label, r.x + 44f, r.cy, TextStyle.LABEL, fg, maxW = r.w - 56f, z = 1f)
        }
        val x0 = pad + listW + S.lg
        val w = widthDp - x0 - pad
        val rows = rows()
        page = page.coerceIn(0, pages - 1)
        val rowH = (heightDp - 2 * pad - 64f) / ROWS
        for ((n, item) in rows.drop(page * ROWS).take(ROWS).withIndex()) row(ctx, f, item, Rect2(x0, pad + n * rowH, w, rowH))

        // Bottom row: pages, and what isn't a plain setting.
        val by = heightDp - pad - 56f
        var x = x0
        fun btn(id: String, label: String?, icon: String?, bw: Float, enabled: Boolean = true) {
            val r = Rect2(x, by, bw, 56f)
            if (enabled) button(id, r, label ?: id)
            Controls.button(ctx, f, r, Controls.state(ctx, this, id, disabled = !enabled), icon = icon, label = label)
            x += bw + S.xs
        }
        if (pages > 1) { btn("page.prev", null, "chevronLeft", 60f, page > 0); btn("page.next", null, "chevronRight", 60f, page < pages - 1)
            b.text(f, "${page + 1} of $pages", x + 4f, by + 28f, TextStyle.CAPTION, ctx.textSecondary); x += 64f }
        when (section) {
            SettingsSection.LENSES -> btn("act.lens", "Lens check", "lens", 190f)
            SettingsSection.HANDS -> btn("act.calibrate", "Calibrate reach", "hand", 220f)
            else -> Unit
        }
        btn("act.phone", when (section) {
            SettingsSection.PC -> "Pair on the phone"; SettingsSection.JARVIS -> "Gemini key: on the phone"; SettingsSection.PHONE_APPS -> "Set up Shizuku on the phone"
            else -> "Phone page"
        }, "phone", if (section == SettingsSection.PC || section == SettingsSection.JARVIS || section == SettingsSection.PHONE_APPS) 330f else 200f)
        x = widthDp - pad - 170f
        btn("act.reset", "Reset all", "back", 170f)
    }

    private fun row(ctx: UiCtx, f: Frame, item: SettingItem, r: Rect2) {
        val b = ctx.batch
        val i = SettingsCatalog.ITEMS.indexOf(item)
        val id = "set.$i"
        val s = preview?.takeIf { it.first == i }?.second ?: settings
        // "Name (what it does)": the name in front, the rest small.
        val name = item.label.substringBefore(" (")
        val detail = listOf(item.label.substringAfter(" (", "").removeSuffix(")"), if (item.nextStart) "from the next start" else "").filter { it.isNotEmpty() }.joinToString("  ·  ")
        fun label(maxW: Float) {
            b.text(f, name, r.x, if (detail.isEmpty()) r.cy else r.cy - 12f, TextStyle.LABEL, C.textPrimary, maxW = maxW, z = 0.2f)
            if (detail.isNotEmpty()) b.text(f, detail, r.x, r.cy + 13f, TextStyle.BODY, SMALL_PRINT, maxW = maxW, z = 0.2f)
        }
        val st = Controls.state(ctx, this, id)
        val ctlW = 380f
        when (item) {
            is SettingItem.Slider -> {
                val nw = b.text(f, name, r.x, r.y + 18f, TextStyle.LABEL, C.textPrimary, maxW = r.w - 130f)
                if (detail.isNotEmpty() && r.w - 150f - nw > 80f) b.text(f, detail, r.x + nw + 14f, r.y + 19f, TextStyle.BODY, SMALL_PRINT, maxW = r.w - 150f - nw)
                val track = Controls.slider(ctx, f, Rect2(r.x, r.y + 30f, r.w - 12f, r.h - 34f), st, "", item.text(s),
                    (item.get(s) - item.min) / (item.max - item.min), labelW = 16f, valueW = 130f)
                sliderRegion(id, item.label, track, r.h - 26f, item.min, item.max, item.format)
            }
            is SettingItem.Switch -> {
                button(id, r, item.label)
                b.roundRect(f, r.x - 8f, r.y + 4f, r.w + 8f, r.h - 8f, GlassTokens.Radius.card, Controls.lerpColor(0x00FFFFFFL, ctx.raised, st.hover))
                label(r.w - 110f)
                val on = item.get(s)
                val sw = Rect2(r.right - 84f, r.cy - 18f, 68f, 36f)
                b.roundRect(f, sw.x, sw.y, sw.w, sw.h, 18f, if (on) C.accentStrong else 0x33FFFFFFL, z = 0.3f)
                b.circle(f, if (on) sw.right - 18f else sw.x + 18f, sw.cy, 14f, 0xFFFFFFFFL, z = 0.6f)
            }
            is SettingItem.Choice -> {
                label(r.w - ctlW - 24f)
                val left = Rect2(r.right - ctlW, r.cy - 28f, 60f, 56f); val right = Rect2(r.right - 60f, r.cy - 28f, 60f, 56f)
                button("$id.prev", left, "Previous"); button("$id.next", right, "Next")
                Controls.button(ctx, f, left, Controls.state(ctx, this, "$id.prev"), icon = "chevronLeft")
                Controls.button(ctx, f, right, Controls.state(ctx, this, "$id.next"), icon = "chevronRight")
                b.text(f, item.options.getOrElse(item.get(s)) { "?" }, (left.right + right.x) / 2f, r.cy, TextStyle.LABEL, C.textPrimary, Align.CENTER, maxW = ctlW - 136f)
            }
            is SettingItem.Text -> {
                label(r.w - ctlW - 24f)
                val box = Rect2(r.right - ctlW, r.cy - 28f, ctlW, 56f)
                button(id, box, item.label)
                val typing = editing == i
                b.roundRect(f, box.x, box.y, box.w, box.h, 28f, if (typing) C.selectedFill else Controls.lerpColor(ctx.raised, C.surfaceHover, st.hover), z = 0.2f)
                b.text(f, if (typing) "$buffer▏" else item.get(s).ifEmpty { "Pinch to type" }, box.x + 20f, box.cy, TextStyle.BODY,
                    if (typing) C.onSelected else C.textPrimary, maxW = box.w - 40f, z = 0.4f)
            }
        }
    }

    companion object {
        const val ROWS = 7
        /** Thin letters need more light than ordinary secondary text to be read through the lenses. */
        private const val SMALL_PRINT = 0xD9E6ECF5L
    }
}
