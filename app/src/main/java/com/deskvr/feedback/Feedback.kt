package com.deskvr.feedback

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.deskvr.R
import com.deskvr.core.ui.GlassTokens

/**
 * DeskVR Glass sounds and haptics. Sounds are synthesised by tools/gen_ui_sounds.py (no third-party
 * audio) and play through normal Android routing. [volume] 0..1 and [haptics] come from settings.
 */
class Feedback(context: Context) {
    @Volatile var volume = GlassTokens.Sound.defaultVolume
    @Volatile var haptics = true

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }
    private val pool = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
    ).build()
    private val hover = pool.load(context, R.raw.ui_hover, 1)
    private val clickId = pool.load(context, R.raw.ui_click, 1)
    private val open = pool.load(context, R.raw.ui_open, 1)
    private val close = pool.load(context, R.raw.ui_close, 1)
    private val recenter = pool.load(context, R.raw.ui_recenter, 1)
    private val toastId = pool.load(context, R.raw.ui_toast, 1)
    private val grabId = pool.load(context, R.raw.ui_grab, 1)
    private val releaseId = pool.load(context, R.raw.ui_release, 1)
    private val touchId = pool.load(context, R.raw.ui_touch, 1)
    private val envEnterId = pool.load(context, R.raw.env_enter, 1)
    private val envLeaveId = pool.load(context, R.raw.env_leave, 1)
    private var lastHoverMs = 0L

    /** Hover tick, rate-limited so sweeping across the dock isn't noisy. */
    fun hover() {
        val now = SystemClock.uptimeMillis()
        if (now - lastHoverMs < 70) return
        lastHoverMs = now
        play(hover, 0.6f)
    }
    fun click() { vibrate(GlassTokens.Sound.hapticMs.toLong()); play(clickId) }
    fun panelOpened() = play(open)
    fun panelClosed() = play(close)
    fun menuOpened() { vibrate(25); play(open) }
    fun recentered() { vibrate(40); play(recenter) }
    fun toast() = play(toastId, 0.7f)
    /** Fist closed on a window. */
    fun grab() { vibrate(30); play(grabId) }
    /** Window let go. */
    fun release() { vibrate(15); play(releaseId) }
    /** Pinch landed on content (the click itself is [click]). */
    fun touch() { vibrate(8); play(touchId, 0.8f) }

    /** The wave of light carrying you into a virtual place (about 2.4 s). */
    fun placeEnter() = play(envEnterId, 0.9f)
    /** The wave carrying you back to your real room (about 1.4 s). */
    fun placeLeave() = play(envLeaveId, 0.8f)

    private fun play(id: Int, gain: Float = 1f) {
        val v = (volume * gain).coerceIn(0f, 1f)
        if (v <= 0f || id == 0) return
        try { pool.play(id, v, v, 1, 0, 1f) } catch (_: Exception) {}
    }

    private fun vibrate(ms: Long) {
        if (!haptics) return
        try { vibrator?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)) } catch (_: Exception) {}
    }

    fun shutdown() = pool.release()
}
