package com.deskvr.core

import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.config.GestureConfig
import com.deskvr.core.config.HandLook
import com.deskvr.core.hand.GestureClassifier
import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandGesture
import com.deskvr.core.hand.HandLandmarks
import com.deskvr.core.hand.HandMaskBuilder
import com.deskvr.core.hand.HandShapes
import com.deskvr.core.hand.HandTrackAssigner
import com.deskvr.core.hand.LM
import com.deskvr.core.render.RenderLayer
import com.deskvr.core.render.RenderPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Landmark-fixture tests for the gesture classifier, hand identity and the hand mask. */
class DirectTouchTest {
    private val cfg = GestureConfig()

    private fun gesture(h: HandLandmarks): HandGesture = GestureClassifier(cfg).classify(HandShapes.measure(h, cfg))

    /** Back of the hand toward the camera (what the camera sees when you reach for a window). */
    private fun backOfHand(): HandLandmarks {
        val mirrored = HandFixtures.build(index = true, middle = true, ring = true, pinky = true, thumb = true, hand = Hand.LEFT)
        return HandLandmarks(mirrored.xyz, Hand.RIGHT, mirrored.imageWidth, mirrored.imageHeight)
    }

    /** Open hand reaching forward: fingers point away from the camera, so they look short in 2D but z says they're out. */
    private fun reachingForward(): HandLandmarks {
        val h = backOfHand()
        val xyz = h.xyz.copyOf()
        for (tip in intArrayOf(LM.INDEX_TIP, LM.MIDDLE_TIP, LM.RING_TIP, LM.PINKY_TIP)) {
            xyz[tip * 3 + 1] = 270f / HandFixtures.H
            xyz[tip * 3 + 2] = 0.2f
            xyz[(tip - 1) * 3 + 1] = 280f / HandFixtures.H
            xyz[(tip - 1) * 3 + 2] = 0.13f
        }
        return HandLandmarks(xyz, Hand.RIGHT, h.imageWidth, h.imageHeight)
    }

    @Test fun classifiesFistOpenPinchWebAndPalm() {
        assertEquals(HandGesture.FIST, gesture(HandFixtures.fist()))
        assertEquals(HandGesture.PINCH, gesture(HandFixtures.pinch()))
        assertEquals(HandGesture.WEB, gesture(HandFixtures.webPose()))
        assertEquals(HandGesture.PALM, gesture(HandFixtures.openPalm()))
        assertEquals(HandGesture.OPEN, gesture(backOfHand()))
    }

    @Test fun reachingForwardIsOpenNotFist() {
        assertEquals(HandGesture.OPEN, gesture(reachingForward()))
    }

    @Test fun fistWithThumbOnIndexIsNeverAPinch() {
        // Thumb squeezed onto the curled index finger: pinch distance is tiny, but it's a fist.
        val f = HandFixtures.fist()
        val xyz = f.xyz.copyOf()
        xyz[LM.THUMB_TIP * 3] = xyz[LM.INDEX_TIP * 3] + 0.004f
        xyz[LM.THUMB_TIP * 3 + 1] = xyz[LM.INDEX_TIP * 3 + 1]
        val g = gesture(HandLandmarks(xyz, Hand.RIGHT, f.imageWidth, f.imageHeight))
        assertEquals(HandGesture.FIST, g)
    }

    @Test fun webPoseAndPalmAreNotGrabsOrClicks() {
        for (h in listOf(HandFixtures.webPose(), HandFixtures.openPalm())) {
            val g = gesture(h)
            assertTrue(g != HandGesture.FIST && g != HandGesture.PINCH)
        }
        assertEquals(HandGesture.NONE, gesture(HandFixtures.rockOn()))
    }

    @Test fun oneFrameFlickerDoesNotChangeGesture() {
        val c = GestureClassifier(cfg)
        val open = HandShapes.measure(backOfHand(), cfg)
        val fist = HandShapes.measure(HandFixtures.fist(), cfg)
        var t = 0L
        repeat(5) { c.update(open, t); t += 33 }
        assertEquals(HandGesture.OPEN, c.current)
        // One noisy fist frame.
        c.update(fist, t); t += 33
        c.update(open, t); t += 33
        assertEquals(HandGesture.OPEN, c.current)
        // A real fist (held past the debounce) is reported.
        repeat(3) { c.update(fist, t); t += 40 }
        assertEquals(HandGesture.FIST, c.current)
    }

    @Test fun fistHasHysteresis() {
        val c = GestureClassifier(cfg)
        val fist = HandShapes.measure(HandFixtures.fist(), cfg)
        var t = 0L
        repeat(4) { c.update(fist, t); t += 40 }
        assertEquals(HandGesture.FIST, c.current)
        // Fingers relax a little (reach 1.1: above the close threshold, below release): still a fist.
        val relaxed = fist.copy(reach = floatArrayOf(1.1f, 1.1f, 1.1f, 1.2f))
        repeat(4) { c.update(relaxed, t); t += 40 }
        assertEquals(HandGesture.FIST, c.current)
    }

    // ------------------------------------------------------------------ hand identity

