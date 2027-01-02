package com.deskvr.core.perf

import java.util.Locale

/**
 * Performance numbers of one VR session, measured on the phone (brief: measure FPS, frame timing,
 * camera latency, hand-tracking latency, decoding, network, memory, thermal, battery).
 * One sample per metric per second; the report gives median, 95th percentile, min and max, so a
 * hardware test produces real numbers instead of impressions. Nothing here is estimated.
 */
class PerfLog(private val maxSamples: Int = 7200) {
    data class Stats(val count: Int, val min: Float, val median: Float, val p95: Float, val max: Float)

    private val series = LinkedHashMap<String, ArrayList<Float>>()
    private var startMs = -1L
    private var lastMs = -1L
    private var batteryStart = -1
    private var batteryLast = -1
    private var charging = false

    /** Adds one sample. NaN and negative values (not measured yet) are ignored. */
    fun add(metric: String, value: Float) {
        if (value.isNaN() || value < 0f) return
        val list = series.getOrPut(metric) { ArrayList() }
        if (list.size >= maxSamples) list.removeAt(0)
        list += value
    }

    /** Marks a sampling moment; [batteryPct] -1 if unknown. Battery drain is only reported while not charging. */
    fun tick(nowMs: Long, batteryPct: Int, isCharging: Boolean) {
        if (startMs < 0) startMs = nowMs
        lastMs = nowMs
        if (isCharging) charging = true
        if (batteryPct >= 0) { if (batteryStart < 0) batteryStart = batteryPct; batteryLast = batteryPct }
    }

    val durationS: Float get() = if (startMs < 0) 0f else (lastMs - startMs) / 1000f

    fun stats(metric: String): Stats? {
        val v = series[metric]?.takeIf { it.isNotEmpty() }?.sorted() ?: return null
        fun pct(p: Float) = v[((v.size - 1) * p).toInt().coerceIn(0, v.size - 1)]
        return Stats(v.size, v.first(), pct(0.5f), pct(0.95f), v.last())
    }

    /** Battery use in percent per hour, or null (charging, under 10 minutes, or unknown). */
    fun batteryPerHour(): Float? {
        if (charging || batteryStart < 0 || durationS < 600f) return null
        return (batteryStart - batteryLast) / (durationS / 3600f)
    }

    fun report(title: String): String = buildString {
        append(title).append('\n')
        append(String.format(Locale.US, "Session length: %.0f s (%d metrics)\n", durationS, series.size))
        for (name in series.keys) {
            val s = stats(name) ?: continue
            append(String.format(Locale.US, "%s: median %.1f, 95%% %.1f, min %.1f, max %.1f (%d samples)\n",
                name, s.median, s.p95, s.min, s.max, s.count))
        }
        val drain = batteryPerHour()
        when {
            drain != null -> append(String.format(Locale.US, "Battery: %d%% -> %d%%, about %.0f%% per hour\n", batteryStart, batteryLast, drain))
            charging -> append("Battery: charging during the session, so no drain figure\n")
            batteryStart >= 0 -> append("Battery: session under 10 minutes, no drain figure\n")
        }
    }
}
