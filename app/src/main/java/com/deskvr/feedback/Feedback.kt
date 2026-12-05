package com.deskvr.feedback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.os.Build
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Haptic + soft audio cue. The sound is a short generated two-tone chime played through normal
 * Android audio routing (Bluetooth, USB-C or speaker, whatever is active). Nothing is hard-coded.
 */
class Feedback(context: Context) {
    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION") context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }
    private val sampleRate = 44100
    private val chime: ShortArray = synth(floatArrayOf(660f, 990f), 0.16f, 0.25f)
    private val tick: ShortArray = synth(floatArrayOf(1200f), 0.04f, 0.12f)

    fun menuOpened() { vibrate(30); play(chime) }
    fun click() { vibrate(12); play(tick) }
    fun recentered() { vibrate(50); play(chime) }

    private fun vibrate(ms: Long) {
        try { vibrator?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)) } catch (_: Exception) {}
    }

    private fun play(pcm: ShortArray) {
        Thread {
            try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(pcm.size * 2)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.play()
                Thread.sleep(pcm.size * 1000L / sampleRate + 50)
                track.release()
            } catch (_: Exception) {}
        }.start()
    }

    private fun synth(freqs: FloatArray, seconds: Float, volume: Float): ShortArray {
        val n = (sampleRate * seconds * freqs.size).toInt()
        val out = ShortArray(n)
        val per = n / freqs.size
        for (i in 0 until n) {
            val f = freqs[(i / per).coerceAtMost(freqs.size - 1)]
            val local = (i % per).toFloat() / sampleRate
            val env = exp(-local * 18f) * minOf(1f, local * 400f)
            out[i] = (sin(2 * PI * f * i / sampleRate) * env * volume * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }
}
