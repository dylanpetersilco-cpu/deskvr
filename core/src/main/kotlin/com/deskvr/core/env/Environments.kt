package com.deskvr.core.env

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min

/**
 * Virtual places that replace your real room (camera passthrough), like a headset's "environments".
 * ROOM is the real room through the camera. The others are drawn by DeskVR itself: no downloads, and
 * only the Earth picture (NASA, public domain) ships inside the app.
 */
enum class Environment(
    val label: String,
    val icon: String,
    val blurb: String,
    /**
     * Height of the place's flat ground below your eyes at the start, metres (negative), or NaN if there is
     * none near you. The ground is drawn where it really is for each eye, so it has depth and shifts as you
     * lean or walk, instead of being painted at infinity like the sky. Must match the ground in the shader.
     */
    val floorY: Float = Float.NaN,
    /** How far that flat ground reaches from where you started, metres (0 = to the horizon). */
    val floorRadius: Float = 0f,
) {
    ROOM("Your room", "room", "Real room, camera"),
    MOUNTAIN("Mountaintop", "mountain", "Above a sea of clouds", floorY = -1.3f, floorRadius = 3.2f),
    SPACE("Space", "earth", "In orbit, Earth below"),
    CINEMA("Cinema", "cinema", "Dark, lights down"),
    AURORA("Northern Lights", "aurora", "Frozen lake, aurora sky", floorY = -1.4f),
    OCEAN("Deep Ocean", "ocean", "Underwater, jellyfish", floorY = -9.0f),
    NEON("Neon Grid", "neon", "Glowing grid, neon sun", floorY = -1.5f),
    BLACK_HOLE("Black Hole", "blackHole", "Gravity bends the light"),
    ALIEN("Alien World", "alien", "Two suns, ringed planet", floorY = -1.6f),
    VOLCANO("Volcano", "volcano", "Lava lake, glowing cliffs", floorY = -1.5f, floorRadius = 4.0f),
    STORM("Thunderstorm", "storm", "Lightning over the plains", floorY = -1.6f),
    WARP("Warp Speed", "warp", "Hyperspace, stars streaking", floorY = -1.5f, floorRadius = 7.0f),
    CRYSTAL("Crystal Cave", "crystal", "Glowing geode, still lake", floorY = -1.5f),
    BLOSSOM("Cherry Blossoms", "blossom", "Golden hour, petals falling", floorY = -1.6f),
    /** Jarvis's own place (18 Dec): a holographic deck whose core pulses with Jarvis's voice; opens its screen. */
    JARVIS("Jarvis", "assistant", "Holographic deck, Jarvis's core", floorY = -1.5f);

    val hasFloor: Boolean get() = !floorY.isNaN()

    val isVirtual: Boolean get() = this != ROOM

    companion object {
        fun parse(name: String?): Environment = entries.firstOrNull { it.name == name } ?: ROOM
        /** The virtual places, in the order the picker shows them. */
        val virtual: List<Environment> get() = entries.filter { it.isVirtual }
    }
}

/**
 * The change between your real room and a virtual place, as a WAVE: a soft-edged front of light that starts
 * straight ahead of you and sweeps outward and around you until it closes behind your head. Behind the front
 * is the new world, ahead of it the old one. The shader draws the front itself (glow, ragged edge); this class
 * keeps the timing, which changes with why the switch happens:
 *
 *  - into a place from your room: slow and grand ([enterMs]);
 *  - back to your room: quicker ([leaveMs]);
 *  - double-tap peek at your room: fast in ([peekInMs], "someone is talking to me", like a headset), and a
 *    gentler way back out ([peekOutMs]);
 *  - one place to another: a quick wave back to the room ([switchOutMs]) while the next place is prepared,
 *    then the full wave into it. Your room is chosen the same way, so the old place is drawn until the wave has
 *    taken it away (it never cuts). (The next place is baked into the same picture memory, so the old one has to
 *    leave first; [takeSwitch] tells the caller when to start preparing.)
 *
 * [linear] runs 1 (only the room) to 0 (only the place). A change that reverses half way (double-tap twice
 * quickly) runs the same front back the way it came, so nothing ever jumps.
 */
