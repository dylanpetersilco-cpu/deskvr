package com.deskvr.core.render

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.tan

/**
 * "Record what I see" (Dylan, 13 Dec): one first-person view from between the eyes, as a normal flat
 * 16:9 video for YouTube. Not the two lens views side by side, not the phone's screen.
 * Pure numbers here (tested on the JVM); the encoder lives in the app.
 */
object RecordingSpec {
    const val WIDTH = 1920
    const val HEIGHT = 1080
    const val FPS = 30
    /** H.264 at 1080p30: YouTube recommends about 8 Mbit/s; more keeps text on screens sharp. */
    const val VIDEO_BITRATE = 16_000_000
    const val KEYFRAME_INTERVAL_S = 1
    const val AUDIO_SAMPLE_RATE = 48_000
    const val AUDIO_BITRATE = 128_000
    /** Horizontal field of view with no camera picture behind the scene (about what a headset recording shows). */
    const val DEFAULT_HFOV_DEG = 90f
    const val MIN_HFOV_DEG = 50f
    const val MAX_HFOV_DEG = 100f
    const val ASPECT = WIDTH.toFloat() / HEIGHT

    /**
     * Horizontal field of view of the recording. With the camera picture (passthrough) showing, it is the
     * widest view the picture still fills edge to edge, so the video never shows the dark void beyond the
     * camera's own view. [passW]/[passH]/[offX]/[offY] are the passthrough quad's size and offset in metres
     * at [passDist] (as the renderer places it).
     */
    fun horizontalFovDeg(passthroughShown: Boolean, passW: Float, passH: Float, offX: Float, offY: Float, passDist: Float): Float {
        if (!passthroughShown || passW <= 0f || passH <= 0f || passDist <= 0f) return DEFAULT_HFOV_DEG
        val innerHalfW = passW / 2f - abs(offX)
        val innerHalfH = passH / 2f - abs(offY)
        if (innerHalfW <= 0f || innerHalfH <= 0f) return DEFAULT_HFOV_DEG
        val tanHalf = minOf(innerHalfW, innerHalfH * ASPECT) / passDist
        val deg = Math.toDegrees(2.0 * atan(tanHalf.toDouble())).toFloat()
        return deg.coerceIn(MIN_HFOV_DEG, MAX_HFOV_DEG)
    }

    /** Vertical field of view for [hfovDeg] at the recording's 16:9 shape (what a perspective matrix takes). */
    fun verticalFovDeg(hfovDeg: Float): Float =
        Math.toDegrees(2.0 * atan(tan(Math.toRadians(hfovDeg / 2.0)) / ASPECT)).toFloat()

    /** File name in the phone's gallery (Movies/DeskVR): DeskVR_2026-12-16_21-04-33.mp4 */
    fun fileName(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): String =
        String.format(java.util.Locale.US, "DeskVR_%04d-%02d-%02d_%02d-%02d-%02d.mp4", year, month, day, hour, minute, second)

    /** "1:05" style elapsed time for the recording indicator. */
    fun elapsedText(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        else String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60)
    }
}

/**
 * Picks which rendered frames go into the video: the headset draws at 60-120 Hz, the video takes 30 a
 * second, evenly spaced, without drifting (a frame is due once its slot has started).
 */
class FramePacer(private val fps: Int = RecordingSpec.FPS) {
    private val intervalNs = 1_000_000_000L / fps
    private var nextNs = Long.MIN_VALUE

    fun reset() { nextNs = Long.MIN_VALUE }

    /** True if a frame drawn at [nowNs] should be recorded. */
    fun due(nowNs: Long): Boolean {
        if (nextNs == Long.MIN_VALUE) { nextNs = nowNs + intervalNs; return true }
        if (nowNs < nextNs) return false
        // Late by more than a whole slot (a stall): start counting again from now rather than bursting.
        nextNs = if (nowNs - nextNs > intervalNs) nowNs + intervalNs else nextNs + intervalNs
        return true
    }
}