    @Test fun labelFlipDoesNotSwapHands() {
        val a = HandTrackAssigner()
        var t = 0L
        val left = HandTrackAssigner.Detection(0.3f, 0.6f, Hand.LEFT)
        val right = HandTrackAssigner.Detection(0.7f, 0.6f, Hand.RIGHT)
        assertEquals(listOf(Hand.LEFT, Hand.RIGHT), a.assign(listOf(left, right), t)); t += 33
        // MediaPipe flips both labels for a frame: positions keep the identities.
        val flipped = a.assign(listOf(left.copy(label = Hand.RIGHT, x = 0.31f), right.copy(label = Hand.LEFT, x = 0.69f)), t); t += 33
        assertEquals(listOf(Hand.LEFT, Hand.RIGHT), flipped)
    }

    @Test fun singleHandKeepsItsSlotWhileHolding() {
        val a = HandTrackAssigner()
        var t = 0L
        a.assign(listOf(HandTrackAssigner.Detection(0.6f, 0.6f, Hand.RIGHT)), t)
        // Label says LEFT for a whole second while the hand holds a window: still RIGHT.
        repeat(30) {
            t += 33
            val out = a.assign(listOf(HandTrackAssigner.Detection(0.6f + it * 0.002f, 0.6f, Hand.LEFT)), t, locked = setOf(Hand.RIGHT))
            assertEquals(Hand.RIGHT, out[0])
        }
    }

    @Test fun persistentLabelDisagreementEventuallyRelabelsWhenFree() {
        val a = HandTrackAssigner(relabelAfterMs = 300)
        var t = 0L
        a.assign(listOf(HandTrackAssigner.Detection(0.6f, 0.6f, Hand.RIGHT)), t)
        var last = Hand.RIGHT
        repeat(20) { t += 33; last = a.assign(listOf(HandTrackAssigner.Detection(0.6f, 0.6f, Hand.LEFT)), t)[0] }
        assertEquals(Hand.LEFT, last)
    }

    // ------------------------------------------------------------------ hand mask

    @Test fun handMaskCoversFingersAndPalmButNotBackground() {
        val h = HandFixtures.openPalm()
        val aspect = HandFixtures.W.toFloat() / HandFixtures.H
        val m = HandMaskBuilder.build(h, aspect)
        fun cov(i: Int) = m.coverage(h.nx(i) * aspect, 1f - h.ny(i))
        for (tip in intArrayOf(LM.THUMB_TIP, LM.INDEX_TIP, LM.MIDDLE_TIP, LM.RING_TIP, LM.PINKY_TIP, LM.WRIST)) assertTrue("tip $tip", cov(tip) > 0.9f)
        val (pcx, pcy) = h.palmCenterPx()
        assertTrue(m.coverage(pcx / HandFixtures.W * aspect, 1f - pcy / HandFixtures.H) > 0.99f)
        // Far away from the hand: nothing.
        assertEquals(0f, m.coverage(0.05f, 0.95f), 1e-6f)
        // Between two extended fingers near the tips there is a gap.
        val gapX = (h.nx(LM.INDEX_TIP) + h.nx(LM.MIDDLE_TIP)) / 2f * aspect
        assertTrue(m.coverage(gapX, 1f - h.ny(LM.INDEX_TIP)) < 0.6f)
    }

    @Test fun ghostHandIsSeeThroughWithABrightOutline() {
        val h = HandFixtures.openPalm()
        val aspect = HandFixtures.W.toFloat() / HandFixtures.H
        val m = HandMaskBuilder.build(h, aspect, size = HandMaskBuilder.GHOST_SIZE, softness = HandMaskBuilder.GHOST_SOFTNESS)
        val fill = DeskVrSettings().ghostHandOpacity
        val (pcx, pcy) = h.palmCenterPx()
        val px = pcx / HandFixtures.W * aspect; val py = 1f - pcy / HandFixtures.H
        val inside = m.ghostAlpha(px, py, fill)
        // Inside: see-through, not solid and not invisible.
        assertTrue("inside $inside", inside in 0.2f..0.6f)
        // Walk from the palm centre straight left until we leave the hand: the outline is brighter than the inside.
        var x = px; var peak = 0f
        while (x > 0f && m.distance(x, py) < 0f) { peak = maxOf(peak, m.ghostAlpha(x, py, fill)); x -= 0.0005f }
        peak = maxOf(peak, m.ghostAlpha(x, py, fill))
        assertTrue("outline $peak vs inside $inside", peak > inside + 0.3f)
        // Background: nothing.
        assertEquals(0f, m.ghostAlpha(0.05f, 0.95f, fill), 1e-6f)
        // Opacity 0 still leaves a visible outline.
        assertTrue(m.ghostAlpha(px, py, 0f) < 0.05f)
        x = px; peak = 0f
        while (x > 0f && m.distance(x, py) < m.feather) { peak = maxOf(peak, m.ghostAlpha(x, py, 0f)); x -= 0.0005f }
        assertTrue(peak > 0.5f)
    }

