package com.deskvr.perf

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.util.Log

/**
 * What the phone's hardware H.264 decoder says it can sustain, so the PC-screen decode budget comes
 * from the phone instead of a guess. Sources, best first:
 *  1. "achievable frame rates": numbers the phone maker measured on this model and ships with the
 *     system (media_codecs_performance.xml); the lower end of the range is used.
 *  2. Performance points (Android 12+): the rates the decoder is certified for.
 *  3. The decoder's spec limits for 1080p (not measured; marked as such).
 */
object DecoderCapability {
    data class Result(
        val decoder: String,
        /** Decoded pixels per second the decoder sustains, by the [source] below. */
        val pixelsPerSec: Long,
        val source: String,
        val supports4k: Boolean,
        val maxInstances: Int,
    ) {
        fun describe(): String = "$decoder: ${pixelsPerSec / 1_000_000} Mpix/s ($source), " +
            "4K ${if (supports4k) "yes" else "no"}, up to $maxInstances streams"
    }

    @Volatile private var cached: Result? = null
    @Volatile private var probed = false

    fun avc(): Result? {
        if (probed) return cached
        cached = try { probe() } catch (e: Exception) { Log.w(TAG, "Decoder probe failed: ${e.message}"); null }
        probed = true
        Log.i(TAG, "H.264 decoder: ${cached?.describe() ?: "unknown"}")
        return cached
    }

    private fun probe(): Result? {
        var best: Result? = null
        for (info in MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos) {
            if (info.isEncoder) continue
            if (info.supportedTypes.none { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }) continue
            if (Build.VERSION.SDK_INT >= 29 && (info.isSoftwareOnly || !info.isHardwareAccelerated)) continue
            val caps = info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val r = rate(info, caps) ?: continue
            if (best == null || r.pixelsPerSec > best.pixelsPerSec) best = r
        }
        return best
    }

    private fun rate(info: MediaCodecInfo, caps: MediaCodecInfo.CodecCapabilities): Result? {
        val vc = caps.videoCapabilities ?: return null
        val sizes = listOf(3840 to 2160, 2560 to 1440, 1920 to 1080)
        val supports4k = vc.isSizeSupported(3840, 2160)
        var px = 0L
        var source = ""
        for ((w, h) in sizes) {
            if (!vc.isSizeSupported(w, h)) continue
            val ach = try { vc.getAchievableFrameRatesFor(w, h) } catch (_: Exception) { null } ?: continue
            val r = (w.toLong() * h * ach.lower).toLong()
            if (r > px) { px = r; source = "maker-measured ${w}x$h at ${ach.lower.toInt()}-${ach.upper.toInt()} fps" }
        }
        if (px == 0L && Build.VERSION.SDK_INT >= 29) {
            // PerformancePoint has no public getters; ask which standard rates the certified points cover.
            val points = vc.supportedPerformancePoints.orEmpty()
            for ((w, h, fps) in STANDARD_POINTS) {
                val want = MediaCodecInfo.VideoCapabilities.PerformancePoint(w, h, fps)
                if (points.any { it.covers(want) }) {
                    val r = w.toLong() * h * fps
                    if (r > px) { px = r; source = "certified performance point ${w}x$h at $fps fps" }
                }
            }
        }
        if (px == 0L && vc.isSizeSupported(1920, 1080)) {
            val fr = vc.getSupportedFrameRatesFor(1920, 1080)
            px = (1920L * 1080 * fr.upper).toLong()
            source = "spec limit 1080p at ${fr.upper.toInt()} fps (not measured)"
        }
        if (px == 0L) return null
        return Result(info.name, px, source, supports4k, caps.maxSupportedInstances)
    }

    private val STANDARD_POINTS = listOf(
        Triple(3840, 2160, 120), Triple(3840, 2160, 60), Triple(3840, 2160, 30),
        Triple(2560, 1440, 120), Triple(2560, 1440, 60),
        Triple(1920, 1080, 240), Triple(1920, 1080, 120), Triple(1920, 1080, 60), Triple(1920, 1080, 30),
    )
    private const val TAG = "DeskVR-Decoder"
}
