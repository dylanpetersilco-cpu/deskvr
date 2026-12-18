package com.deskvr.core.menu

import com.deskvr.core.hand.Hand
import com.deskvr.core.math.Quat
import com.deskvr.core.math.Ray
import com.deskvr.core.math.Vec3
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.WorldRect
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/** Simple original glyphs drawn by the renderer (no trademarked logos). */
enum class Glyph { GLOBE, SPARK, PLAY, MONITOR, RECENTER, APPS, TV, CAMERA, VOICE, PHONE }

/**
 * [kind] null = not a screen: an action (Recenter). [androidPackage]: in DeX mode the phone's own app is
 * opened on the phone desktop when it is installed (Disney+, Instagram), else [url] in the phone's browser.
 */
data class MenuItem(val label: String, val kind: ScreenKind?, val url: String, val glyph: Glyph, val androidPackage: String = "")

object MenuConfig {
    /** More than [ROW_LIMIT] buttons are laid out in two rows. */
    const val MAX_SLOTS = 10 // 18 Dec: Jarvis and Phone both added (9 items, two rows of 5 + 4)
    const val ROW_LIMIT = 5

    // Disney+ and Instagram (Dylan, 13 Dec): web pages on a browser screen (on the PC's own browser when
    // paired, so Disney+'s copy protection works), the phone apps in DeX mode. Original glyphs, no logos.
    val DISNEY_PLUS = MenuItem("Disney+", ScreenKind.BROWSER, "https://www.disneyplus.com/", Glyph.TV, "com.disney.disneyplus")
    val INSTAGRAM = MenuItem("Instagram", ScreenKind.BROWSER, "https://www.instagram.com/", Glyph.CAMERA, "com.instagram.android")
    /** Jarvis's own screen (18 Dec): the eighth and last slot. */
    val JARVIS = MenuItem("Jarvis", ScreenKind.JARVIS, "", Glyph.VOICE)
    /** Your phone (Dylan, 18 Dec: "mirror my phone into the VR headset"): its home screen and apps on a phone-shaped screen. */
    val PHONE = MenuItem("Phone", ScreenKind.PHONE, "", Glyph.PHONE)

    val DEFAULT_ITEMS = listOf(
        MenuItem("Browser", ScreenKind.BROWSER, "https://www.google.com/", Glyph.GLOBE),
        MenuItem("Claude", ScreenKind.CLAUDE, "https://claude.ai/", Glyph.SPARK),
        MenuItem("YouTube", ScreenKind.YOUTUBE, "https://m.youtube.com/", Glyph.PLAY),
        DISNEY_PLUS,
        INSTAGRAM,
        MenuItem("PC Screen", ScreenKind.PC_MONITOR, "", Glyph.MONITOR),
        JARVIS,
        PHONE,
        // Like a headset's quick menu: a button that always recenters, for when the palm hold doesn't read.
        MenuItem("Recenter", null, "", Glyph.RECENTER),
    )

    /**
     * DeX mode (phone only): the same slots, with "Apps" (the phone's app library and its desktop)
     * where "PC Screen" was. Browser, Claude and YouTube open in the phone's own browser on the DeX
     * desktop when the Shizuku helper runs, otherwise as DeskVR web screens.
     */
    val DEX_ITEMS = listOf(
        MenuItem("Browser", ScreenKind.BROWSER, "https://www.google.com/", Glyph.GLOBE),
        MenuItem("Claude", ScreenKind.CLAUDE, "https://claude.ai/", Glyph.SPARK),
        MenuItem("YouTube", ScreenKind.YOUTUBE, "https://m.youtube.com/", Glyph.PLAY),
        DISNEY_PLUS,
        INSTAGRAM,
        MenuItem("Apps", ScreenKind.DEX_DESKTOP, "", Glyph.APPS),
        JARVIS,
        PHONE,
        MenuItem("Recenter", null, "", Glyph.RECENTER),
    )
}

/**
 * State and geometry of the web-pose menu.
 * - opens next to the triggering hand (12 cm toward the body midline, at hand depth, facing the head),
 * - follows the hand while the pose is held,
 * - after the pose is dropped it stays world-locked until [idleTimeoutMs] of no hover activity,
 * - items are picked with a ray + pinch.
 */
