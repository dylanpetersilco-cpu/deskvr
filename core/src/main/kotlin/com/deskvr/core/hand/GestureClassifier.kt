package com.deskvr.core.hand

import com.deskvr.core.config.GestureConfig
import kotlin.math.sqrt

/**
 * The one gesture a hand is making this frame. Exactly one is reported, so a fist can never also be
 * a pinch, and neither can be the web pose or the recenter palm.
 */
enum class HandGesture {
    /** Tracked but in no recognised pose (relaxed, half-closed, transitioning). */
    NONE,
    /** All fingers out, back of the hand toward the camera: the "reach and hover" hand. */
    OPEN,
    /** All four fingers curled into the palm: grabs windows. */
    FIST,
    /** Thumb tip on index tip with the index finger NOT tucked into the palm: clicks content. */
    PINCH,
    /** Thumb, index and pinky out, middle and ring curled ("web" pose): opens the menu. */
    WEB,
    /** Open palm facing the camera (toward your face): hold to recenter. */
    PALM,
    /** Index and middle finger out and held together, ring and pinky curled: two-finger scroll (DECISIONS 129). */
    SCROLL,
}

/**
 * Per-frame measurements of one hand, in units of palm width so they work at any distance.
 * Distances use MediaPipe's relative z as well as x/y, which keeps fingers that point away from the
 * camera (the usual "reach forward" pose) from looking curled.
 */
data class HandShape(
    /** Fingertip-to-palm-centre distance / palm scale, for index, middle, ring, pinky. On real hands (S23 + MediaPipe): ~0.1-0.55 curled, ~0.95-1.35 straight. */
    val reach: FloatArray,
    /** Thumb tip to index tip / palm scale. */
    val pinchRatio: Float,
    val thumbOut: Boolean,
    val palmFacesCamera: Boolean,
    /** Index tip to middle tip / palm scale: ~0.2-0.3 when the two fingers are held together. Large by default (apart). */
    val tipGap: Float = 9f,
) {
    val index get() = reach[0]
    val middle get() = reach[1]
    val ring get() = reach[2]
    val pinky get() = reach[3]

    override fun equals(other: Any?) = other is HandShape && reach.contentEquals(other.reach) &&
        pinchRatio == other.pinchRatio && thumbOut == other.thumbOut && palmFacesCamera == other.palmFacesCamera &&
        tipGap == other.tipGap
    override fun hashCode() = reach.contentHashCode() * 31 + pinchRatio.hashCode()
}

object HandShapes {
    private val TIPS = intArrayOf(LM.INDEX_TIP, LM.MIDDLE_TIP, LM.RING_TIP, LM.PINKY_TIP)

