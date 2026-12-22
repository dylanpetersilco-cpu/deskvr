package com.deskvr.record

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import com.deskvr.core.render.RecordingSpec
import java.nio.ByteBuffer
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Writes the headset's first-person view (frames drawn into [inputSurface]) plus the microphone into an
 * MP4 in the phone's gallery (Movies/DeskVR). H.264 video, AAC mono audio: plays and uploads anywhere.
 *
 * Encoder/muxer plumbing follows the pattern of Google's Grafika samples (VideoEncoderCore,
 * Apache-2.0): a surface-input video encoder drained on its own thread, one muxer started once every
 * track has its format. Written for DeskVR; no Grafika code is copied verbatim.
 */
class ViewRecorder private constructor(
    private val context: Context,
    val width: Int,
    val height: Int,
    private val uri: Uri,
    private val pfd: ParcelFileDescriptor,
    private val muxer: MediaMuxer,
    private val video: MediaCodec,
    val inputSurface: Surface,
    private val audio: MediaCodec?,
    private val audioRecord: AudioRecord?,
    val fileName: String,
    /** Gets every microphone chunk too (48 kHz 16-bit mono), so Jarvis keeps hearing you while recording. */
    private val audioTap: ((ByteArray, Int) -> Unit)? = null,
) {
    /** Called once, on a background thread, when the file is complete (uri) or abandoned (null, reason). */
    var onFinished: ((Uri?, String) -> Unit)? = null
    val hasAudio: Boolean get() = audio != null
    val startedAtMs = android.os.SystemClock.uptimeMillis()

    private val stopping = AtomicBoolean(false)
    private val lock = Object()
    private var videoTrack = -1
    private var audioTrack = -1
    private var muxerStarted = false
    private var samplesWritten = 0
    private var videoDone = false
    private var audioDone = audio == null
    /**
     * The microphone stopped before its track was added (taken by another app, or the audio encoder
     * failed). The muxer then starts with the video track alone: the video must not be lost with the sound.
     */
    private var audioFailed = false
    private var lastVideoPtsUs = -1L
    private var lastAudioPtsUs = -1L
    /** Encoded samples that arrive before the muxer has every track (copied, then written in order). */
    private val pending = ArrayList<Triple<Boolean, ByteArray, MediaCodec.BufferInfo>>()
    private var failure: String? = null
    private var finished = false

    private fun startThreads() {
        Thread({ drainVideo() }, "deskvr-rec-video").start()
        if (audio != null && audioRecord != null) Thread({ runAudio(audio, audioRecord) }, "deskvr-rec-audio").start()
    }

    /** Ends the recording (any thread). Frames drawn after this are ignored. */
    fun stop() {
        if (!stopping.compareAndSet(false, true)) return
        try { video.signalEndOfInputStream() } catch (e: Exception) { Log.w(TAG, "end of video input", e); synchronized(lock) { videoDone = true }; finishIfDone() }
    }

    val isStopping: Boolean get() = stopping.get()

    // ------------------------------------------------------------------ video

    private fun drainVideo() {
        val info = MediaCodec.BufferInfo()
        try {
            while (true) {
                val idx = video.dequeueOutputBuffer(info, 10_000)
                when {
                    idx == MediaCodec.INFO_TRY_AGAIN_LATER -> continue
                    idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> addTrack(true, video.outputFormat)
                    idx >= 0 -> {
                        val buf = video.getOutputBuffer(idx)
                        if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) write(true, buf, info)
                        video.releaseOutputBuffer(idx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "video encoder", e); fail("the video encoder stopped (${e.message})")
            // No more pictures: end the sound too, or the file would never be finished.
            stopping.set(true)
        }
        synchronized(lock) { videoDone = true }
        finishIfDone()
    }

    // ------------------------------------------------------------------ audio (microphone)

    private fun runAudio(codec: MediaCodec, rec: AudioRecord) {
        val info = MediaCodec.BufferInfo()
        val chunk = ByteArray(2048)
        var framesRead = 0L
        var startUs = -1L
        var eosQueued = false
        try {
            rec.startRecording()
            while (true) {
                if (!eosQueued) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        val got = rec.read(chunk, 0, minOf(chunk.size, inBuf.remaining()))
                        // A negative count is an error (microphone taken away, audio server died): it stays
                        // that way, so end the sound track here instead of spinning on empty buffers.
                        val micGone = got < 0
                        if (micGone) Log.w(TAG, "microphone read failed ($got): rest of the video is silent")
                        val n = got.coerceAtLeast(0)
                        if (n > 0) audioTap?.let { tap -> try { tap(chunk, n) } catch (e: Exception) { Log.w(TAG, "audio tap", e) } }
                        if (startUs < 0) startUs = System.nanoTime() / 1000
                        val ptsUs = startUs + framesRead * 1_000_000L / RecordingSpec.AUDIO_SAMPLE_RATE
                        framesRead += n / 2 // 16-bit mono
                        inBuf.put(chunk, 0, n)
                        val eos = stopping.get() || micGone
                        codec.queueInputBuffer(inIdx, 0, n, ptsUs, if (eos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        if (eos) eosQueued = true
                    }
                }
                var outIdx = codec.dequeueOutputBuffer(info, 0)
                var ended = false
                while (outIdx != MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) addTrack(false, codec.outputFormat)
                    else if (outIdx >= 0) {
                        val buf = codec.getOutputBuffer(outIdx)
                        if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) write(false, buf, info)
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { ended = true; break }
                    }
                    outIdx = codec.dequeueOutputBuffer(info, 0)
                }
                if (ended) break
            }
        } catch (e: Exception) {
            Log.e(TAG, "microphone/audio encoder", e)
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
        }
        synchronized(lock) {
            audioDone = true
            if (audioTrack < 0 && !muxerStarted) {
                // No sound track ever arrived: go on with video only (startMuxerIfReady sees audioFailed).
                audioFailed = true
                startMuxerIfReady()
            }
        }
        finishIfDone()
    }

    // ------------------------------------------------------------------ muxer

    private fun addTrack(isVideo: Boolean, format: MediaFormat) {
        synchronized(lock) {
            if (muxerStarted) return
            if (isVideo && videoTrack < 0) videoTrack = muxer.addTrack(format)
            if (!isVideo && audioTrack < 0 && !audioFailed) audioTrack = muxer.addTrack(format)
            startMuxerIfReady()
        }
    }

    /** Holding [lock]: starts the file once every track it will have is known, and writes what waited. */
    private fun startMuxerIfReady() {
        if (muxerStarted || videoTrack < 0) return
        if (audio != null && audioTrack < 0 && !audioFailed) return
        muxer.start(); muxerStarted = true
        for ((v, bytes, i) in pending) {
            if (!v && audioTrack < 0) continue
            writeLocked(v, ByteBuffer.wrap(bytes), i)
        }
        pending.clear()
    }

    private fun write(isVideo: Boolean, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            buf.position(info.offset); buf.limit(info.offset + info.size)
            if (!isVideo && audioFailed) return
            if (!muxerStarted) {
                if (pending.size < 600) {
                    val copy = ByteArray(info.size); buf.get(copy)
                    val i = MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }
                    pending += Triple(isVideo, copy, i)
                }
                return
            }
            writeLocked(isVideo, buf, info)
        }
    }

    private fun writeLocked(isVideo: Boolean, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        // The MP4 writer refuses timestamps that go backwards within a track.
        val last = if (isVideo) lastVideoPtsUs else lastAudioPtsUs
        if (info.presentationTimeUs <= last) info.presentationTimeUs = last + 1
        if (isVideo) lastVideoPtsUs = info.presentationTimeUs else lastAudioPtsUs = info.presentationTimeUs
        muxer.writeSampleData(if (isVideo) videoTrack else audioTrack, buf, info)
        samplesWritten++
    }

    private fun fail(reason: String) { synchronized(lock) { if (failure == null) failure = reason } }

    private fun finishIfDone() {
        var ok: Boolean
        synchronized(lock) {
            if (!videoDone || !audioDone || finished) return
            finished = true
            ok = muxerStarted && samplesWritten > 0
            try { if (muxerStarted) muxer.stop() } catch (e: Exception) { Log.e(TAG, "muxer stop", e); fail("the file could not be finished"); ok = false }
            try { muxer.release() } catch (_: Exception) {}
        }
        try { video.stop() } catch (_: Exception) {}
        video.release()
        try { audio?.stop() } catch (_: Exception) {}
        audio?.release()
        inputSurface.release()
        try { pfd.close() } catch (_: Exception) {}
        val reason = failure
        // A file that closed properly is kept, also when the encoder stopped early: what was recorded still plays.
        if (ok) {
            context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            Log.i(TAG, "Saved $fileName")
            onFinished?.invoke(uri, if (reason == null) "Saved" else "Saved up to where $reason")
        } else {
            try { context.contentResolver.delete(uri, null, null) } catch (_: Exception) {}
            onFinished?.invoke(null, reason ?: "nothing was recorded")
        }
    }

    companion object {
        private const val TAG = "DeskVR-Record"
        const val FOLDER = "Movies/DeskVR"

        fun micAllowed(context: Context) =
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        /** Opens the file and encoders. Throws with a plain reason when the phone can't record. */
        @SuppressLint("MissingPermission")
        fun create(context: Context, withMic: Boolean, audioTap: ((ByteArray, Int) -> Unit)? = null): ViewRecorder {
            val c = Calendar.getInstance()
            val name = RecordingSpec.fileName(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND))
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, FOLDER)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: throw IllegalStateException("the gallery refused a new video")
            var pfd: ParcelFileDescriptor? = null
            var video: MediaCodec? = null
            var audio: MediaCodec? = null
            var rec: AudioRecord? = null
            try {
                pfd = resolver.openFileDescriptor(uri, "rw") ?: throw IllegalStateException("the video file could not be opened")
                val muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                // 1080p; a phone whose encoder refuses it records 720p.
                var w = RecordingSpec.WIDTH; var h = RecordingSpec.HEIGHT
                var surface: Surface? = null
                for ((tw, th, br) in listOf(Triple(w, h, RecordingSpec.VIDEO_BITRATE), Triple(1280, 720, RecordingSpec.VIDEO_BITRATE / 2))) {
                    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    try {
                        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, tw, th).apply {
                            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                            setInteger(MediaFormat.KEY_BIT_RATE, br)
                            setInteger(MediaFormat.KEY_FRAME_RATE, RecordingSpec.FPS)
                            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, RecordingSpec.KEYFRAME_INTERVAL_S)
                        }
                        codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        surface = codec.createInputSurface()
                        codec.start()
                        video = codec; w = tw; h = th
                        break
                    } catch (e: Exception) {
                        Log.w(TAG, "encoder refused ${tw}x$th", e)
                        codec.release()
                    }
                }
                if (video == null || surface == null) throw IllegalStateException("this phone's video encoder refused to start")
                if (withMic && micAllowed(context)) {
                    try {
                        val minBuf = AudioRecord.getMinBufferSize(RecordingSpec.AUDIO_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                        val r = AudioRecord(MediaRecorder.AudioSource.CAMCORDER, RecordingSpec.AUDIO_SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf * 4, 16384))
                        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); throw IllegalStateException("microphone busy") }
                        val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RecordingSpec.AUDIO_SAMPLE_RATE, 1).apply {
                            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                            setInteger(MediaFormat.KEY_BIT_RATE, RecordingSpec.AUDIO_BITRATE)
                            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
                        }
                        val a = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                        a.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        a.start()
                        audio = a; rec = r
                    } catch (e: Exception) {
                        // Silent video rather than no video (microphone in use by voice typing, say).
                        Log.w(TAG, "recording without sound", e)
                        rec?.release(); rec = null; audio?.release(); audio = null
                    }
                }
                return ViewRecorder(context, w, h, uri, pfd, muxer, video, surface, audio, rec, name, audioTap).also { it.startThreads() }
            } catch (e: Exception) {
                video?.release(); audio?.release(); rec?.release()
                try { pfd?.close() } catch (_: Exception) {}
                try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                throw e
            }
        }
    }
}
