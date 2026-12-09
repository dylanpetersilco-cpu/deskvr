package com.deskvr.camera

import android.graphics.SurfaceTexture
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.camera.core.Preview
import androidx.core.content.ContextCompat
import com.deskvr.gl.GlUtil

/**
 * Receives the CameraX Preview into a SurfaceTexture backed by an OES texture (GL thread),
 * and provides the texture matrix that also rotates the sensor-oriented image upright.
 */
class Passthrough {
    var oesTexture = 0
        private set
    private var surfaceTexture: SurfaceTexture? = null
    @Volatile private var frameAvailable = false
    /** CameraX rotation (clockwise) from the SENSOR buffer to the activity's upright view. */
    @Volatile var rotationDegrees = 0
        private set
    /** True when the camera already wrote its sensor orientation into the Surface, so
     *  SurfaceTexture.getTransformMatrix() turns the image to the phone's natural (portrait) upright. */
    @Volatile var hasCameraTransform = false
        private set
    /** Display rotation of the VR activity in degrees (landscape, buttons up = 90; buttons down = 270). */
    @Volatile var displayRotationDegrees = 90
    /** User fix-ups from Settings: extra clockwise turn (0/90/180/270) and a left-right mirror. */
    @Volatile var extraTurnDeg = 0
    @Volatile var mirror = false

    /** Rotation still to apply AFTER the SurfaceTexture matrix. Applying all of [rotationDegrees] on top
     *  of a matrix that already holds the sensor orientation turned the picture twice: on a Galaxy S23
     *  held as in the headset the camera view came out 90° sideways (seen on the phone). With the camera
     *  transform present only the display rotation is left (back camera: rotationDegrees = sensor - display). */
    val textureRotationDegrees: Int get() {
        val base = if (hasCameraTransform) (360 - displayRotationDegrees % 360) % 360 else rotationDegrees
        return (base + extraTurnDeg) % 360
    }
    @Volatile var bufferWidth = 1280
        private set
    @Volatile var bufferHeight = 960
        private set
    private val stMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    val texMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val tmp = FloatArray(16)
    var hasFrame = false
        private set
    /** Increments on every new camera frame (GL thread); lets the glass blur skip unchanged frames. */
    var frameSerial = 0L
        private set
    /** Sensor timestamp of the frame on screen (same clock as the hand tracker's capture times). */
    var frameTimestampNs = 0L
        private set

    /** GL thread. */
    fun initGl() {
        oesTexture = GlUtil.genOesTexture()
        surfaceTexture = SurfaceTexture(oesTexture).also {
            it.setOnFrameAvailableListener({ frameAvailable = true }, Handler(Looper.getMainLooper()))
        }
    }

    /** Upright aspect ratio (width / height). */
    val uprightAspect: Float get() =
        if ((rotationDegrees + extraTurnDeg) % 180 == 90) bufferHeight.toFloat() / bufferWidth else bufferWidth.toFloat() / bufferHeight

    fun surfaceProvider(context: android.content.Context): Preview.SurfaceProvider = Preview.SurfaceProvider { request ->
        val st = surfaceTexture
        if (st == null) { request.willNotProvideSurface(); return@SurfaceProvider }
        val res = request.resolution
        bufferWidth = res.width; bufferHeight = res.height
        st.setDefaultBufferSize(res.width, res.height)
        val surface = Surface(st)
        val exec = ContextCompat.getMainExecutor(context)
        request.setTransformationInfoListener(exec) { info ->
            rotationDegrees = info.rotationDegrees
            hasCameraTransform = info.hasCameraTransform()
            android.util.Log.i("DeskVR", "Passthrough: rotation=${info.rotationDegrees} cameraTransform=${info.hasCameraTransform()} display=$displayRotationDegrees -> texture rotation $textureRotationDegrees")
        }
        request.provideSurface(surface, exec) { surface.release() }
    }

    /** GL thread: latch the newest camera frame. */
    fun update() {
        if (!frameAvailable) return
        frameAvailable = false
        val st = surfaceTexture ?: return
        try {
            st.updateTexImage()
            st.getTransformMatrix(stMatrix)
            frameTimestampNs = st.timestamp
            Matrix.multiplyMM(tmp, 0, stMatrix, 0, rotationUv(textureRotationDegrees), 0)
            if (mirror) Matrix.multiplyMM(texMatrix, 0, tmp, 0, MIRROR_U, 0) else System.arraycopy(tmp, 0, texMatrix, 0, 16)
            hasFrame = true
            frameSerial++
        } catch (_: Exception) {}
    }

    fun release() {
        surfaceTexture?.release(); surfaceTexture = null
        GlUtil.deleteTexture(oesTexture); oesTexture = 0
    }

    companion object {
        /** u -> 1 - u: flips the picture left to right. */
        private val MIRROR_U = FloatArray(16).also { Matrix.setIdentityM(it, 0); it[0] = -1f; it[12] = 1f }

        /**
         * Column-major matrix mapping upright display uv (s', t', t up) to buffer uv (s, t).
         * Derived from the same rotation convention as core ImageMapping (unit-tested there).
         */
        fun rotationUv(deg: Int): FloatArray {
            val m = FloatArray(16); Matrix.setIdentityM(m, 0)
            when (((deg % 360) + 360) % 360) {
                90 -> { m[0] = 0f; m[1] = 1f; m[4] = -1f; m[5] = 0f; m[12] = 1f; m[13] = 0f }
                180 -> { m[0] = -1f; m[5] = -1f; m[12] = 1f; m[13] = 1f }
                270 -> { m[0] = 0f; m[1] = -1f; m[4] = 1f; m[5] = 0f; m[12] = 0f; m[13] = 1f }
            }
            return m
        }
    }
}