    /** 3D pixel distance using MediaPipe's z (in units of image width). */
    fun dist3(h: HandLandmarks, a: Int, b: Int): Float {
        val dx = h.px(a) - h.px(b); val dy = h.py(a) - h.py(b)
        val dz = (h.xyz[a * 3 + 2] - h.xyz[b * 3 + 2]) * h.imageWidth
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** Palm scale in pixels, 3D-aware: max of index-to-pinky MCP and 0.9 x wrist-to-middle MCP. */
    fun palmScale3(h: HandLandmarks): Float =
        maxOf(dist3(h, LM.INDEX_MCP, LM.PINKY_MCP), dist3(h, LM.WRIST, LM.MIDDLE_MCP) * (0.085f / 0.095f))

    fun measure(h: HandLandmarks, cfg: GestureConfig): HandShape {
        val palm = palmScale3(h).coerceAtLeast(1e-3f)
        // Palm centre in 3D (average of wrist and the four MCPs).
        val ids = intArrayOf(LM.WRIST, LM.INDEX_MCP, LM.MIDDLE_MCP, LM.RING_MCP, LM.PINKY_MCP)
        var cx = 0f; var cy = 0f; var cz = 0f
        for (i in ids) { cx += h.px(i); cy += h.py(i); cz += h.xyz[i * 3 + 2] * h.imageWidth }
        cx /= ids.size; cy /= ids.size; cz /= ids.size
        val reach = FloatArray(4) { k ->
            val t = TIPS[k]
            val dx = h.px(t) - cx; val dy = h.py(t) - cy; val dz = h.xyz[t * 3 + 2] * h.imageWidth - cz
            sqrt(dx * dx + dy * dy + dz * dz) / palm
        }
        val thumbOut = dist3(h, LM.THUMB_TIP, LM.INDEX_MCP) > cfg.thumbExtendPalmRatio * palm
        return HandShape(reach, dist3(h, LM.THUMB_TIP, LM.INDEX_TIP) / palm, thumbOut, HandGeometry.palmFacesCamera(h),
            dist3(h, LM.INDEX_TIP, LM.MIDDLE_TIP) / palm)
    }
}

/**
 * Turns [HandShape]s into one stable [HandGesture] per hand.
 *
 * Rules (thresholds in [GestureConfig], all in palm widths):
 *  - PINCH (checked first): pinch ratio below [GestureConfig.pinchCloseRatio] with the index out, or below
 *    the tighter [GestureConfig.pinchCloseCurledRatio] with the index half curled; opens above
 *    pinchOpenRatio; never with the index tucked (reach under [GestureConfig.pinchIndexMinReach]).
 *  - FIST: middle and ring below [GestureConfig.fistCurlBelow], index below fistIndexBelow, pinky below
 *    fistPinkyBelow. A held fist stays a fist until middle and ring open past fistReleaseAbove.
 * All limits come from Dylan's logged hands (RealHandThresholdsTest).
 *  - SCROLL: index and middle out and held together (tip gap under [GestureConfig.twoFingerGapMax]), ring and
 *    pinky curled. A V sign (fingers apart) is not a scroll. Checked after pinch and fist, so neither changes.
 *  - WEB: index and pinky out, middle and ring curled, thumb out.
 *  - PALM: all five out with the palm facing the camera.
 *  - OPEN: four fingers out, palm away from the camera.
 * A new gesture must hold for its debounce time before it is reported; while it settles the previous
 * gesture is kept, which stops one-frame flickers from firing anything.
 * Fists vote over the last few results, because a real fist flickers (FIST, OPEN, FIST on Dylan's phone):
 * two FISTs in the last three start a fist even with an OPEN between them, and a held fist ends only
 * after two non-fist results in a row (plus the release debounce).
 */
class GestureClassifier(var config: GestureConfig = GestureConfig()) {
    var current = HandGesture.NONE
        private set
    private var candidate = HandGesture.NONE
    private var candidateSince = -1L
    /** Last raw (undebounced) classification, for the debug view. */
    var raw = HandGesture.NONE
        private set

    /** The last three raw results, newest last (for the fist vote). */
    private val recent = ArrayDeque<HandGesture>(4)

    fun reset() { current = HandGesture.NONE; candidate = HandGesture.NONE; candidateSince = -1L; raw = HandGesture.NONE; recent.clear() }

