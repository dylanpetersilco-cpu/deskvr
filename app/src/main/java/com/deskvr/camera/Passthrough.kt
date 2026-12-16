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
    private var cameraXTexture = 0
    /** ARCore gets its own texture: CameraX's is attached to a SurfaceTexture and can't be shared. */
    private var arTexture = 0
    /** The OES texture holding the camera picture on screen, whichever camera owner wrote it. */
    val oesTexture: Int get() = if (arMode && arTexture != 0) arTexture else cameraXTexture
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
        cameraXTexture = GlUtil.genOesTexture()
        arTexture = 0
        surfaceTexture = SurfaceTexture(cameraXTexture).also {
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
        if (arMode || !frameAvailable) return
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

    // ------------------------------------------------------------------ ARCore (position tracking)

    /** True while ARCore owns the camera and writes into [oesTexture] instead of CameraX. */
    @Volatile var arMode = false
        private set
    private var arMatrixReady = false
    private val arMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    /** ARCore's GPU texture is [texW] x [texH] in sensor orientation; [rotation] turns it upright (like CameraX's). */
    fun useArCore(texW: Int, texH: Int, rotation: Int) {
        bufferWidth = texW; bufferHeight = texH
        rotationDegrees = rotation
        hasCameraTransform = false
        arMatrixReady = false
        arMode = true
    }

    fun setArRotation(rotation: Int) { if (arMode) { rotationDegrees = rotation; arMatrixReady = false } }

    /** GL thread: the texture ARCore should write into (made on first use, and again after the GL context is rebuilt). */
    fun arTextureGl(): Int {
        if (arTexture == 0) arTexture = GlUtil.genOesTexture()
        return arTexture
    }

    /** Back to CameraX (ARCore failed or was turned off). */
    fun useCameraX() { arMode = false; arMatrixReady = false }

    /** Width and height (upright) to hand ARCore as its "display", so it maps the whole picture with no crop. */
    fun arDisplaySize(): Pair<Int, Int> =
        if (rotationDegrees % 180 == 90) bufferHeight to bufferWidth else bufferWidth to bufferHeight

    /**
     * GL thread, after ARCore's Session.update() wrote a new picture into [oesTexture]. ARCore gives the
     * texture coordinates of three corners of the upright picture; from them, the same kind of matrix the
     * CameraX path uses (upright uv, t up -> texture uv), so drawing, the blur and the hand cut-out are unchanged.
     */
    fun updateFromArCore(frame: com.google.ar.core.Frame) {
        val ts = frame.timestamp
        if (ts == 0L || ts == frameTimestampNs) return
        if (!arMatrixReady || frame.hasDisplayGeometryChanged()) {
            // View-normalised corners: top-left, top-right, bottom-left (y down).
            val inp = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f)
            val o = FloatArray(6)
            frame.transformCoordinates2d(
                com.google.ar.core.Coordinates2d.VIEW_NORMALIZED, inp,
                com.google.ar.core.Coordinates2d.TEXTURE_NORMALIZED, o,
            )
            // Upright (s, t) with t up is view (s, 1 - t): tex = bottomLeft + s * (topRight - topLeft) + t * (topLeft - bottomLeft).
            Matrix.setIdentityM(arMatrix, 0)
            arMatrix[0] = o[2] - o[0]; arMatrix[1] = o[3] - o[1]
            arMatrix[4] = o[0] - o[4]; arMatrix[5] = o[1] - o[5]
            arMatrix[12] = o[4]; arMatrix[13] = o[5]
            arMatrixReady = true
        }
        Matrix.multiplyMM(tmp, 0, arMatrix, 0, rotationUv(extraTurnDeg), 0)
        if (mirror) Matrix.multiplyMM(texMatrix, 0, tmp, 0, MIRROR_U, 0) else System.arraycopy(tmp, 0, texMatrix, 0, 16)
        frameTimestampNs = ts
        hasFrame = true
        frameSerial++
    }

    fun release() {
        surfaceTexture?.release(); surfaceTexture = null
        GlUtil.deleteTexture(cameraXTexture); cameraXTexture = 0
        if (arTexture != 0) { GlUtil.deleteTexture(arTexture); arTexture = 0 }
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
