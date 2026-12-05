package com.deskvr.core.ui

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max

/** One slot of the dock, left to right. */
sealed class DockSlot(val id: String) {
    class Button(id: String, val label: String, val icon: String, val tool: Boolean = false) : DockSlot(id)
    class Divider(id: String) : DockSlot(id)
    /** The quick-settings pill; [widthDp] depends on its text (clock, battery). */
    class Status(id: String, val widthDp: Float) : DockSlot(id)
}

/** Dock geometry in dp, origin at the dock centre, x right, y down. */
data class DockGeometry(val width: Float, val height: Float, val slots: List<Pair<DockSlot, Rect2>>) {
    fun rectOf(id: String): Rect2? = slots.firstOrNull { it.first.id == id }?.second
    fun hit(x: Float, y: Float): DockSlot? = slots.firstOrNull { (s, r) -> s !is DockSlot.Divider && r.contains(x, y) }?.first
}

object DockLayout {
    private val T = GlassTokens.Size
    private val S = GlassTokens.Space

    /** Lays out the slots; buttons are never smaller than the minimum target at the given UI scale. */
    fun layout(slots: List<DockSlot>, uiScale: Float = 1f): DockGeometry {
        val button = UiMetrics.clampTarget(T.dockButton, uiScale)
        val height = max(T.dockHeight, button + 2 * S.xs)
        val gap = max(S.xs, GlassTokens.Size.targetGap / 1.5f)
        val widths = slots.map {
            when (it) {
                is DockSlot.Button -> button
                is DockSlot.Divider -> 1f + 2 * S.xs
                is DockSlot.Status -> max(it.widthDp, button)
            }
        }
        val inner = widths.sum() + gap * (slots.size - 1).coerceAtLeast(0)
        val width = inner + 2 * S.xs + 2 * (height - button) / 2f
        var x = -inner / 2f
        val placed = slots.mapIndexed { i, s ->
            val w = widths[i]
            val h = when (s) { is DockSlot.Divider -> T.dockDivider; else -> button }
            val r = Rect2(x, -h / 2f, w, h)
            x += w + gap
            s to r
        }
        return DockGeometry(width, height, placed)
    }
}

/** Tooltip under an anchor, kept inside a container span so it never spills past the dock ends. */
object TooltipPlacement {
    /**
     * Returns the tooltip rect (dp) for an anchor rect, tooltip size and the container's horizontal
     * span [minX]..[maxX]. Placed [gap] below the anchor, centred, then clamped.
     */
    fun place(anchor: Rect2, tipW: Float, tipH: Float, minX: Float, maxX: Float, gap: Float = 14f): Rect2 {
        var x = anchor.cx - tipW / 2f
        if (tipW >= maxX - minX) x = (minX + maxX) / 2f - tipW / 2f
        else x = x.coerceIn(minX, maxX - tipW)
        return Rect2(x, anchor.bottom + gap, tipW, tipH)
    }
}

/** Lazy follow for the only head-locked UI (toasts): ignores small head turns, then catches up softly. */
class LazyFollow(
    private val deadzoneDeg: Float = GlassTokens.Layout.toastDeadzoneDeg,
    private val rateHz: Float = GlassTokens.Layout.toastFollowHz,
) {
    var yaw = 0f; private set
    var pitch = 0f; private set
    private var following = false
    private var initialised = false

    fun reset(yaw: Float, pitch: Float) { this.yaw = yaw; this.pitch = pitch; initialised = true; following = false }

    fun update(headYaw: Float, headPitch: Float, dtSec: Float) {
        if (!initialised) { reset(headYaw, headPitch); return }
        val dy = wrap(headYaw - yaw); val dp = headPitch - pitch
        val off = Math.toDegrees(kotlin.math.sqrt((dy * dy + dp * dp).toDouble())).toFloat()
        if (off > deadzoneDeg) following = true
        if (following) {
            yaw += dy * (1f - kotlin.math.exp(-rateHz * dtSec))
            pitch = approach(pitch, headPitch, rateHz, dtSec)
            if (off < deadzoneDeg * 0.2f) following = false
        }
    }

    private fun wrap(a: Float): Float {
        var x = a
        while (x > Math.PI) x -= (2 * Math.PI).toFloat()
        while (x < -Math.PI) x += (2 * Math.PI).toFloat()
        return x
    }
}

/**
 * Window chrome positions for a virtual screen, in metres on the screen's own plane
 * (x right, y up, origin at the screen centre). Scaled so chrome has constant angular size.
 */
data class ChromeGeometry(
    val metersPerDp: Float,
    val grabBar: Rect2, val grabHit: Rect2, val close: Rect2,
    val corners: List<Rect2>, val topPill: Rect2, val topButtons: List<Pair<String, Rect2>>,
)

