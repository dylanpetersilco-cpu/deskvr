package com.deskvr.content

/**
 * Extra input a Windows display accepts beyond a plain pointer: right-click and the scroll wheel.
 * Implemented by [PcScreenContent]; web screens don't have it.
 */
interface PcScreen {
    val monitor: Int
    fun rightClick(u: Float, v: Float)
    /** A drag of (du, dv) in screen fractions, turned into wheel notches. */
    fun scrollDrag(u: Float, v: Float, du: Float, dv: Float)
    fun endScroll()
    /** One line for the diagnostics panel: transport, codec, fps, bitrate. */
    fun diagnostics(): String
    /** Measured stream numbers for the session performance report; -1 when not measured (MJPEG, connecting). */
    val videoLatencyMs: Float get() = -1f
    val videoDecodeMs: Float get() = -1f
    val videoFps: Float get() = -1f
    val videoMbit: Float get() = -1f
}