    /** Raw per-frame classification with hysteresis around the [current] state. */
    fun classify(s: HandShape): HandGesture {
        val c = config
        val wasFist = current == HandGesture.FIST
        // A held fist stays a fist until the fingers clearly open (hysteresis).
        if (wasFist && (s.middle + s.ring) / 2f < c.fistReleaseAbove && s.index < 0.95f) return HandGesture.FIST
        // Pinch before fist: a pinch with the other fingers curled looks like a fist except for the thumb
        // touching the index (Dylan's pinches were all being read as fists).
        // Hysteresis also while a pinch is only starting (the previous raw result was a pinch): on Dylan's goggles
        // test every pinch read 0.28-0.39 for one or two samples, then 0.43+ while the fingers were still
        // together, so it never lasted the debounce and no click happened. A Schmitt trigger on the raw value
        // (close below the close threshold, open only above the open threshold) holds it.
        val wasPinch = current == HandGesture.PINCH || raw == HandGesture.PINCH
        val closeAt = if (s.index >= c.pinchIndexOpenReach) c.pinchCloseRatio else c.pinchCloseCurledRatio
        val pinchClosed = if (wasPinch) s.pinchRatio < c.pinchOpenRatio else s.pinchRatio < closeAt
        if (pinchClosed && s.index > c.pinchIndexMinReach) return HandGesture.PINCH
        val fist = s.middle < c.fistCurlBelow && s.ring < c.fistCurlBelow && s.index < c.fistIndexBelow && s.pinky < c.fistPinkyBelow
        if (fist) return HandGesture.FIST
        val ext = c.fingerOutReach
        val idx = s.index > ext; val mid = s.middle > ext; val ring = s.ring > ext; val pinky = s.pinky > ext - PINKY_SHORTER
        // Two-finger scroll. Once scrolling, the fingers may part a little and straighten a little less before it ends.
        val wasScroll = current == HandGesture.SCROLL || raw == HandGesture.SCROLL
        val outAt = if (wasScroll) ext - 0.10f else ext
        if (s.index > outAt && s.middle > outAt && s.ring < c.twoFingerCurlBelow && s.pinky < c.twoFingerCurlBelow &&
            s.tipGap < (if (wasScroll) c.twoFingerGapRelease else c.twoFingerGapMax)) return HandGesture.SCROLL
        val midCurled = s.middle < c.webCurlBelow; val ringCurled = s.ring < c.webCurlBelow
        if (idx && pinky && midCurled && ringCurled && s.thumbOut) return HandGesture.WEB
        if (idx && mid && ring && pinky) return if (s.palmFacesCamera && s.thumbOut) HandGesture.PALM else HandGesture.OPEN
        return HandGesture.NONE
    }

    private companion object {
        /** The pinky is shorter, so it reaches less far when straight. */
        const val PINKY_SHORTER = 0.08f
    }

    private fun debounceFor(g: HandGesture): Long = when (g) {
        HandGesture.FIST -> config.fistDebounceMs
        HandGesture.PINCH -> config.pinchCloseDebounceMs
        HandGesture.WEB, HandGesture.PALM -> 60L
        HandGesture.SCROLL -> config.twoFingerDebounceMs
        // Leaving a fist or pinch (to OPEN/NONE) uses the release debounce.
        HandGesture.OPEN, HandGesture.NONE -> if (current == HandGesture.FIST) config.fistReleaseDebounceMs else config.pinchOpenDebounceMs
    }

    /** Feeds one frame; returns the debounced gesture. */
    fun update(s: HandShape, timeMs: Long): HandGesture {
        val g0 = classify(s)
        raw = g0
        recent.addLast(g0); while (recent.size > 3) recent.removeFirst()
        val fists = recent.count { it == HandGesture.FIST }
        // Fist vote: a lone non-fist result never ends a held fist ...
        val g = if (current == HandGesture.FIST && g0 != HandGesture.FIST &&
            (recent.size < 2 || recent.elementAt(recent.size - 2) == HandGesture.FIST)) HandGesture.FIST else g0
        // ... and a fist that flickers still starts: 2 of the last 3 results, the newest one a fist.
        if (g == HandGesture.FIST && current != HandGesture.FIST && fists >= 2) {
            current = HandGesture.FIST; candidate = g; candidateSince = -1L; return current
        }
        if (g == current) { candidate = g; candidateSince = -1L; return current }
        if (g != candidate || candidateSince < 0) { candidate = g; candidateSince = timeMs }
        if (timeMs - candidateSince >= debounceFor(g)) {
            current = g
            candidateSince = -1L
        }
        return current
    }

    /** Hand no longer tracked. */
    fun handLost(): HandGesture { reset(); return current }
}
