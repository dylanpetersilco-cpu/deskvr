package com.deskvr.core.render

import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.config.HandLook

/**
 * What the VR renderer draws for each eye, in order (back to front). The renderer walks this list,
 * so tests can check the default experience: no ray, no cursor, nothing mouse-like.
 */
enum class RenderLayer {
    /** Dark "void" behind everything (passthrough off or translucent). */
    VOID,
    /** Live camera image, head-locked. */
    PASSTHROUGH,
    /** The floating screens. */
    SCREENS,
    /** Hover glow and lift on the window a hand is over. */
    HOVER_GLOW,
    /** Glass UI: dock, panels, keyboard, menu, toasts. */
    GLASS_UI,
    /** Translucent glow hands (soft skeleton + fingertip glows). */
    VIRTUAL_HANDS,
    /** Animated hands: a rendered 3D hand from the tracked joints, no camera pixels (DECISIONS 123). */
    ANIMATED_HANDS,
    /** Ghost hands: white see-through silhouettes with a bright outline, above the virtual content. */
    GHOST_HANDS,
    /** Real hands: passthrough pixels inside the hand mask, above the virtual content. */
    REAL_HANDS_CUTOUT,
    /** Ripple where a pinch touched (feedback effect, not a cursor). */
    TOUCH_RIPPLES,
    /** Recenter progress ring around an open palm. */
    RECENTER_RING,
    /** Keyboard-and-mouse mode only: a small dot at the centre of view (what "select" acts on). */
    GAZE_DOT,
    /** Advanced debug only: a pointer line from the fingertip. Never in the default plan. */
    DEBUG_POINTER,
}

object RenderPlan {
    /**
     * [inEnvironment]: a virtual place is showing instead of your room. Then no camera pixels may appear
     * around your hand (Dylan, 17 Dec: "I should see my hand and nothing else"), so the looks that cut the
     * camera picture of your hand (Ghost, Real, Both) are drawn as the animated hand instead.
     */
    fun layers(s: DeskVrSettings, inEnvironment: Boolean = false): List<RenderLayer> = buildList {
        add(RenderLayer.VOID)
        add(RenderLayer.PASSTHROUGH)
        add(RenderLayer.SCREENS)
        if (s.hoverGlow) add(RenderLayer.HOVER_GLOW)
        add(RenderLayer.GLASS_UI)
        val hands = s.handsActive
        if (hands && (s.handLook == HandLook.VIRTUAL || s.handLook == HandLook.BOTH)) add(RenderLayer.VIRTUAL_HANDS)
        val cameraLook = s.handLook == HandLook.GHOST || s.handLook == HandLook.REAL || s.handLook == HandLook.BOTH
        if (hands && (s.handLook == HandLook.ANIMATED || (inEnvironment && cameraLook))) add(RenderLayer.ANIMATED_HANDS)
        else {
            if (hands && s.handLook == HandLook.GHOST) add(RenderLayer.GHOST_HANDS)
            if (hands && (s.handLook == HandLook.REAL || s.handLook == HandLook.BOTH)) add(RenderLayer.REAL_HANDS_CUTOUT)
        }
        // Hand look "Off": tracking and gestures still work, but nothing at all is drawn where your hands are.
        val visible = hands && s.handLook != HandLook.OFF
        if (visible) add(RenderLayer.TOUCH_RIPPLES)
        if (visible) add(RenderLayer.RECENTER_RING)
        // Keyboard-and-mouse mode: a small dot where you look, to aim the "select" key.
        if (!hands) add(RenderLayer.GAZE_DOT)
        if (s.debugShowPointer) add(RenderLayer.DEBUG_POINTER)
    }

    /** Layers that would look like a mouse pointer. None of them may be on by default. */
    val POINTER_LIKE = setOf(RenderLayer.DEBUG_POINTER)
}
