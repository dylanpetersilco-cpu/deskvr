package com.deskvr.hand

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.deskvr.core.filter.HandSmoother
import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandLandmarks
import com.deskvr.core.hand.HandScanRate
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
 * MediaPipe HandLandmarker in LIVE_STREAM mode (2 hands, CPU delegate with GPU fallback, or the other way round).
 * Runs on the CameraX analysis thread + MediaPipe's own thread, throttled to [targetFps];
 * never touches the GL thread. The newest result is published through [latest].
 */
class HandTracker(private val context: Context) : ImageAnalysis.Analyzer {
    @Volatile var targetFps = 30
    /** Run the phone's hand model on the graphics chip instead of the main processor (read when it loads). */
    @Volatile var preferGpu = false
    @Volatile var filterMinCutoff = HandSmoother.DEFAULT_MIN_CUTOFF.toFloat()
    @Volatile var filterBeta = HandSmoother.DEFAULT_BETA.toFloat()
    @Volatile var filterDCutoff = HandSmoother.DEFAULT_D_CUTOFF.toFloat()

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

    /** False in keyboard-and-mouse mode: camera pictures are not looked at at all. */
    @Volatile var enabled = true
    /** Hand tracking on the PC (thin client). When it can't be used, the phone's own model takes over. */
    @Volatile var remote: RemoteHands? = null
        set(value) {
            field = value
            value?.onResult = { id, ms, dets -> onRemoteResult(id, ms, dets) }
        }
    /** Where the last result came from: "PC", "GPU", "CPU" (shown in the performance overlay and self-test). */
    @Volatile var source = "none"
        private set
    private var nextRemoteId = 1L
    /** PC answer time (ms, smoothed) and how many answers it is based on. */
    @Volatile private var remoteLatencyMs = 0f
    @Volatile private var remoteAnswers = 0
    /** Until then the phone's own model is used because the PC was slower (see [submit]). */
    @Volatile private var remoteSlowUntilMs = 0L

    private var landmarker: HandLandmarker? = null
    private var localTried = false
    private var lastSubmitMs = 0L
    private var lastTimestampMs = 0L
    private val pending = java.util.concurrent.ConcurrentHashMap<Long, FrameMeta>()
    /** One smoother per hand slot: position and finger shape each follow fast when moving, steady when still. */
    private val filters = mapOf(
        Hand.LEFT to HandSmoother(),
        Hand.RIGHT to HandSmoother(),
    )
    private var resultCount = 0
    private var resultWindowStart = 0L
    @Volatile private var closed = false

    private data class FrameMeta(val rotation: Int, val rawW: Int, val rawH: Int, val captureNs: Long, val submitMs: Long)

    /**
     * Loads the phone's own model now. With [lazy] (hand tracking on the PC) it is loaded only when the
     * PC can't track hands, so a thin-client phone never spends memory or GPU time on it.
     */
    fun start(lazy: Boolean = false) {
        if (lazy) return
        ensureLocal()
    }

