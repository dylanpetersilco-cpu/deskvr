package com.deskvr.perf

import android.os.SystemClock
import java.io.File

/**
 * This app's CPU use (from /proc/self/stat, readable by every app) and the GPU's busy percentage
 * (Adreno's kgsl file; many phones' security rules hide it, and then no GPU number is reported,
 * never a guess). Call [sample] about once a second from one thread.
 */
class PhoneLoad {
    private val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
    private val ticksPerSec = 100f // USER_HZ on Android
    private var lastCpuTicks = -1L
    private var lastWallMs = 0L
    private var gpuReadable = true

    /** App CPU use as a percent of the whole phone (all cores), or NaN on the first call. */
    fun cpuPercent(): Float {
        val ticks = try {
            val f = File("/proc/self/stat").readText()
            val parts = f.substring(f.lastIndexOf(')') + 2).split(' ')
            // After the name: state(0) ... utime is field 14 overall = index 11 here, stime index 12.
            parts[11].toLong() + parts[12].toLong()
        } catch (_: Exception) { return Float.NaN }
        val now = SystemClock.elapsedRealtime()
        val prev = lastCpuTicks; val prevMs = lastWallMs
        lastCpuTicks = ticks; lastWallMs = now
        if (prev < 0 || now <= prevMs) return Float.NaN
        val cpuS = (ticks - prev) / ticksPerSec
        return (cpuS / ((now - prevMs) / 1000f) / cores * 100f).coerceIn(0f, 100f)
    }

    /** GPU busy percent, or NaN when the phone does not let apps read it. */
    fun gpuPercent(): Float {
        if (!gpuReadable) return Float.NaN
        return try {
            File("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage").readText().trim().removeSuffix("%").trim().toFloat()
        } catch (_: Exception) { gpuReadable = false; Float.NaN }
    }
}
