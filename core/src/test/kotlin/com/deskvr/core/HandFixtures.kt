package com.deskvr.core

import com.deskvr.core.hand.Hand
import com.deskvr.core.hand.HandLandmarks
import com.deskvr.core.hand.LM

/**
 * Synthetic landmark fixtures in a 640x480 upright image: a RIGHT hand, palm toward the camera,
 * fingers pointing up. Values are pixels converted to normalised coordinates.
 */
object HandFixtures {
    const val W = 640
    const val H = 480

    private val mcpX = mapOf(LM.INDEX_MCP to 360f, LM.MIDDLE_MCP to 335f, LM.RING_MCP to 310f, LM.PINKY_MCP to 285f)

    fun build(
        index: Boolean, middle: Boolean, ring: Boolean, pinky: Boolean,
        thumb: Boolean, pinch: Boolean = false, hand: Hand = Hand.RIGHT,
        scale: Float = 1f, offsetX: Float = 0f,
    ): HandLandmarks {
        val p = Array(LM.COUNT) { floatArrayOf(0f, 0f) }
        p[LM.WRIST] = floatArrayOf(320f, 400f)
        fun finger(mcp: Int, extended: Boolean) {
            val x = mcpX.getValue(mcp)
            p[mcp] = floatArrayOf(x, 300f)
            if (extended) {
                p[mcp + 1] = floatArrayOf(x, 250f); p[mcp + 2] = floatArrayOf(x, 220f); p[mcp + 3] = floatArrayOf(x, 190f)
            } else {
                p[mcp + 1] = floatArrayOf(x, 262f); p[mcp + 2] = floatArrayOf(x, 285f); p[mcp + 3] = floatArrayOf(x, 312f)
            }
        }
        finger(LM.INDEX_MCP, index); finger(LM.MIDDLE_MCP, middle); finger(LM.RING_MCP, ring); finger(LM.PINKY_MCP, pinky)
        p[LM.THUMB_CMC] = floatArrayOf(370f, 380f)
        p[LM.THUMB_MCP] = floatArrayOf(395f, 350f)
        p[LM.THUMB_IP] = floatArrayOf(415f, 325f)
        p[LM.THUMB_TIP] = if (thumb) floatArrayOf(440f, 300f) else floatArrayOf(330f, 302f)
        if (pinch) {
            p[LM.INDEX_PIP] = floatArrayOf(385f, 265f); p[LM.INDEX_DIP] = floatArrayOf(400f, 262f)
            p[LM.INDEX_TIP] = floatArrayOf(412f, 270f)
            p[LM.THUMB_IP] = floatArrayOf(410f, 310f)
            p[LM.THUMB_TIP] = floatArrayOf(415f, 275f)
        }
        val xyz = FloatArray(LM.COUNT * 3)
        for (i in 0 until LM.COUNT) {
            // Optional mirror for a left hand (mirror around the wrist x).
            var x = p[i][0]
            if (hand == Hand.LEFT) x = 640f - x
            val sx = (x - 320f) * scale + 320f + offsetX
            val sy = (p[i][1] - 400f) * scale + 400f
            xyz[i * 3] = sx / W; xyz[i * 3 + 1] = sy / H; xyz[i * 3 + 2] = 0f
        }
        return HandLandmarks(xyz, hand, W, H)
    }

    fun webPose(hand: Hand = Hand.RIGHT) = build(index = true, middle = false, ring = false, pinky = true, thumb = true, hand = hand)
    fun rockOn() = build(index = true, middle = false, ring = false, pinky = true, thumb = false)
    fun openPalm(hand: Hand = Hand.RIGHT) = build(index = true, middle = true, ring = true, pinky = true, thumb = true, hand = hand)
    fun fist() = build(index = false, middle = false, ring = false, pinky = false, thumb = false)
    fun pinch() = build(index = false, middle = true, ring = true, pinky = true, thumb = true, pinch = true)
}