object WindowChromeLayout {
    private val T = GlassTokens.Size

    /** [halfW]/[halfH] in metres; [ids] are the top-pill controls ("address" is flexible width). */
    fun layout(halfW: Float, halfH: Float, distanceM: Float, uiScale: Float, ids: List<String>): ChromeGeometry {
        val m = UiMetrics.metersPerDp(distanceM, uiScale)
        val gap = T.windowGap * m
        val barW = T.grabBarWidth * m; val barH = T.grabBarHeight * m
        val hitH = UiMetrics.clampTarget(T.grabBarHit, uiScale) * m
        val barCy = -halfH - gap - hitH / 2f
        // y-up metres, Rect2 here is (x, y=bottom, w, h)
        val grabBar = Rect2(-barW / 2f, barCy - barH / 2f, barW, barH)
        val grabHit = Rect2(-barW / 2f - 8 * m, barCy - hitH / 2f, barW + 16 * m, hitH)
        val cs = UiMetrics.clampTarget(T.closeButton, uiScale) * m
        val close = Rect2(barW / 2f + 18 * m, barCy - cs / 2f, cs, cs)
        val ch = UiMetrics.clampTarget(T.cornerHandle, uiScale) * m
        val corners = listOf(
            Rect2(-halfW - ch / 2f, halfH - ch / 2f, ch, ch), Rect2(halfW - ch / 2f, halfH - ch / 2f, ch, ch),
            Rect2(halfW - ch / 2f, -halfH - ch / 2f, ch, ch), Rect2(-halfW - ch / 2f, -halfH - ch / 2f, ch, ch),
        )
        val btn = UiMetrics.clampTarget(T.targetMin, uiScale) * m
        val pillH = max(T.topPillHeight * m, btn + 8 * m)
        val pad = 8 * m; val bgap = 6 * m
        val fixedCount = ids.count { it != "address" && it != "title" }
        val hasFlex = ids.size != fixedCount
        val flexW = if (hasFlex) (halfW * 2f * 0.55f).coerceIn(220 * m, 420 * m) else 0f
        val pillW = 2 * pad + fixedCount * btn + flexW + bgap * (ids.size - 1).coerceAtLeast(0)
        val pillCy = halfH + gap + pillH / 2f
        val topPill = Rect2(-pillW / 2f, pillCy - pillH / 2f, pillW, pillH)
        var x = topPill.x + pad
        val buttons = ids.map { id ->
            val w = if (id == "address" || id == "title") flexW else btn
            val r = Rect2(x, pillCy - btn / 2f, w, btn)
            x += w + bgap
            id to r
        }
        return ChromeGeometry(m, grabBar, grabHit, close, corners, topPill, buttons)
    }
}

/** WCAG contrast maths, plus the glass compositing model used by the renderer. */
object Contrast {
    private fun ch(c: Long, shift: Int) = ((c shr shift) and 0xFF) / 255f
    fun a(c: Long) = ch(c, 24); fun r(c: Long) = ch(c, 16); fun g(c: Long) = ch(c, 8); fun b(c: Long) = ch(c, 0)

    /** Composites ARGB [fg] over opaque [bg]; returns opaque ARGB. */
    fun over(fg: Long, bg: Long): Long {
        val al = a(fg)
        fun mix(f: Float, b: Float) = (f * al + b * (1 - al)).coerceIn(0f, 1f)
        return argb(1f, mix(r(fg), r(bg)), mix(g(fg), g(bg)), mix(b(fg), b(bg)))
    }

    fun argb(a: Float, r: Float, g: Float, b: Float): Long =
        ((a * 255 + 0.5f).toLong() shl 24) or ((r * 255 + 0.5f).toLong() shl 16) or ((g * 255 + 0.5f).toLong() shl 8) or (b * 255 + 0.5f).toLong()

    fun luminance(c: Long): Double {
        fun f(x: Float): Double = if (x <= 0.04045f) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4)
        return 0.2126 * f(r(c)) + 0.7152 * f(g(c)) + 0.0722 * f(b(c))
    }

    fun ratio(fg: Long, bg: Long): Double {
        val l1 = luminance(fg); val l2 = luminance(bg)
        return (max(l1, l2) + 0.05) / (kotlin.math.min(l1, l2) + 0.05)
    }

    /** Glass colour over a blurred backdrop (dimmed by backdropGain), as the shader computes it. */
    fun glassOver(backdrop: Long, tint: Long = GlassTokens.Color.glassTint): Long {
        val gain = GlassTokens.Color.backdropGain
        val dimmed = argb(1f, r(backdrop) * gain, g(backdrop) * gain, b(backdrop) * gain)
        return over(tint, dimmed)
    }
}

