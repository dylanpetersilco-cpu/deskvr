package com.deskvr.camera

import android.app.Activity
import android.graphics.Bitmap
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.util.Log
import android.view.Surface
import com.deskvr.core.hand.Intrinsics
import com.deskvr.core.hand.Yuv
import com.deskvr.core.head.PositionFusion
import com.deskvr.core.math.Vec3
import com.deskvr.hand.HandTracker
import com.google.ar.core.ArCoreApk
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.ar.core.exceptions.UnavailableApkTooOldException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import java.util.EnumSet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Optional position tracking (6DoF). ARCore becomes the ONE owner of the rear camera, so there is no
 * camera conflict: its GPU picture is the passthrough, its small CPU picture (about 640 x 480) feeds hand
 * tracking (on the phone or the PC, unchanged), and its camera pose gives the head position.
 * Head rotation still comes from the rotation sensor, which is faster than ARCore's 30 Hz poses.
 *
 * If ARCore is missing, refused or fails, the caller falls back to CameraX and rotation only (3DoF).
 */
class ArCoreCamera(
    private val activity: Activity,
    private val hands: HandTracker,
    private val passthrough: Passthrough,
    /** Surface.ROTATION_* of the VR activity. */
    private val displayRotation: () -> Int,
    /** Prefer the largest camera texture ARCore offers (true) or one near 1280 wide. */
    private val highRes: Boolean = true,
) {
    enum class Start { RUNNING, INSTALLING, FAILED }

    private var session: Session? = null
    private var installRequested = false
    private var boundTexture = 0
    private var geometrySet = false
    private val converting = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "deskvr-arcore-hands") }
    private var describedCamera = false
    private var sensorOrientation = 90
    private var timestampRealtime = true

    /** Why ARCore could not be used, in words for the user. */
    @Volatile var lastError: String? = null
        private set
    /** "tracking", "paused" (looking for features) or "stopped"; shown in the performance overlay. */
    @Volatile var trackingState = "stopped"
        private set
    @Volatile var running = false
        private set

    /** Called once on the GL thread when the camera's intrinsics are known (for the hand projector). */
    var onCameraDescribed: ((CameraDescription) -> Unit)? = null

    /** UI thread (onResume / when the GL surface is ready). */
    fun start(): Start {
        try {
            if (session == null) {
                // First time: may open the Play Store for "Google Play Services for AR" (free); we come back in onResume.
                if (ArCoreApk.getInstance().requestInstall(activity, !installRequested) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                    installRequested = true
                    return Start.INSTALLING
                }
                val s = Session(activity)
                configure(s)
                session = s
                boundTexture = 0
                geometrySet = false
            }
            session!!.resume()
            running = true
            trackingState = "starting"
            return Start.RUNNING
        } catch (e: Exception) {
            lastError = explain(e)
            Log.w(TAG, "ARCore unavailable: ${e.javaClass.simpleName}: ${e.message}")
            close()
            return Start.FAILED
        }
    }

    private fun configure(s: Session) {
        // 30 fps, back camera; a CPU picture near 640 x 480 for hands, and a GPU picture of the same shape
        // (so hands drawn over the passthrough line up), the sharpest offered (was capped at 1920 wide;
        // the passthrough wants ~1400+ px across a supersampled eye, so take whatever ARCore lists).
        val filter = CameraConfigFilter(s)
            .setTargetFps(EnumSet.of(CameraConfig.TargetFps.TARGET_FPS_30))
            .setFacingDirection(CameraConfig.FacingDirection.BACK)
        val configs = s.getSupportedCameraConfigs(filter).ifEmpty { s.getSupportedCameraConfigs(CameraConfigFilter(s)) }
        fun aspect(w: Int, h: Int) = w.toFloat() / h
        val sameShape = configs.filter {
            abs(aspect(it.imageSize.width, it.imageSize.height) - aspect(it.textureSize.width, it.textureSize.height)) < 0.02f
        }.ifEmpty { configs }
        val best = sameShape.minWithOrNull(
            compareBy<CameraConfig> { abs(it.imageSize.width - 640) }
                .thenBy { if (highRes) -it.textureSize.width else abs(it.textureSize.width - 1280) },
        )
        if (best != null) s.cameraConfig = best
        val cc = s.cameraConfig
        Log.i(TAG, "ARCore camera ${cc.cameraId}: CPU ${cc.imageSize}, GPU ${cc.textureSize}, fps ${cc.fpsRange}")
        describeCamera(cc.cameraId)
        val rotation = (sensorOrientation - degrees(displayRotation()) + 360) % 360
        passthrough.useArCore(cc.textureSize.width, cc.textureSize.height, rotation)
        s.configure(Config(s).apply {
            updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE // never block the 120 Hz render loop
            focusMode = Config.FocusMode.AUTO
            planeFindingMode = Config.PlaneFindingMode.DISABLED
            lightEstimationMode = Config.LightEstimationMode.DISABLED
            depthMode = Config.DepthMode.DISABLED
        })
    }

    private fun describeCamera(id: String) {
        try {
            val cm = activity.getSystemService(CameraManager::class.java)
            val ch = cm.getCameraCharacteristics(id)
            sensorOrientation = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
            timestampRealtime = ch.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
                CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
        } catch (e: Exception) {
            Log.w(TAG, "Camera characteristics for $id: ${e.message}")
        }
    }

    /**
     * GL thread, once per render frame. Updates the passthrough texture, sends a camera picture to hand
     * tracking when it wants one, and returns ARCore's camera position and heading (null while not tracking).
     */
    /**
     * Orientation of the camera for the picture of the last [onGlFrame] that tracked (ARCore's world).
     * It matches the passthrough picture exactly in time, unlike the faster rotation sensor.
     */
    @Volatile var lastRotation: com.deskvr.core.math.Quat? = null
        private set

    fun onGlFrame(): Pair<Vec3, Float>? {
        val s = session ?: return null
        if (!running) return null
        val tex = passthrough.arTextureGl()
        if (tex != boundTexture) { s.setCameraTextureName(tex); boundTexture = tex }
        if (!geometrySet) {
            val (w, h) = passthrough.arDisplaySize()
            s.setDisplayGeometry(displayRotation(), w, h)
            geometrySet = true
        }
        val frame = try { s.update() } catch (e: Exception) { return null }
        passthrough.updateFromArCore(frame)
        val cam = frame.camera
        if (!describedCamera && cam.trackingState != TrackingState.STOPPED) describeIntrinsics(cam)
        feedHands(frame)
        if (cam.trackingState != TrackingState.TRACKING) {
            lastRotation = null
            trackingState = if (cam.trackingState == TrackingState.PAUSED) "paused" else "stopped"
            return null
        }
        trackingState = "tracking"
        val pose = cam.displayOrientedPose
        lastRotation = com.deskvr.core.math.Quat(pose.qw(), pose.qx(), pose.qy(), pose.qz())
        return Vec3(pose.tx(), pose.ty(), pose.tz()) to PositionFusion.yawFromZAxis(pose.zAxis)
    }

    private fun describeIntrinsics(cam: com.google.ar.core.Camera) {
        val ci = cam.imageIntrinsics
        val f = ci.focalLength; val c = ci.principalPoint; val d = ci.imageDimensions
        if (d[0] <= 0 || f[0] <= 0f) return
        describedCamera = true
        val k = Intrinsics(f[0], f[1], c[0], c[1], d[0], d[1])
        onCameraDescribed?.invoke(
            CameraDescription(session?.cameraConfig?.cameraId ?: "arcore", null, k, "ARCore image intrinsics", sensorOrientation, timestampRealtime),
        )
    }

    /** Copies ARCore's CPU picture (only when hand tracking wants a frame) and converts it off the GL thread. */
    private fun feedHands(frame: com.google.ar.core.Frame) {
        if (!hands.wantsFrame() || !converting.compareAndSet(false, true)) return
        val image = try { frame.acquireCameraImage() } catch (_: NotYetAvailableException) { converting.set(false); return }
            catch (e: Exception) { converting.set(false); return }
        try {
            val w = image.width; val h = image.height
            val planes = image.planes
            // Buffers are reused (a fresh 1.4 MB per frame kept the garbage collector busy on a phone
            // already short of memory). Only one conversion runs at a time (converting), so this is safe.
            val y = copyInto(planes[0].buffer, 0)
            val u = copyInto(planes[1].buffer, 1)
            val v = copyInto(planes[2].buffer, 2)
            val yStride = planes[0].rowStride
            val uvStride = planes[1].rowStride
            val uvPixel = planes[1].pixelStride
            val ts = image.timestamp
            val rotation = passthrough.rotationDegrees
            // The hand model only needs ~640 px (the PC shrinks to 640 anyway): a bigger CPU picture is
            // subsampled while converting, which was the phone's busiest thread (75% of a core at 1280 wide).
            val step = (w / HAND_SIDE).coerceAtLeast(1)
            worker.execute {
                try {
                    hands.submit(rotation, ts) {
                        val ow = w / step; val oh = h / step
                        val px = argb?.takeIf { it.size == ow * oh } ?: IntArray(ow * oh).also { argb = it }
                        Yuv.toArgb(y, u, v, w, h, yStride, uvStride, uvPixel, step, px)
                        Bitmap.createBitmap(px, ow, oh, Bitmap.Config.ARGB_8888)
                    }
                } finally {
                    converting.set(false)
                }
            }
        } catch (e: Exception) {
            converting.set(false)
            Log.w(TAG, "ARCore camera image: ${e.message}")
        } finally {
            image.close()
        }
    }

    private val planeBuf = arrayOfNulls<ByteArray>(3)
    private var argb: IntArray? = null

    private fun copyInto(b: java.nio.ByteBuffer, i: Int): ByteArray {
        val n = b.remaining()
        val arr = planeBuf[i]?.takeIf { it.size >= n } ?: ByteArray(n).also { planeBuf[i] = it }
        b.get(arr, 0, n)
        return arr
    }

    /** UI thread (onPause). */
    fun pause() {
        running = false
        trackingState = "stopped"
        try { session?.pause() } catch (_: Exception) {}
    }

    fun close() {
        running = false
        trackingState = "stopped"
        try { session?.close() } catch (_: Exception) {}
        session = null
        passthrough.useCameraX()
    }

    fun release() {
        close()
        worker.shutdown()
    }

    private fun explain(e: Exception): String = when (e) {
        is UnavailableDeviceNotCompatibleException -> "this phone doesn't support ARCore"
        is UnavailableUserDeclinedInstallationException -> "Google Play Services for AR wasn't installed"
        is UnavailableApkTooOldException -> "Google Play Services for AR needs an update"
        else -> e.message ?: e.javaClass.simpleName
    }

    private fun degrees(r: Int) = when (r) {
        Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0
    }

    companion object {
        private const val TAG = "DeskVR-ARCore"
        /** Width of the picture hand tracking needs. */
        private const val HAND_SIDE = 640
    }
}
