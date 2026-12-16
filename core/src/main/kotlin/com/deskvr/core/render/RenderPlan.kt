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
    fun layers(s: DeskVrSettings): List<RenderLayer> = buildList {
        add(RenderLayer.VOID)
        add(RenderLayer.PASSTHROUGH)
        add(RenderLayer.SCREENS)
        if (s.hoverGlow) add(RenderLayer.HOVER_GLOW)
        add(RenderLayer.GLASS_UI)
        val hands = s.handsActive
        if (hands && (s.handLook == HandLook.VIRTUAL || s.handLook == HandLook.BOTH)) add(RenderLayer.VIRTUAL_HANDS)
        if (hands && s.handLook == HandLook.GHOST) add(RenderLayer.GHOST_HANDS)
        if (hands && (s.handLook == HandLook.REAL || s.handLook == HandLook.BOTH)) add(RenderLayer.REAL_HANDS_CUTOUT)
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
