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
    ALIEN("Alien World", "alien", "Two suns, ringed planet", floorY = -1.6f);

    val hasFloor: Boolean get() = !floorY.isNaN()

    val isVirtual: Boolean get() = this != ROOM

    companion object {
        fun parse(name: String?): Environment = entries.firstOrNull { it.name == name } ?: ROOM
        /** The virtual places, in the order the picker shows them. */
        val virtual: List<Environment> get() = entries.filter { it.isVirtual }
    }
}

/**
 * How much of the real room (camera picture) shows, 0..1, eased like a headset's passthrough fade:
 * a smooth cross-fade, never a hard cut. The room fades IN faster than it fades OUT, because the
 * fade-in is the "someone is talking to me" case (a headset does the same).
 *
 * [peek] = the real room shown for a moment while an environment stays chosen (double-tap on the
 * headset). Choosing another environment, or ROOM, ends the peek.
 */
class RoomFade(
    val fadeInMs: Float = 350f,
    val fadeOutMs: Float = 700f,
) {
    var environment: Environment = Environment.ROOM
        private set
    var peek: Boolean = false
        private set
    /** Linear progress 0..1 (1 = only the real room). */
    private var linear = 1f

    /** Share of the camera picture to draw, 0..1 (eased). */
    val roomVisibility: Float get() = ease(linear)
    /** True once the room is fully hidden: the environment alone is drawn. */
    val roomHidden: Boolean get() = linear <= 0f
    /** True while any environment pixels are visible (the environment needs drawing). */
    val environmentVisible: Boolean get() = environment.isVirtual && linear < 1f
    val target: Float get() = if (!environment.isVirtual || peek) 1f else 0f

    fun choose(env: Environment, instant: Boolean = false) {
        environment = env
        peek = false
        if (instant) linear = target
    }

    /** Toggles the real room while an environment is chosen. Returns false (and does nothing) in ROOM. */
    fun togglePeek(): Boolean {
        if (!environment.isVirtual) return false
        peek = !peek
        return true
    }

    fun step(dtMs: Float) {
        val t = target
        if (linear == t) return
        linear = if (t > linear) min(t, linear + dtMs / fadeInMs) else maxOf(t, linear - dtMs / fadeOutMs)
    }

    companion object {
        /** Smoothstep-like cosine ease (no sudden start or stop). */
        fun ease(x: Float): Float = (0.5f - 0.5f * cos(PI.toFloat() * x.coerceIn(0f, 1f)))
    }
}