    @Test fun ghostHandShowsFingerLinesInAFist() {
        val aspect = HandFixtures.W.toFloat() / HandFixtures.H
        val fist = HandFixtures.build(false, false, false, false, false)
        val m = HandMaskBuilder.build(fist, aspect, size = HandMaskBuilder.GHOST_SIZE, softness = HandMaskBuilder.GHOST_SOFTNESS)
        // Somewhere deep inside the fist the alpha must rise above the plain fill (a finger line).
        val b = m.bounds()
        var maxInside = 0f; var minInside = 1f
        var y = b[1]
        while (y < b[3]) {
            var x = b[0]
            while (x < b[2]) {
                if (m.distance(x, y) < -m.ghostRimWidth * 1.5f) {
                    val a = m.ghostAlpha(x, y, 0.3f); maxInside = maxOf(maxInside, a); minInside = minOf(minInside, a)
                }
                x += 0.002f
            }
            y += 0.002f
        }
        assertTrue("inside alpha $minInside..$maxInside", maxInside > minInside + 0.1f)
    }

    @Test fun handMaskScalesWithPalmAndSettings() {
        val aspect = HandFixtures.W.toFloat() / HandFixtures.H
        val small = HandMaskBuilder.build(HandFixtures.openPalm(), aspect)
        val big = HandMaskBuilder.build(HandFixtures.build(true, true, true, true, true, scale = 2f), aspect)
        assertEquals(2f, big.capsules[4] / small.capsules[4], 0.05f)
        val thick = HandMaskBuilder.build(HandFixtures.openPalm(), aspect, size = 1.5f)
        assertEquals(1.5f, thick.capsules[4] / small.capsules[4], 0.01f)
        val soft = HandMaskBuilder.build(HandFixtures.openPalm(), aspect, softness = 1f)
        val hard = HandMaskBuilder.build(HandFixtures.openPalm(), aspect, softness = 0f)
        assertTrue(soft.feather > hard.feather * 3f)
        assertTrue(small.capsuleCount <= HandMaskBuilder.MAX_CAPSULES)
    }

    @Test fun handMaskBoundsContainEveryCoveredPoint() {
        val aspect = HandFixtures.W.toFloat() / HandFixtures.H
        val m = HandMaskBuilder.build(HandFixtures.openPalm(), aspect)
        val b = m.bounds()
        var inside = 0
        for (ix in 0..80) for (iy in 0..80) {
            val x = ix / 80f * aspect; val y = iy / 80f
            if (m.coverage(x, y) > 0.001f) {
                inside++
                assertTrue(x >= b[0] && x <= b[2] && y >= b[1] && y <= b[3])
            }
        }
        assertTrue(inside > 20)
        // The rectangle is much smaller than the whole image (only the hand is redrawn).
        assertTrue((b[2] - b[0]) * (b[3] - b[1]) < aspect * 0.6f)
    }

    @Test fun palmPolygonIsCounterClockwise() {
        val aspect = HandFixtures.W.toFloat() / HandFixtures.H
        val m = HandMaskBuilder.build(HandFixtures.openPalm(), aspect)
        var area = 0f
        for (i in 0 until m.palmCount) {
            val j = (i + 1) % m.palmCount
            area += m.palm[i * 2] * m.palm[j * 2 + 1] - m.palm[j * 2] * m.palm[i * 2 + 1]
        }
        assertTrue(area > 0f)
    }

    // ------------------------------------------------------------------ no pointer in the default render path

    @Test fun defaultRenderPlanHasNoPointerOrCursor() {
        val layers = RenderPlan.layers(DeskVrSettings())
        assertTrue(layers.none { it in RenderPlan.POINTER_LIKE })
        // Default look: ghost hands (white, see-through, outlined), not the camera cut-out.
        assertTrue(RenderLayer.GHOST_HANDS in layers)
        assertFalse(RenderLayer.REAL_HANDS_CUTOUT in layers)
        assertTrue(RenderLayer.REAL_HANDS_CUTOUT in RenderPlan.layers(DeskVrSettings(handLook = HandLook.REAL)))
        assertTrue(RenderLayer.DEBUG_POINTER in RenderPlan.layers(DeskVrSettings(debugShowPointer = true)))
        assertFalse(RenderLayer.VIRTUAL_HANDS in layers)
        assertTrue(RenderLayer.VIRTUAL_HANDS in RenderPlan.layers(DeskVrSettings(handLook = HandLook.VIRTUAL)))
    }

    @Test fun vrRenderSourcesContainNoRayOrCursorDrawing() {
        val root = System.getProperty("deskvr.appSrc")?.let(::File) ?: return
        if (!root.exists()) return
        val vr = root.walkTopDown().filter { it.isFile && it.extension == "kt" && ("/vr/" in it.path || "/ui/glass/" in it.path) }.toList()
        assertTrue(vr.isNotEmpty())
        val banned = listOf("composePointers", "cursorRing", "cursorDot", "rayWidth", "TC.cursor", "drawRay(", "PointerRay")
        for (f in vr) {
            val text = f.readText()
            for (b in banned) assertFalse("${f.name} still uses $b", b in text)
        }
    }
}
