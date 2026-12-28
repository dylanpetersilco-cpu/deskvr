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
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.AugmentedImage
import com.google.ar.core.AugmentedImageDatabase
import com.google.ar.core.Plane
import com.google.ar.core.Pose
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
    /** Changes whenever a new ARCore session (a new, unrelated world) starts; anchors from an older one are gone. */
    @Volatile var sessionId = 0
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
                roomScanApplied = false; activeDb = null   // a new session: the old one's landmark list can't be reused
                configure(s)
                session = s
                sessionId++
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
        s.configure(baseConfig(s, null))
    }

    /** The phone turned to the other landscape: the camera picture turns with it (ARCore's own geometry follows per frame). */
    fun displayRotationChanged() {
        passthrough.setArRotation((sensorOrientation - degrees(displayRotation()) + 360) % 360)
    }

    private fun baseConfig(s: Session, db: AugmentedImageDatabase?) = Config(s).apply {
        updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE // never block the 120 Hz render loop
        focusMode = Config.FocusMode.AUTO
        // Surfaces and depth only while "your room, rebuilt" is drawn (RR1): both cost the phone work and heat.
        val scan = roomScanWanted
        planeFindingMode = if (scan) Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL else Config.PlaneFindingMode.DISABLED
        lightEstimationMode = Config.LightEstimationMode.DISABLED
        depthMode = if (scan && s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) Config.DepthMode.AUTOMATIC else Config.DepthMode.DISABLED
        // Room landmarks (pictures of flat, detailed spots) for pinned screens; see room.RoomPinning.
        val keep = db ?: activeDb
        if (keep != null) augmentedImageDatabase = keep
        activeDb = keep
    }

    // ------------------------------------------------------------------ your room, rebuilt (RR1-RR4)

    /** Set from the GL thread: draw the room's outline, so ARCore should look for surfaces and measure depth. */
    @Volatile var roomScanWanted = false
    private var roomScanApplied = false
    private var activeDb: AugmentedImageDatabase? = null
    private var lastSurfacesMs = 0L
    private var lastDepthMs = 0L
    /** GL thread: surfaces found (ARCore world) and depth points (ARCore world) plus the camera's position. */
    var onRoomSurfaces: ((List<com.deskvr.core.room.RoomOutline.Surface>) -> Unit)? = null
    var onRoomPoints: ((List<Vec3>, Vec3) -> Unit)? = null
    @Volatile var depthSupported: Boolean? = null
        private set

    private fun applyRoomScan(s: Session) {
        if (roomScanApplied == roomScanWanted) return
        roomScanApplied = roomScanWanted
        try {
            s.configure(baseConfig(s, null))
            depthSupported = s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)
            Log.i(TAG, "Room scan ${if (roomScanWanted) "on" else "off"} (depth ${if (depthSupported == true) "yes" else "not on this phone"})")
        } catch (e: Exception) { Log.w(TAG, "Room scan not switched: ${e.message}") }
    }

    private fun collectRoom(frame: com.google.ar.core.Frame, nowMs: Long) {
        if (!roomScanApplied) return
        if (nowMs - lastSurfacesMs >= SURFACES_EVERY_MS) {
            lastSurfacesMs = nowMs
            val out = ArrayList<com.deskvr.core.room.RoomOutline.Surface>()
            for (plane in session?.getAllTrackables(Plane::class.java).orEmpty()) {
                if (plane.trackingState != TrackingState.TRACKING || plane.subsumedBy != null) continue
                val poly = plane.polygon ?: continue
                val pose = plane.centerPose
                val pts = ArrayList<Vec3>(poly.limit() / 2)
                val local = FloatArray(3); val world = FloatArray(3)
                poly.rewind()
                while (poly.remaining() >= 2) {
                    local[0] = poly.get(); local[1] = 0f; local[2] = poly.get()
                    pose.transformPoint(local, 0, world, 0)
                    pts += Vec3(world[0], world[1], world[2])
                }
                val y = pose.yAxis
                out += com.deskvr.core.room.RoomOutline.Surface(plane.hashCode(), pts, Vec3(y[0], y[1], y[2]),
                    plane.type != Plane.Type.VERTICAL)
            }
            onRoomSurfaces?.invoke(out)
        }
        if (depthSupported == true && nowMs - lastDepthMs >= DEPTH_EVERY_MS) {
            lastDepthMs = nowMs
            val img = try { frame.acquireDepthImage16Bits() } catch (_: Exception) { null } ?: return
            try {
                val cam = frame.camera
                val k = cam.textureIntrinsics
                val tw = k.imageDimensions[0].toFloat(); val th = k.imageDimensions[1].toFloat()
                val w = img.width; val h = img.height
                // Intrinsics of the depth picture: the GPU texture's, scaled to the depth picture's size.
                val fx = k.focalLength[0] * w / tw; val fy = k.focalLength[1] * h / th
                val cx = k.principalPoint[0] * w / tw; val cy = k.principalPoint[1] * h / th
                val plane = img.planes[0]
                val buf = plane.buffer.order(java.nio.ByteOrder.nativeOrder())
                val rowStride = plane.rowStride; val pixStride = plane.pixelStride
                val pose = cam.pose
                val local = FloatArray(3); val world = FloatArray(3)
                val pts = ArrayList<Vec3>(1200)
                val step = maxOf(2, w / 40)
                var v = step / 2
                while (v < h) {
                    var u = step / 2
                    while (u < w) {
                        val mm = buf.getShort(v * rowStride + u * pixStride).toInt() and 0xFFFF
                        if (mm in 150..4000) {
                            val d = mm / 1000f
                            // Camera space: +x right, +y up, looking down -z (image rows run downward).
                            local[0] = (u - cx) / fx * d; local[1] = -(v - cy) / fy * d; local[2] = -d
                            pose.transformPoint(local, 0, world, 0)
                            pts += Vec3(world[0], world[1], world[2])
                        }
                        u += step
                    }
                    v += step
                }
                onRoomPoints?.invoke(pts, Vec3(pose.tx(), pose.ty(), pose.tz()))
            } catch (e: Exception) {
                Log.w(TAG, "Depth read failed: ${e.message}")
            } finally {
                img.close()
            }
        }
    }

    // ------------------------------------------------------------------ room pinning (anchors + landmarks)

    /** A room landmark ARCore saw this frame, fully tracked: centre position, its +X axis, its measured width. */
    class Sighting(val name: String, val pos: Vec3, val xAxis: Vec3, val widthM: Float)

    /** Landmarks fully tracked in the last [onGlFrame]. */
    val sightings = ArrayList<Sighting>()
    @Volatile private var pendingDb: AugmentedImageDatabase? = null
    private var capture: ((Bitmap) -> Unit)? = null
    private val dbWorker = Executors.newSingleThreadExecutor { Thread(it, "deskvr-arcore-landmarks") }

    /** GL thread. A point fixed to the real room (ARCore world), or null if ARCore can't make one now. */
    fun createAnchor(arPos: Vec3): Anchor? = try {
        session?.takeIf { running && trackingState == "tracking" }?.createAnchor(Pose.makeTranslation(arPos.x, arPos.y, arPos.z))
    } catch (e: Exception) { Log.w(TAG, "Anchor refused: ${e.message}"); null }

    /** Where [a] is now (ARCore world), or null while ARCore isn't sure (it is then left where it was). */
    fun anchorPosition(a: Anchor): Vec3? =
        if (a.trackingState == TrackingState.TRACKING) a.pose.let { Vec3(it.tx(), it.ty(), it.tz()) } else null

    /** The next camera picture's centre, upright, as a grey picture (for a new landmark). GL thread. */
    fun captureCentre(onPicture: (Bitmap) -> Unit) { capture = onPicture }

    /**
     * Builds ARCore's picture list from [landmarks] (name, picture, width in metres or 0 if not known yet) on a
     * worker thread; it is switched on in the next [onGlFrame]. [onResult] gets the names ARCore refused
     * (too little detail to be found again), on the worker thread.
     */
    fun setLandmarks(landmarks: List<Triple<String, Bitmap, Float>>, onResult: (refused: List<String>) -> Unit) {
        val s = session ?: return
        dbWorker.execute {
            val refused = ArrayList<String>()
            try {
                val db = AugmentedImageDatabase(s)
                for ((name, bmp, w) in landmarks) {
                    try { if (w > 0f) db.addImage(name, bmp, w) else db.addImage(name, bmp) }
                    catch (e: Exception) { Log.w(TAG, "Landmark $name refused: ${e.javaClass.simpleName}"); refused += name }
                }
                pendingDb = db
                Log.i(TAG, "Landmarks: ${landmarks.size - refused.size} ready, ${refused.size} refused")
            } catch (e: Exception) {
                Log.w(TAG, "Landmark list failed: ${e.message}")
            }
            onResult(refused)
        }
    }

    private fun applyPendingDb(s: Session) {
        val db = pendingDb ?: return
        pendingDb = null
        try { s.configure(baseConfig(s, db)) } catch (e: Exception) { Log.w(TAG, "Landmarks not switched on: ${e.message}") }
    }

    private fun collectSightings(frame: com.google.ar.core.Frame) {
        sightings.clear()
        for (img in frame.getUpdatedTrackables(AugmentedImage::class.java)) {
            if (img.trackingState != TrackingState.TRACKING || img.trackingMethod != AugmentedImage.TrackingMethod.FULL_TRACKING) continue
            val p = img.centerPose
            val x = p.xAxis
            sightings += Sighting(img.name, Vec3(p.tx(), p.ty(), p.tz()), Vec3(x[0], x[1], x[2]), img.extentX)
        }
    }

    private fun captureIfAsked(frame: com.google.ar.core.Frame) {
        val cb = capture ?: return
        val image = try { frame.acquireCameraImage() } catch (_: Exception) { return }
        capture = null
        try {
            val w = image.width; val h = image.height
            val side = (minOf(w, h) * 3 / 4).coerceAtLeast(64)
            val x0 = (w - side) / 2; val y0 = (h - side) / 2
            val plane = image.planes[0]
            val buf = plane.buffer; val stride = plane.rowStride
            val px = IntArray(side * side)
            for (yy in 0 until side) {
                val row = (y0 + yy) * stride + x0
                for (xx in 0 until side) {
                    val v = buf.get(row + xx).toInt() and 0xFF
                    px[yy * side + xx] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
            }
            var bmp = Bitmap.createBitmap(px, side, side, Bitmap.Config.ARGB_8888)
            val turn = passthrough.rotationDegrees
            if (turn % 360 != 0) {
                val m = android.graphics.Matrix().apply { postRotate(turn.toFloat()) }
                bmp = Bitmap.createBitmap(bmp, 0, 0, side, side, m, true)
            }
            cb(bmp)
        } catch (e: Exception) {
            Log.w(TAG, "Landmark picture failed: ${e.message}")
        } finally {
            image.close()
        }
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
        applyPendingDb(s)
        applyRoomScan(s)
        val frame = try { s.update() } catch (e: Exception) { return null }
        passthrough.updateFromArCore(frame)
        collectSightings(frame)
        val cam = frame.camera
        if (!describedCamera && cam.trackingState != TrackingState.STOPPED) describeIntrinsics(cam)
        feedHands(frame)
        if (cam.trackingState != TrackingState.TRACKING) {
            lastRotation = null
            trackingState = if (cam.trackingState == TrackingState.PAUSED) "paused" else "stopped"
            return null
        }
        trackingState = "tracking"
        captureIfAsked(frame)
        collectRoom(frame, android.os.SystemClock.uptimeMillis())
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
        // The render loop runs up to 4 times per camera picture: never send the same picture twice (H4).
        val camTs = frame.timestamp
        if (camTs == 0L || camTs == lastHandsTs) return
        if (!hands.wantsFrame() || !converting.compareAndSet(false, true)) return
        lastHandsTs = camTs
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

    private var lastHandsTs = 0L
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
        dbWorker.shutdown()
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
        /** Room outline (RR2): surfaces twice a second, depth four times a second; plenty for furniture that stands still. */
        private const val SURFACES_EVERY_MS = 500L
        private const val DEPTH_EVERY_MS = 250L
        /** Width of the picture hand tracking needs. */
        private const val HAND_SIDE = 640
    }
}
