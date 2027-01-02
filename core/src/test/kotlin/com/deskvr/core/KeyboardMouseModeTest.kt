package com.deskvr.core

import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.interact.GazeFocus
import com.deskvr.core.interact.HeadsetCommand
import com.deskvr.core.interact.ScreenNudge
import com.deskvr.core.render.RenderLayer
import com.deskvr.core.render.RenderPlan
import com.deskvr.core.screens.ScreenKind
import com.deskvr.core.screens.ScreenPose
import com.deskvr.core.screens.ScreenSize
import com.deskvr.core.screens.ScreenState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hand tracking off: look to choose a screen, PC keyboard shortcuts to move and resize it. */
class KeyboardMouseModeTest {
    private fun screen() = ScreenState(1, ScreenKind.PC_MONITOR, ScreenPose(0f, 0f, 1.2f), ScreenSize.fromDiagonal(27f, 16f / 9f))

    @Test fun glanceDoesNotStealFocusButASteadyLookDoes() {
        val g = GazeFocus(dwellMs = 450)
        assertNull(g.update(1, 0))
        assertNull(g.update(2, 100))      // glance to 2...
        assertNull(g.update(1, 300))      // ...and back before 450 ms
        assertNull(g.update(1, 700))      // 400 ms on 1 so far
        assertEquals(1, g.update(1, 760)) // 460 ms: 1 becomes active
        assertNull(g.update(1, 2000))     // fires once
        assertNull(g.update(null, 2100))  // looking at nothing keeps the last screen
        assertEquals(1, g.focused)
        g.sync(3)                         // focus moved by other means
        assertNull(g.update(3, 3000))
    }

    @Test fun nudgesMoveResizeAndStayInLimits() {
        val s = screen()
        val left = ScreenNudge.apply(s, HeadsetCommand.MOVE_LEFT)!!
        assertTrue(left.pose.direction.x < 0f) // turned toward the left
        assertTrue(ScreenNudge.apply(s, HeadsetCommand.MOVE_UP)!!.pose.direction.y > 0f)
        assertTrue(ScreenNudge.apply(s, HeadsetCommand.NEARER)!!.pose.distance < 1.2f)
        val bigger = ScreenNudge.apply(s, HeadsetCommand.BIGGER)!!
        assertEquals(s.size.widthIn * 1.1f, bigger.size.widthIn, 0.01f)
        assertEquals(s.size.aspect, bigger.size.aspect, 0.001f)
        var t = s
        repeat(60) { t = ScreenNudge.apply(t, HeadsetCommand.BIGGER)!! }
        assertTrue(t.size.diagonalIn <= ScreenSize.MAX_DIAGONAL_IN + 0.01f)
        repeat(60) { t = ScreenNudge.apply(t, HeadsetCommand.FURTHER)!! }
        assertTrue(t.pose.distance <= ScreenPose.MAX_DISTANCE + 1e-4f)
        assertNull(ScreenNudge.apply(s, HeadsetCommand.SELECT))
        assertEquals(HeadsetCommand.TOGGLE_HANDS, HeadsetCommand.of("toggle_hands"))
    }

    @Test fun hiddenHandsDrawNothingButStillTrack() {
        val s = DeskVrSettings(handLook = com.deskvr.core.config.HandLook.OFF)
        val layers = RenderPlan.layers(s)
        for (l in listOf(RenderLayer.GHOST_HANDS, RenderLayer.REAL_HANDS_CUTOUT, RenderLayer.VIRTUAL_HANDS,
            RenderLayer.TOUCH_RIPPLES, RenderLayer.RECENTER_RING, RenderLayer.GAZE_DOT, RenderLayer.DEBUG_POINTER)) assertFalse(l in layers)
        assertTrue(s.handsActive) // gestures still act
        assertEquals(HeadsetCommand.TOGGLE_GHOST, HeadsetCommand.of("toggle_ghost"))
    }

    @Test fun handsOffDrawsNoHandsButAGazeDot() {
        val off = RenderPlan.layers(DeskVrSettings(handTrackingEnabled = false))
        assertTrue(RenderLayer.GAZE_DOT in off)
        for (l in listOf(RenderLayer.GHOST_HANDS, RenderLayer.REAL_HANDS_CUTOUT, RenderLayer.VIRTUAL_HANDS, RenderLayer.TOUCH_RIPPLES))
            assertFalse(l in off)
        assertFalse(RenderLayer.GAZE_DOT in RenderPlan.layers(DeskVrSettings()))
    }
}