class RoomFade(
    val enterMs: Float = 2400f,
    val leaveMs: Float = 1400f,
    val peekInMs: Float = 450f,
    val peekOutMs: Float = 900f,
    val switchOutMs: Float = 650f,
) {
    /** The place drawn now (it may be on its way out, see [pending]). */
    var environment: Environment = Environment.ROOM
        private set
    /** The place chosen next, waiting for [environment] to wave out first. */
    var pending: Environment? = null
        private set
    var peek: Boolean = false
        private set
    /** Linear progress 0..1 (1 = only the real room). */
    var linear = 1f
        private set
    /** True while the wave brings the PLACE in (the place is inside the front); false while it brings the room in. */
    var placeInside = true
        private set
    private var comingBackFromPeek = false
    private var switchReady: Environment? = null

    /** Share of the camera picture, 0..1 (eased): how much of what you see is your room. */
    val roomVisibility: Float get() = ease(linear)
    /** True once the room is fully hidden: the environment alone is drawn. */
    val roomHidden: Boolean get() = linear <= 0f
    /** True while any environment pixels are visible (the environment needs drawing). */
    val environmentVisible: Boolean get() = environment.isVirtual && linear < 1f
    /** True while a wave is under way (both worlds are on screen). */
    val inTransition: Boolean get() = linear > 0f && linear < 1f && environment.isVirtual
    val target: Float get() = if (!environment.isVirtual || peek || pending != null) 1f else 0f

    /**
     * How far the front has travelled, 0 (just starting, straight ahead) to 1 (closed behind you). Eased so it
     * gathers speed, sweeps past your sides, and settles. The front's angle is about this times 180 degrees.
     */
    val front: Float get() {
        val placeShare = 1f - linear
        return ease(if (placeInside) placeShare else 1f - placeShare)
    }

    /** Duration of the wave under way now, ms. */
    val durationMs: Float get() = when {
        target >= 1f && pending == Environment.ROOM -> leaveMs
        target >= 1f && pending != null -> switchOutMs
        target >= 1f && peek -> peekInMs
        target >= 1f -> leaveMs
        comingBackFromPeek -> peekOutMs
        else -> enterMs
    }

    fun choose(env: Environment, instant: Boolean = false) {
        peek = false
        comingBackFromPeek = false
        if (environment.isVirtual && env != environment && !instant && linear < 1f) {
            // Wave the old place out first (it stays drawn while it goes); the next place is prepared once the
            // room is back. Choosing your room works the same way, so it never cuts.
            pending = env
            settleMode()
            return
        }
        if (env == environment) { pending = null; settleMode(); return }
        pending = null
        environment = env
        if (instant) linear = target
        settleMode()
    }

    /** Toggles the real room while an environment is chosen. Returns false (and does nothing) in ROOM or mid-switch. */
    fun togglePeek(): Boolean {
        if (!environment.isVirtual || pending != null) return false
        peek = !peek
        comingBackFromPeek = !peek
        settleMode()
        return true
    }

    /** A place to prepare now (the old one has waved out; ROOM = free the old one), once; null otherwise. */
    fun takeSwitch(): Environment? = switchReady.also { switchReady = null }

    fun step(dtMs: Float) {
        val t = target
        if (linear != t) {
            val rate = dtMs / durationMs
            linear = if (t > linear) min(t, linear + rate) else maxOf(t, linear - rate)
        }
        if (linear >= 1f && pending != null) {
            environment = pending!!
            pending = null
            switchReady = environment
            placeInside = true
        }
        if (linear <= 0f) comingBackFromPeek = false
    }

    /** A wave starting from rest picks its direction; one that reverses mid-way keeps it (the front runs back). */
    private fun settleMode() {
        if (linear >= 1f) placeInside = true
        else if (linear <= 0f) placeInside = false
    }

    companion object {
        /** Smoothstep-like cosine ease (no sudden start or stop). */
        fun ease(x: Float): Float = (0.5f - 0.5f * cos(PI.toFloat() * x.coerceIn(0f, 1f)))
    }
}
