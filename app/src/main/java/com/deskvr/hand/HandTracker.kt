package com.deskvr.hand

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.deskvr.core.filter.LandmarkFilter
import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandLandmarks
import com.deskvr.core.hand.HandTrackAssigner
import com.deskvr.core.hand.Handedness
import com.deskvr.core.hand.ImageMapping
import com.deskvr.core.hand.LM
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.atomic.AtomicReference

/** One batch of detected hands for a camera frame (upright, unmirrored, One-Euro filtered). */
class HandFrame(
    val hands: List<HandLandmarks>,
    /** Capture time on the elapsedRealtimeNanos clock. */
    val captureNs: Long,
    val inferenceMs: Long,
    val width: Int,
    val height: Int,
)

/**
 * MediaPipe HandLandmarker in LIVE_STREAM mode (2 hands, GPU delegate with CPU fallback).
 * Runs on the CameraX analysis thread + MediaPipe's own thread, throttled to [targetFps];
 * never touches the GL thread. The newest result is published through [latest].
 */
class HandTracker(private val context: Context) : ImageAnalysis.Analyzer {
    @Volatile var targetFps = 30
    @Volatile var filterMinCutoff = 1.5f
    @Volatile var filterBeta = 0.02f
    @Volatile var filterDCutoff = 1.0f

    val latest = AtomicReference<HandFrame?>(null)
    @Volatile var delegateName = "none"
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var resultFps = 0f
        private set
    /** Hands currently holding something (set by the renderer): their identity never flips. */
    @Volatile var lockedHands: Set<Hand> = emptySet()
    /** Frames where a hand was found (for the self-test). */
    @Volatile var framesWithHands = 0L
        private set
    private val assigner = HandTrackAssigner()

    private var landmarker: HandLandmarker? = null
    private var lastSubmitMs = 0L
    private var lastTimestampMs = 0L
    private val pending = java.util.concurrent.ConcurrentHashMap<Long, FrameMeta>()
    private val filters = mapOf(
        Hand.LEFT to LandmarkFilter(1.5, 0.02, 1.0),
        Hand.RIGHT to LandmarkFilter(1.5, 0.02, 1.0),
    )
    private var resultCount = 0
    private var resultWindowStart = 0L
    @Volatile private var closed = false

    private data class FrameMeta(val rotation: Int, val rawW: Int, val rawH: Int, val captureNs: Long, val submitMs: Long)

    fun start() {
        landmarker = create(Delegate.GPU) ?: create(Delegate.CPU)
        if (landmarker == null) lastError = "Hand tracking model failed to load (is hand_landmarker.task in assets?)"
    }