/** Tiny offline word suggestions for the keyboard's suggestion bar (no network, no learning). */
object WordSuggestions {
    private val words: List<String> = (
        "the be to of and a in that have i it for not on with he as you do at this but his by from they we say her she or an will " +
        "my one all would there their what so up out if about who get which go me when make can like time no just him know take people " +
        "into year your good some could them see other than then now look only come its over think also back after use two how our work " +
        "first well way even new want because any these give day most us is are was were has had did does been being am hello help hey " +
        "thanks thank please yes okay ok sure great today tomorrow tonight morning meeting email youtube search google weather news music " +
        "video watch play pause next login password account settings windows download open close start stop write message reply send " +
        "claude chat code python kotlin android github screen desktop browser keyboard mouse window home where why which when"
        ).split(" ").filter { it.isNotBlank() }.distinct()

    /** Up to [n] completions for the word being typed (case follows the prefix's first letter). */
    fun suggest(prefix: String, n: Int = 3): List<String> {
        if (prefix.isEmpty()) return emptyList()
        val p = prefix.lowercase()
        val hits = words.filter { it.startsWith(p) && it != p }.sortedWith(compareBy({ it.length }, { words.indexOf(it) })).take(n)
        val cap = prefix.first().isUpperCase()
        return hits.map { if (cap) it.replaceFirstChar { c -> c.uppercase() } else it }
    }

    /** The trailing word of [text] (letters/digits/apostrophes). */
    fun currentWord(text: String): String = text.takeLastWhile { it.isLetterOrDigit() || it == '\'' }
}

/** Signed distance field generation (8-bit atlas cells) from a coverage mask, for crisp text and icons. */
object SdfGenerator {
    private const val INF = 1e20f

    /**
     * [coverage] holds w*h values in 0..1 (>= 0.5 is inside). Returns w*h bytes (0..255) where 128 is the
     * edge, larger is inside, and [spread] pixels map to the full range.
     */
    fun generate(coverage: FloatArray, w: Int, h: Int, spread: Float): ByteArray {
        val outside = FloatArray(w * h) { if (coverage[it] >= 0.5f) 0f else INF }
        val inside = FloatArray(w * h) { if (coverage[it] >= 0.5f) INF else 0f }
        edt(outside, w, h); edt(inside, w, h)
        return ByteArray(w * h) { i ->
            val d = kotlin.math.sqrt(outside[i]) - kotlin.math.sqrt(inside[i]) // >0 outside
            val v = 0.5f - d / (2f * spread)
            (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
        }
    }

    /** Felzenszwalb–Huttenlocher squared Euclidean distance transform, in place. */
    private fun edt(g: FloatArray, w: Int, h: Int) {
        val n = max(w, h)
        val f = FloatArray(n); val d = FloatArray(n); val v = IntArray(n); val z = FloatArray(n + 1)
        for (x in 0 until w) {
            for (y in 0 until h) f[y] = g[y * w + x]
            edt1d(f, h, d, v, z)
            for (y in 0 until h) g[y * w + x] = d[y]
        }
        for (y in 0 until h) {
            for (x in 0 until w) f[x] = g[y * w + x]
            edt1d(f, w, d, v, z)
            for (x in 0 until w) g[y * w + x] = d[x]
        }
    }

    private fun edt1d(f: FloatArray, n: Int, d: FloatArray, v: IntArray, z: FloatArray) {
        var k = 0
        v[0] = 0; z[0] = -INF; z[1] = INF
        for (q in 1 until n) {
            var s = intersect(f, q, v[k])
            while (s <= z[k]) { k--; s = intersect(f, q, v[k]) }
            k++
            v[k] = q; z[k] = s; z[k + 1] = INF
        }
        k = 0
        for (q in 0 until n) {
            while (z[k + 1] < q) k++
            val p = v[k]
            d[q] = (q - p).toFloat() * (q - p) + f[p]
        }
    }

    private fun intersect(f: FloatArray, q: Int, p: Int): Float =
        ((f[q] + q.toFloat() * q) - (f[p] + p.toFloat() * p)) / (2f * q - 2f * p)
}

/** Angle helper: yaw (left positive) that faces a world point from the head, same convention as ScreenPose. */
fun faceYawOf(x: Float, z: Float) = atan2(-x, -z)

/** True when two dp rects are closer than the minimum spacing between targets. */
fun tooClose(a: Rect2, b: Rect2, minGap: Float = GlassTokens.Size.targetGap): Boolean {
    val gapX = max(b.x - a.right, a.x - b.right)
    val gapY = max(b.y - a.bottom, a.y - b.bottom)
    return max(gapX, gapY) < minGap - 1e-3f && !(abs(gapX) > 1e6f)
}
