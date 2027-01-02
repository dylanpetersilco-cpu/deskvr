package com.deskvr.core.screens

import com.deskvr.core.env.Environment
import kotlin.math.PI
import kotlin.math.abs

/**
 * A scene: the whole world saved in one go (18 Dec, Dylan's "number 3"). Where every screen sits, how
 * big it is, what it shows (which apps are open), and which environment is around you. Scenes extend
 * the named workspaces from Pass 3: the same save slots, with a name and an environment added.
 *
 * Stored text:
 *   deskvr-scene-v1
 *   name=Film
 *   env=CINEMA            (an [Environment] name, or empty to leave the environment as it is)
 *   deskvr-layout-v3      (the screens, exactly as [LayoutCodec] writes them)
 *   ...
 * Text saved by older versions (a bare layout) still opens, as a scene with the slot's default name
 * and no environment.
 */
data class Scene(
    val name: String,
    val screens: List<ScreenState>,
    /** Environment to switch to, or null to keep whatever is around you now. */
    val environment: Environment? = null,
) {
    val isEmpty: Boolean get() = screens.isEmpty()
}

object SceneCodec {
    private const val HEADER = "deskvr-scene-v1"

    fun encode(scene: Scene): String = buildString {
        append(HEADER).append('\n')
        append("name=").append(Scenes.cleanName(scene.name)).append('\n')
        append("env=").append(scene.environment?.name ?: "").append('\n')
        append(LayoutCodec.encode(scene.screens))
    }

    /** Decodes [text] stored in [slot]. Empty or unreadable text gives an empty scene with the slot's default name. */
    fun decode(text: String, slot: Int, firstId: Int = 1): Scene {
        val lines = text.lines()
        if (lines.firstOrNull()?.trim() != HEADER) {
            // Pass 3 workspace: a bare layout.
            return Scene(Scenes.defaultName(slot), LayoutCodec.decode(text, firstId))
        }
        var name = Scenes.defaultName(slot)
        var env: Environment? = null
        var i = 1
        while (i < lines.size && !lines[i].startsWith("deskvr-layout")) {
            val l = lines[i]
            when {
                l.startsWith("name=") -> Scenes.cleanName(l.removePrefix("name=")).takeIf { it.isNotEmpty() }?.let { name = it }
                l.startsWith("env=") -> env = l.removePrefix("env=").trim().takeIf { it.isNotEmpty() }
                    ?.let { n -> Environment.entries.firstOrNull { it.name == n } }
            }
            i++
        }
        val layout = lines.drop(i).joinToString("\n")
        return Scene(name, LayoutCodec.decode(layout, firstId), env)
    }

    /** Just the name, without decoding the screens (for buttons and the voice grammar). */
    fun nameOf(text: String, slot: Int): String = decode(text, slot).name
}

/** The scene slots: six, the first three named Work, Film and Gaming until you rename them. */
object Scenes {
    const val SLOTS = 6
    private val DEFAULT_NAMES = listOf("Work", "Film", "Gaming", "Scene 4", "Scene 5", "Scene 6")
    const val MAX_NAME = 20

    fun defaultName(slot: Int): String = DEFAULT_NAMES.getOrElse(slot) { "Scene ${slot + 1}" }

    /** One line, no control characters, at most [MAX_NAME] characters, words capitalised ("study time" -> "Study Time"). */
    fun cleanName(raw: String): String {
        val s = raw.filter { !it.isISOControl() }.trim().replace(Regex("\\s+"), " ").take(MAX_NAME).trim()
        return s.split(' ').filter { it.isNotEmpty() }.joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }
    }

    /** Slot whose name matches [spoken] (case, spaces, "scene" and "the" ignored), or null. */
    fun slotNamed(spoken: String, names: List<String>): Int? {
        val key = matchKey(spoken)
        if (key.isEmpty()) return null
        names.forEachIndexed { i, n -> if (matchKey(n) == key) return i }
        return null
    }

    /** Where "save this as X" goes: the slot already called X, else the first empty slot, else null (all full). */
    fun slotForNewName(name: String, names: List<String>, empty: List<Boolean>): Int? =
        slotNamed(name, names) ?: empty.indexOfFirst { it }.takeIf { it >= 0 }

    private fun matchKey(s: String) = s.lowercase().replace(Regex("[^a-z0-9 ]"), " ").split(' ')
        .filter { it.isNotEmpty() && it != "scene" && it != "the" && it != "mode" }.joinToString(" ")

    /** Short summary for a scene button: "3 PC + 1 web · Cinema", or "Empty". */
    fun summary(scene: Scene): String {
        if (scene.isEmpty) return "Empty"
        val screens = Workspaces.summaryOf(scene.screens)
        return scene.environment?.takeIf { it.isVirtual }?.let { "$screens · ${it.label}" } ?: screens
    }

    /** Next (or previous with [step] -1) slot that holds a scene, starting after [current] (-1 = none). Null when none is saved. */
    fun cycle(current: Int, step: Int, empty: List<Boolean>): Int? {
        val n = empty.size
        if (n == 0 || empty.all { it }) return null
        var i = if (current < 0) (if (step > 0) -1 else 0) else current
        repeat(n) {
            i = ((i + step) % n + n) % n
            if (!empty[i]) return i
        }
        return null
    }
}

