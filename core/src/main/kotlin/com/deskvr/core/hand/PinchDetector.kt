package com.deskvr.core.hand

import com.deskvr.core.config.GestureConfig

enum class PinchEvent { NONE, PRESSED, RELEASED }

/**
 * Pinch detector with hysteresis (close < pinchCloseRatio, open > pinchOpenRatio)
 * and time debounce (the condition must hold for the debounce time before the state flips).
 */
/** Which finger meets the thumb: index (click/grab) or middle (right-click on PC screens). */
enum class PinchFinger { INDEX, MIDDLE }

class PinchDetector(var config: GestureConfig = GestureConfig(), val finger: PinchFinger = PinchFinger.INDEX) {
    private val closeRatio get() = if (finger == PinchFinger.INDEX) config.pinchCloseRatio else config.middlePinchCloseRatio
    private val openRatio get() = if (finger == PinchFinger.INDEX) config.pinchOpenRatio else config.middlePinchOpenRatio

    var isPinched = false
        private set
    private var pendingSinceMs = -1L

    fun reset() { isPinched = false; pendingSinceMs = -1L }

    fun update(ratio: Float, timeMs: Long): PinchEvent {
        val wantsFlip = if (isPinched) ratio > openRatio else ratio < closeRatio
        if (!wantsFlip) { pendingSinceMs = -1L; return PinchEvent.NONE }
        if (pendingSinceMs < 0) pendingSinceMs = timeMs
        val needed = if (isPinched) config.pinchOpenDebounceMs else config.pinchCloseDebounceMs
        if (timeMs - pendingSinceMs >= needed) {
            isPinched = !isPinched
            pendingSinceMs = -1L
            return if (isPinched) PinchEvent.PRESSED else PinchEvent.RELEASED
        }
        return PinchEvent.NONE
    }

    /** Call when the hand is lost: releases any pinch. */
    fun handLost(): PinchEvent {
        pendingSinceMs = -1L
        return if (isPinched) { isPinched = false; PinchEvent.RELEASED } else PinchEvent.NONE
    }
}
