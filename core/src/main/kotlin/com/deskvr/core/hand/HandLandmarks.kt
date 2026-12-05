package com.deskvr.core.hand

import com.deskvr.core.math.Vec3
import kotlin.math.hypot

/** The user's actual hand (not MediaPipe's label). */
enum class Hand { LEFT, RIGHT;
    fun other() = if (this == LEFT) RIGHT else LEFT
}

/** MediaPipe hand landmark indices. */
object LM {
    const val WRIST = 0
    const val THUMB_CMC = 1; const val THUMB_MCP = 2; const val THUMB_IP = 3; const val THUMB_TIP = 4
    const val INDEX_MCP = 5; const val INDEX_PIP = 6; const val INDEX_DIP = 7; const val INDEX_TIP = 8
    const val MIDDLE_MCP = 9; const val MIDDLE_PIP = 10; const val MIDDLE_DIP = 11; const val MIDDLE_TIP = 12
    const val RING_MCP = 13; const val RING_PIP = 14; const val RING_DIP = 15; const val RING_TIP = 16
    const val PINKY_MCP = 17; const val PINKY_PIP = 18; const val PINKY_DIP = 19; const val PINKY_TIP = 20
    const val COUNT = 21

    /** Skeleton bones for drawing. */
    val BONES = intArrayOf(
        0, 1, 1, 2, 2, 3, 3, 4,
        0, 5, 5, 6, 6, 7, 7, 8,
        5, 9, 9, 10, 10, 11, 11, 12,
        9, 13, 13, 14, 14, 15, 15, 16,
        13, 17, 0, 17, 17, 18, 18, 19, 19, 20,
    )
}

/**
 * One detected hand in the UPRIGHT, UNMIRRORED camera image.
 * x, y are normalised [0,1] (x right, y down); z is MediaPipe's relative depth.
 * [imageWidth]/[imageHeight] are the upright image size in pixels, used so that distances
 * are measured in square pixels rather than in stretched normalised units.
 */
class HandLandmarks(
    val xyz: FloatArray,
    val hand: Hand,
    val imageWidth: Int,
    val imageHeight: Int,
    val score: Float = 1f,
) {
    init { require(xyz.size == LM.COUNT * 3) }

    fun nx(i: Int) = xyz[i * 3]
    fun ny(i: Int) = xyz[i * 3 + 1]
    fun px(i: Int) = xyz[i * 3] * imageWidth
    fun py(i: Int) = xyz[i * 3 + 1] * imageHeight

    /** 2D pixel distance between landmarks. */
    fun dist(a: Int, b: Int): Float = hypot(px(a) - px(b), py(a) - py(b))

    /** Palm width in pixels: index MCP (5) to pinky MCP (17). */
    fun palmWidthPx(): Float = dist(LM.INDEX_MCP, LM.PINKY_MCP)

    /**
     * Palm scale in "palm width" pixels that is robust to the hand turning sideways:
     * the larger of palm width and (wrist to middle MCP length * 0.085/0.095).
     */
    fun palmScalePx(): Float = maxOf(palmWidthPx(), dist(LM.WRIST, LM.MIDDLE_MCP) * (0.085f / 0.095f))

    /** Centre of the palm in pixels (average of wrist and the four MCPs). */
    fun palmCenterPx(): Pair<Float, Float> {
        val ids = intArrayOf(LM.WRIST, LM.INDEX_MCP, LM.MIDDLE_MCP, LM.RING_MCP, LM.PINKY_MCP)
        var sx = 0f; var sy = 0f
        for (i in ids) { sx += px(i); sy += py(i) }
        return Pair(sx / ids.size, sy / ids.size)
    }

    fun point(i: Int) = Vec3(px(i), py(i), 0f)

    fun copy(newXyz: FloatArray = xyz.copyOf()) = HandLandmarks(newXyz, hand, imageWidth, imageHeight, score)
}