    private fun ensureLocal(): HandLandmarker? {
        if (landmarker == null && !localTried) {
            localTried = true
            // The main processor first (H3): the graphics chip is already busy drawing both eyes (93% on 18 Dec),
            // and the model's runs there held up the drawing (72 -> 18 fps as hands appeared, 19-34 ms runs
            // growing to 40-70 ms). The graphics chip stays available as a setting and as the fallback.
            landmarker = if (preferGpu) create(Delegate.GPU) ?: create(Delegate.CPU)
                else create(Delegate.CPU) ?: create(Delegate.GPU)
            if (landmarker == null) lastError = "Hand tracking model failed to load (is hand_landmarker.task in assets?)"
        }
        return landmarker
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

    /** True when a new camera frame would be used now (lets the ARCore path skip copying frames for nothing). */
    fun wantsFrame(nowMs: Long = SystemClock.uptimeMillis()): Boolean =
        enabled && !closed && nowMs - lastSubmitMs >= HandScanRate.intervalMs(currentFps(nowMs))

    /** The rate the model runs at now: full while hands are about, lower when none were seen for a second (H2). */
    fun currentFps(nowMs: Long = SystemClock.uptimeMillis()): Int =
        HandScanRate.fps(targetFps, if (lastHandMs == 0L) Long.MAX_VALUE else nowMs - lastHandMs, lockedHands.isNotEmpty())

    /** When a result last contained a hand (uptime ms; 0 = not yet). */
    @Volatile private var lastHandMs = 0L

    override fun analyze(image: ImageProxy) {
        try {
            submit(image.imageInfo.rotationDegrees, image.imageInfo.timestamp) { image.toBitmap() } // RGBA_8888 -> cheap
        } finally {
            image.close()
        }
    }

    /**
     * One camera frame from either camera owner: CameraX ([analyze]) or ARCore (position tracking).
     * [rotation] turns the sensor-oriented picture upright; [makeBitmap] is only called when the frame is used.
     */
    fun submit(rotation: Int, camTs: Long, makeBitmap: () -> Bitmap) {
        try {
            val nowMs = SystemClock.uptimeMillis()
            if (!wantsFrame(nowMs)) return
            val rem = remote
            // A PC that is too slow, or whose hand link keeps failing, is left alone for 10 minutes: no
            // reconnect every few seconds. Each reconnect made the PC load its hand model again, which on
            // his laptop (11 Dec) kept the PC app so busy that video streams timed out before they started.
            if (rem != null && remoteSlowUntilMs <= nowMs && rem.failuresInARow >= 2) {
                Log.i(TAG, "PC hand tracking link failed ${rem.failuresInARow} times: using the phone's own model for 10 minutes")
                remoteSlowUntilMs = nowMs + PC_RETRY_AFTER_MS
                rem.close()
            }
            if (rem != null && nowMs >= remoteSlowUntilMs) rem.ensureConnected()
            else if (rem != null && lockedHands.isEmpty()) rem.close()
            // Still connecting to the PC (first few seconds): wait rather than load the phone's model for nothing.
            if (rem != null && rem.waiting(nowMs)) return
            // The PC only helps when it is actually faster. On 10 Dec his busy laptop took 100 ms to 5 s an
            // answer (the phone: ~33 ms at 30 a second), so hands dropped out and every grab ended "LOST".
            // A slow PC is skipped for 10 minutes (retrying every minute dropped a grab each time), then tried again.
            // Never switch back to the PC in the middle of a grab or a pinch.
            val pcSlow = nowMs < remoteSlowUntilMs || (remoteSlowUntilMs > 0L && lockedHands.isNotEmpty() && source != "PC")
            val useRemote = rem != null && !pcSlow && rem.usable(nowMs)
            val lm = if (useRemote) null else ensureLocal()
            // The phone's model couldn't load: a slow PC is still better than none.
            if (pcSlow && lm == null) { remoteSlowUntilMs = 0L; return }
            if (!useRemote && lm == null) return
            lastSubmitMs = nowMs
            val bitmap: Bitmap = makeBitmap()
            val nowRt = SystemClock.elapsedRealtimeNanos()
            // Use the camera timestamp when it is on the same clock (within 0.5 s), else estimate.
            val captureNs = if (kotlin.math.abs(nowRt - camTs) < 500_000_000L) camTs else nowRt - 25_000_000L
            if (useRemote) {
                val id = nextRemoteId++
                pending[id] = FrameMeta(rotation, bitmap.width, bitmap.height, captureNs, nowMs)
                trimPending()
                if (!rem!!.submit(id, bitmap)) pending.remove(id)
                return
            }
            lm!!
            // MediaPipe requires strictly increasing timestamps.
            val ts = maxOf(nowMs, lastTimestampMs + 1)
            lastTimestampMs = ts
            pending[-ts] = FrameMeta(rotation, bitmap.width, bitmap.height, captureNs, nowMs) // local ids are negative
            trimPending()
            lm.detectAsync(BitmapImageBuilder(bitmap).build(), ts)
        } catch (e: Throwable) {
            lastError = e.message
            Log.w(TAG, "analyze failed", e)
        }
    }

    private fun trimPending() {
        // Oldest first by when they were sent. (Not by id: PC ids are small counters and phone ids are
        // -timestamp, so sorting by size dropped the newest PC frame whenever both kinds were waiting.)
        if (pending.size > 8) pending.entries.sortedBy { it.value.submitMs }.take(pending.size - 8).forEach { pending.remove(it.key) }
    }

    private fun onResult(result: HandLandmarkerResult) {
        val meta = pending.remove(-result.timestampMs()) ?: return
        val all = result.landmarks()
        val handedness = result.handedness()
        val dets = ArrayList<RemoteHands.Det>(2)
        for (i in all.indices) {
            val points = all[i]
            if (points.size < LM.COUNT) continue
            val xyz = FloatArray(LM.COUNT * 3)
            for (j in 0 until LM.COUNT) {
                xyz[j * 3] = points[j].x(); xyz[j * 3 + 1] = points[j].y(); xyz[j * 3 + 2] = points[j].z()
            }
            val cat = handedness.getOrNull(i)?.firstOrNull()
            dets += RemoteHands.Det(xyz, cat?.categoryName() ?: "Right", cat?.score() ?: 1f)
        }
        source = delegateName
        deliver(meta, dets, SystemClock.uptimeMillis() - meta.submitMs)
    }

    private fun onRemoteResult(id: Long, @Suppress("UNUSED_PARAMETER") pcMs: Long, dets: List<RemoteHands.Det>) {
        val meta = pending.remove(id) ?: return
        val now = SystemClock.uptimeMillis()
        val latency = now - meta.submitMs
        remoteLatencyMs = if (remoteAnswers == 0) latency.toFloat() else remoteLatencyMs + (latency - remoteLatencyMs) * 0.15f
        remoteAnswers++
        if (remoteAnswers >= 10 && remoteLatencyMs > PC_TOO_SLOW_MS && localTried.not().or(landmarker != null)) {
            Log.i(TAG, "PC hand tracking too slow (%.0f ms an answer): using the phone's own model for 10 minutes".format(remoteLatencyMs))
            remoteSlowUntilMs = now + PC_RETRY_AFTER_MS
            remoteAnswers = 0
            remote?.close()
        }
        source = "PC"
        deliver(meta, dets, latency)
    }

    /** Same path for the phone's own model and the PC's: rotate upright, keep hand identity, smooth, publish. */
    @Synchronized
    private fun deliver(meta: FrameMeta, found: List<RemoteHands.Det>, latencyMs: Long) {
        if (!enabled) return
        val (uw, uh) = ImageMapping.uprightSize(meta.rawW, meta.rawH, meta.rotation)
        val tSec = meta.captureNs / 1e9
        // Raw detections in upright, unmirrored image coordinates.
        val raws = ArrayList<Pair<FloatArray, RemoteHands.Det>>(2)
        for (d in found) {
            val xyz = d.xyz.copyOf()
            ImageMapping.landmarksToUpright(xyz, meta.rotation, mirrored = false)
            raws += xyz to d
        }
        // Keep each physical hand in its slot by position continuity; labels only break ties.
        val dets = raws.map { (xyz, cat) ->
            val label = Handedness.actualHand(cat.label, imageMirrored = false)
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
            f.minCutoff = filterMinCutoff.toDouble(); f.beta = filterBeta.toDouble(); f.dCutoff = filterDCutoff.toDouble()
            f.filter(xyz, tSec, uw, uh)
            hands += HandLandmarks(xyz, slot, uw, uh, cat.score)
        }
        if (hands.isNotEmpty()) { framesWithHands++; lastHandMs = SystemClock.uptimeMillis() }
        // A hand missing from one result keeps its smoothing (restarting from a raw sample made it jump);
        // it is forgotten after a real gap (HandSmoother.keepThroughGapMs).
        for (h in Hand.entries) if (h !in seen) filters.getValue(h).missing(tSec)
        latest.set(HandFrame(hands, meta.captureNs, latencyMs, uw, uh))

        resultCount++
        val now = SystemClock.uptimeMillis()
        if (resultWindowStart == 0L) resultWindowStart = now
        if (now - resultWindowStart >= 1000) { resultFps = resultCount * 1000f / (now - resultWindowStart); resultCount = 0; resultWindowStart = now }
    }

    companion object {
        private const val TAG = "DeskVR-Hands"
        /** Slower than this (smoothed) and the phone's own model (~33 ms on an S23) is better. */
        private const val PC_TOO_SLOW_MS = 90f
        private const val PC_RETRY_AFTER_MS = 600_000L
    }
}