class WebMenuController(
    var items: List<MenuItem> = MenuConfig.DEFAULT_ITEMS,
    var idleTimeoutMs: Long = 8000,
    var midlineOffset: Float = 0.12f,
) {
    enum class State { CLOSED, FOLLOWING, LOCKED }

    var state = State.CLOSED
        private set
    var ownerHand: Hand? = null
        private set
    var center: Vec3 = Vec3.ZERO
        private set
    var yaw: Float = 0f
        private set
    var hovered: Int = -1
        private set
    /** Per-button hover scale, animated toward 1.0 or [HOVER_SCALE]. */
    val scales = FloatArray(MenuConfig.MAX_SLOTS) { 1f }
    /** 0..1 open animation. */
    var openAnim = 0f
        private set
    private var lastActivityMs = 0L

    val isOpen get() = state != State.CLOSED

    /**
     * Menu position for a hand at [handPos] (world), head at [headPos] with yaw [headYaw]. With position
     * tracking the head is not at the world origin: measuring from the origin put the menu on the wrong side
     * of the hand and turned it to face a point the head had left.
     */
    fun anchorFor(handPos: Vec3, headYaw: Float, headPos: Vec3 = Vec3.ZERO): Vec3 {
        val right = Quat.fromYaw(headYaw).rotate(Vec3.RIGHT)
        val rel = handPos - headPos
        val lateral = rel.dot(right)
        val toward = if (lateral >= 0f) -1f else 1f // move toward the midline
        val raw = rel + right * (toward * midlineOffset)
        // Keep at least 25 cm from the head so it is readable.
        val d = raw.length()
        return headPos + (if (d < 0.25f) raw.normalized() * 0.25f else raw)
    }

    /** Where the head was at the last open/follow (the menu faces it). */
    private var headAt: Vec3 = Vec3.ZERO

    fun open(hand: Hand, handPos: Vec3, headYaw: Float, timeMs: Long, headPos: Vec3 = Vec3.ZERO) {
        state = State.FOLLOWING
        ownerHand = hand
        headAt = headPos
        center = anchorFor(handPos, headYaw, headPos)
        yaw = faceYaw(center)
        hovered = -1
        openAnim = 0f
        lastActivityMs = timeMs
    }

    /** While the pose is held the menu smoothly follows the hand. */
    fun follow(handPos: Vec3, headYaw: Float, dtSec: Float, headPos: Vec3 = Vec3.ZERO) {
        if (state != State.FOLLOWING) return
        headAt = headPos
        val target = anchorFor(handPos, headYaw, headPos)
        val k = (1f - kotlin.math.exp(-dtSec * 12f)).coerceIn(0f, 1f)
        center = center.lerp(target, k)
        yaw = faceYaw(center)
    }

    /** Pose released: lock in place and start the idle timer. */
    fun lock(timeMs: Long) {
        if (state == State.FOLLOWING) { state = State.LOCKED; lastActivityMs = timeMs }
    }

    fun close() { state = State.CLOSED; ownerHand = null; hovered = -1 }

    /** Advances animations and the idle timeout. */
    fun tick(timeMs: Long, dtSec: Float) {
        if (state == State.CLOSED) return
        openAnim = (openAnim + dtSec * 5f).coerceAtMost(1f)
        for (i in scales.indices) {
            val target = if (i == hovered) HOVER_SCALE else 1f
            scales[i] += (target - scales[i]) * (1f - kotlin.math.exp(-dtSec * 15f))
        }
        if (state == State.LOCKED && timeMs - lastActivityMs > idleTimeoutMs) close()
    }

    private val count get() = items.size.coerceAtMost(MenuConfig.MAX_SLOTS)
    /** Buttons per row: one row up to [MenuConfig.ROW_LIMIT], else two (the top row gets the extra one). */
    private val perRow get() = if (count <= MenuConfig.ROW_LIMIT) count else (count + 1) / 2
    private val rows get() = if (count <= MenuConfig.ROW_LIMIT) 1 else 2

    /** World position of button [i] (gentle arc; with many buttons, two arcs one above the other). */
    fun buttonCenter(i: Int): Vec3 {
        val row = if (rows == 1) 0 else i / perRow
        val inRow = if (row == 0) perRow else count - perRow
        val j = i - row * perRow
        val n = inRow
        val t = if (n <= 1) 0f else j / (n - 1f) * 2f - 1f // -1..1
        // Same button spacing in both rows, so a shorter bottom row sits centred under the top one.
        val y = if (rows == 1) 0f else ROW_GAP / 2f - row * ROW_GAP
        val local = Vec3(t * SPACING * (n - 1) / 2f, y - ARC_DROP * t * t + ARC_DROP / 2f, -abs(t) * 0.02f)
        val q = Quat.fromYaw(yaw)
        return center + q.rotate(local)
    }

    /** Index of the button the ray points at, or -1. */
    fun hitTest(ray: Ray): Int {
        if (!isOpen) return -1
        val q = Quat.fromYaw(yaw)
        var best = -1; var bestT = Float.MAX_VALUE
        for (i in 0 until count) {
            val c = buttonCenter(i)
            val r = BUTTON_RADIUS * scales[i]
            val rect = WorldRect(c, q.rotate(Vec3.RIGHT), Vec3.UP, r, r)
            val hit = rect.intersect(ray) ?: continue
            if (sqrt(hit.localX * hit.localX + hit.localY * hit.localY) <= r && hit.t < bestT) { best = i; bestT = hit.t }
        }
        return best
    }

    /** Updates hover from the picking ray. Hover changes count as activity. */
    fun updateHover(ray: Ray?, timeMs: Long) {
        val h = if (ray == null) -1 else hitTest(ray)
        if (h != hovered) { hovered = h; lastActivityMs = timeMs }
        if (h >= 0) lastActivityMs = timeMs
    }

    /** True if the ray hits the menu's backing panel (used to decide "pinch on empty space"). */
    fun hitsPanel(ray: Ray): Boolean {
        val q = Quat.fromYaw(yaw)
        val rect = WorldRect(center, q.rotate(Vec3.RIGHT), Vec3.UP, SPACING * perRow / 2f + BUTTON_RADIUS,
            BUTTON_RADIUS * 2.2f + (rows - 1) * ROW_GAP / 2f)
        return rect.intersect(ray) != null
    }

    /** Yaw that makes the panel face the head (same convention as ScreenPose). */
    private fun faceYaw(p: Vec3): Float { val d = p - headAt; return atan2(-d.x, -d.z) }

    companion object {
        const val BUTTON_RADIUS = 0.032f
        const val SPACING = 0.075f
        const val ARC_DROP = 0.02f
        /** Vertical distance between the two rows (room for each button's label underneath). */
        const val ROW_GAP = 0.095f
        const val HOVER_SCALE = 1.25f
    }
}