/**
 * Moving from the screens you have to a scene's screens, the way a headset rearranges its windows:
 * screens showing the same thing glide to their new place and size; the rest close or open.
 */
object SceneTransition {
    const val DURATION_MS = 650L

    data class Move(val id: Int, val from: ScreenState, val to: ScreenState)
    data class Plan(val moves: List<Move>, val close: List<Int>, val open: List<ScreenState>)

    /**
     * Matches [current] screens to the scene's [target] screens: first the same kind showing the same
     * source (the same PC display, the same page), then for web screens the same kind on the same site
     * (you clicked around since saving). Each screen is matched at most once.
     */
    fun plan(current: List<ScreenState>, target: List<ScreenState>, normalize: (ScreenState) -> String = { it.source }): Plan {
        val free = current.toMutableList()
        val moves = ArrayList<Move>()
        val open = ArrayList<ScreenState>()
        val unmatched = ArrayList<ScreenState>()
        for (t in target) {
            val c = free.firstOrNull { it.kind == t.kind && normalize(it) == normalize(t) }
            if (c != null) { free.remove(c); moves += Move(c.id, c, t) } else unmatched += t
        }
        for (t in unmatched) {
            val c = if (t.isWeb) free.firstOrNull { it.kind == t.kind && site(it.source) == site(t.source) && site(t.source).isNotEmpty() } else null
            if (c != null) { free.remove(c); moves += Move(c.id, c, t) } else open += t
        }
        return Plan(moves, free.map { it.id }, open)
    }

    /** "www.youtube.com/watch?v=1" -> "youtube.com". Empty for anything that isn't a web address. */
    fun site(url: String): String {
        val u = url.trim().lowercase()
        val rest = when {
            u.startsWith("https://") -> u.removePrefix("https://")
            u.startsWith("http://") -> u.removePrefix("http://")
            else -> return ""
        }
        return rest.substringBefore('/').substringBefore('?').substringBefore(':').removePrefix("www.").removePrefix("m.")
    }

    /** Smooth start and stop (ease in-out cubic). */
    fun ease(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).let { it * it * it } / 2f
    }

    /**
     * The screen [t] (0..1, linear time) of the way from [from] to [to]: turns the short way round, keeps
     * [from]'s id, content and resolution (the stream is resized once, at the end).
     */
    fun at(from: ScreenState, to: ScreenState, t: Float): ScreenState {
        val k = ease(t)
        if (k >= 1f) return to.copy(id = from.id, resolution = from.resolution)
        val dyaw = wrap(to.pose.yaw - from.pose.yaw)
        val pose = ScreenPose(
            from.pose.yaw + dyaw * k,
            from.pose.pitch + (to.pose.pitch - from.pose.pitch) * k,
            from.pose.distance + (to.pose.distance - from.pose.distance) * k,
        )
        val size = ScreenSize(
            from.size.widthIn + (to.size.widthIn - from.size.widthIn) * k,
            from.size.heightIn + (to.size.heightIn - from.size.heightIn) * k,
        )
        return from.copy(pose = pose, size = size, tilt = 0f, turn = 0f,
            curved = if (k < 0.5f) from.curved else to.curved, minimized = false)
    }

    /** True when the two are already in the same place at the same size (nothing to animate). */
    fun same(a: ScreenState, b: ScreenState): Boolean =
        abs(wrap(a.pose.yaw - b.pose.yaw)) < 1e-3f && abs(a.pose.pitch - b.pose.pitch) < 1e-3f &&
            abs(a.pose.distance - b.pose.distance) < 1e-3f && abs(a.size.widthIn - b.size.widthIn) < 0.05f &&
            abs(a.size.heightIn - b.size.heightIn) < 0.05f && a.curved == b.curved && a.minimized == b.minimized

    private fun wrap(a: Float): Float {
        var x = a
        val twoPi = (2 * PI).toFloat()
        while (x > PI) x -= twoPi
        while (x < -PI) x += twoPi
        return x
    }
}