    private fun create(delegate: Delegate): HandLandmarker? = try {
        val base = BaseOptions.builder()
            .setModelAssetPath("hand_landmarker.task")
            .setDelegate(delegate)
            .build()
        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.LIVE_STREAM)
            .setNumHands(2)
            .setMinHandDetectionConfidence(0.5f)
            .setMinHandPresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setResultListener { result, _ -> onResult(result) }
            .setErrorListener { e -> lastError = e.message; Log.e(TAG, "MediaPipe error", e) }
            .build()
        HandLandmarker.createFromOptions(context, options).also {
            delegateName = delegate.name
            Log.i(TAG, "HandLandmarker created with $delegate delegate")
        }
    } catch (e: Throwable) {
        Log.w(TAG, "HandLandmarker with $delegate failed: ${e.message}")
        null
    }

    fun close() {
        closed = true
        try { landmarker?.close() } catch (_: Throwable) {}
        landmarker = null
    }

    override fun analyze(image: ImageProxy) {
        try {
            val lm = landmarker
            val nowMs = SystemClock.uptimeMillis()
            val interval = 1000L / targetFps.coerceIn(1, 60)
            if (lm == null || closed || nowMs - lastSubmitMs < interval) return
            lastSubmitMs = nowMs
            val bitmap: Bitmap = image.toBitmap() // RGBA_8888 output format -> cheap
            val rotation = image.imageInfo.rotationDegrees
            val nowRt = SystemClock.elapsedRealtimeNanos()
            val camTs = image.imageInfo.timestamp
            // Use the camera timestamp when it is on the same clock (within 0.5 s), else estimate.
            val captureNs = if (kotlin.math.abs(nowRt - camTs) < 500_000_000L) camTs else nowRt - 25_000_000L
            // MediaPipe requires strictly increasing timestamps.
            val ts = maxOf(nowMs, lastTimestampMs + 1)
            lastTimestampMs = ts
            pending[ts] = FrameMeta(rotation, bitmap.width, bitmap.height, captureNs, nowMs)
            if (pending.size > 8) pending.keys.sorted().take(pending.size - 8).forEach { pending.remove(it) }
            lm.detectAsync(BitmapImageBuilder(bitmap).build(), ts)
        } catch (e: Throwable) {
            lastError = e.message
            Log.w(TAG, "analyze failed", e)
        } finally {
            image.close()
        }
    }

    private fun onResult(result: HandLandmarkerResult) {
        val meta = pending.remove(result.timestampMs()) ?: return
        val (uw, uh) = ImageMapping.uprightSize(meta.rawW, meta.rawH, meta.rotation)
        val tSec = meta.captureNs / 1e9
        val all = result.landmarks()
        val handedness = result.handedness()
        // Raw detections in upright, unmirrored image coordinates.
        val raws = ArrayList<Pair<FloatArray, com.google.mediapipe.tasks.components.containers.Category?>>(2)
        for (i in all.indices) {
            val points = all[i]
            if (points.size < LM.COUNT) continue
            val xyz = FloatArray(LM.COUNT * 3)
            for (j in 0 until LM.COUNT) {
                xyz[j * 3] = points[j].x(); xyz[j * 3 + 1] = points[j].y(); xyz[j * 3 + 2] = points[j].z()
            }
            ImageMapping.landmarksToUpright(xyz, meta.rotation, mirrored = false)
            raws += xyz to handedness.getOrNull(i)?.firstOrNull()
        }
        // Keep each physical hand in its slot by position continuity; labels only break ties.
        val dets = raws.map { (xyz, cat) ->
            val label = Handedness.actualHand(cat?.categoryName() ?: "Right", imageMirrored = false)
            val cx = (xyz[LM.WRIST * 3] + xyz[LM.MIDDLE_MCP * 3]) / 2f
            val cy = (xyz[LM.WRIST * 3 + 1] + xyz[LM.MIDDLE_MCP * 3 + 1]) / 2f
            HandTrackAssigner.Detection(cx, cy, label)
        }
        val slots = assigner.assign(dets, meta.captureNs / 1_000_000L, lockedHands)
        val hands = ArrayList<HandLandmarks>(2)
        val seen = HashSet<Hand>()
        for ((i, slot) in slots.withIndex()) {
            val (xyz, cat) = raws[i]
            seen += slot
            val f = filters.getValue(slot)
            f.configure(filterMinCutoff.toDouble(), filterBeta.toDouble(), filterDCutoff.toDouble())
            f.filter(xyz, tSec)
            hands += HandLandmarks(xyz, slot, uw, uh, cat?.score() ?: 1f)
        }
        if (hands.isNotEmpty()) framesWithHands++
        for (h in Hand.entries) if (h !in seen) filters.getValue(h).reset()
        latest.set(HandFrame(hands, meta.captureNs, SystemClock.uptimeMillis() - meta.submitMs, uw, uh))

        resultCount++
        val now = SystemClock.uptimeMillis()
        if (resultWindowStart == 0L) resultWindowStart = now
        if (now - resultWindowStart >= 1000) { resultFps = resultCount * 1000f / (now - resultWindowStart); resultCount = 0; resultWindowStart = now }
    }

    companion object { private const val TAG = "DeskVR-Hands" }
}
