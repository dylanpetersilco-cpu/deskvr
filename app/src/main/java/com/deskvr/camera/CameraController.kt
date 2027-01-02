package com.deskvr.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CameraMetadata
import android.util.Log
import android.util.Range
import android.util.Size
import android.util.SizeF
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraInfo
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.deskvr.core.config.CameraLens
import com.deskvr.core.hand.Intrinsics
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** What we know about the chosen rear camera, for hand projection. */
data class CameraDescription(
    val cameraId: String,
    val physicalId: String?,
    /** Intrinsics for the RAW analysis buffer (sensor orientation), before rotation. */
    val rawIntrinsics: Intrinsics,
    val intrinsicsSource: String,
    val sensorOrientation: Int,
    val timestampRealtime: Boolean,
)

/**
 * One CameraX session on the rear camera with two use cases:
 *  - Preview -> caller's SurfaceProvider (a SurfaceTexture for passthrough, or a PreviewView in debug),
 *  - ImageAnalysis (~640x480 RGBA, keep-only-latest) -> hand tracking.
 * Ultrawide is selected through Camera2 interop: a separate back camera with the shortest focal
 * length if one is exposed, otherwise a physical camera id of the logical back camera.
 */
@SuppressLint("UnsafeOptInUsageError")
@androidx.annotation.OptIn(markerClass = [ExperimentalCamera2Interop::class])
class CameraController(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val lens: CameraLens,
    private val targetRotation: Int,
    /** Passthrough picture size: 1920 x 1440 (true) or 1280 x 960. */
    private val highRes: Boolean = true,
) {
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "deskvr-analysis") }
    private var provider: ProcessCameraProvider? = null
    var camera: Camera? = null
        private set
    var description: CameraDescription? = null
        private set
    /** Passthrough picture size CameraX actually chose (for the performance report). */
    var previewSize: Size? = null
        private set

    fun start(
        surfaceProvider: Preview.SurfaceProvider,
        analyzer: ImageAnalysis.Analyzer,
        onReady: (CameraDescription) -> Unit,
        onError: (String) -> Unit,
    ) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                val p = future.get()
                provider = p
                bind(p, surfaceProvider, analyzer)?.let(onReady)
            } catch (e: Exception) {
                Log.e(TAG, "Camera start failed", e)
                onError("Camera failed to start: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun bind(p: ProcessCameraProvider, surfaceProvider: Preview.SurfaceProvider, analyzer: ImageAnalysis.Analyzer): CameraDescription? {
        p.unbindAll()
        val backInfos = p.availableCameraInfos.filter { it.lensFacing == CameraSelector.LENS_FACING_BACK }
        if (backInfos.isEmpty()) throw IllegalStateException("No rear camera")
        val mainInfo = backInfos.first()
        var chosen = mainInfo
        var physicalId: String? = null
        if (lens == CameraLens.ULTRAWIDE) {
            val shortest = backInfos.minByOrNull { focalLength(it) ?: Float.MAX_VALUE }
            if (shortest != null && shortest != mainInfo && (focalLength(shortest) ?: 99f) < (focalLength(mainInfo) ?: 0f)) {
                chosen = shortest
            } else {
                physicalId = ultrawidePhysicalId(mainInfo)
                if (physicalId == null) Log.w(TAG, "No ultrawide camera exposed to apps; using the main camera")
            }
        }
        val selector = CameraSelector.Builder().addCameraFilter { infos -> infos.filter { it == chosen } }.build()

        val previewBuilder = Preview.Builder()
            .setTargetRotation(targetRotation)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    // 1920 x 1440: in the headset the camera picture spans ~70 of the eye's 90 degrees, i.e.
                    // ~1370 px of a 1.5x supersampled eye buffer, so 1280 wide was being stretched and
                    // 1920 is shrunk a little (sharp, no shimmer). Larger 4:3 sizes (4000 x 3000) would be
                    // shrunk 3x by a texture that can't have mipmaps: more heat and shimmer, no extra
                    // detail the 2340 x 1080 screen can show. CLOSEST_LOWER keeps 30 fps on phones whose
                    // next size up only runs slower.
                    .setResolutionStrategy(
                        if (highRes) ResolutionStrategy(Size(1920, 1440), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                        else ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    )
                    .build(),
            )
        val analysisBuilder = ImageAnalysis.Builder()
            .setTargetRotation(targetRotation)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build(),
            )
        if (physicalId != null) {
            Camera2Interop.Extender(previewBuilder).setPhysicalCameraId(physicalId)
            Camera2Interop.Extender(analysisBuilder).setPhysicalCameraId(physicalId)
        }
        // Hand tracking: in a dim room auto-exposure drops to ~15 fps with long, blurry exposures, which
        // halves the tracking rate and smears fast fingers. Hold 30 fps when the camera offers it.
        val fixedFps = steadyFpsRange(chosen)
        for (b in listOf(Camera2Interop.Extender(previewBuilder), Camera2Interop.Extender(analysisBuilder))) {
            if (fixedFps != null) b.setCaptureRequestOption(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fixedFps)
            // Digital stabilisation shifts and crops the picture, so hands would no longer line up with where they are.
            b.setCaptureRequestOption(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        }
        val preview = previewBuilder.build().also { it.setSurfaceProvider(surfaceProvider) }
        val analysis = analysisBuilder.build().also { it.setAnalyzer(analysisExecutor, analyzer) }
        val cam = p.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
        camera = cam
        val res = analysis.resolutionInfo?.resolution ?: Size(640, 480)
        previewSize = preview.resolutionInfo?.resolution
        val desc = describe(chosen, physicalId, res.width, res.height)
        description = desc
        Log.i(TAG, "Camera ${desc.cameraId} physical=${desc.physicalId} preview=$previewSize analysis=${res.width}x${res.height} " +
            "intrinsics=${desc.rawIntrinsics} (${desc.intrinsicsSource}) hfov=${desc.rawIntrinsics.horizontalFovDeg}")
        return desc
    }

    fun stop() {
        provider?.unbindAll()
        camera = null
        // Only ever called when the activity closes: without this its thread stayed for the life of the app.
        analysisExecutor.shutdown()
    }

    /** A fixed 30 fps range ([30, 30]) if the camera lists one, else the 30-capped range with the highest floor. */
    private fun steadyFpsRange(info: CameraInfo): Range<Int>? {
        val ranges = Camera2CameraInfo.from(info).getCameraCharacteristic(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?: return null
        return ranges.firstOrNull { it.lower == 30 && it.upper == 30 }
            ?: ranges.filter { it.upper == 30 && it.lower >= 20 }.maxByOrNull { it.lower }
    }

    private fun focalLength(info: CameraInfo): Float? =
        Camera2CameraInfo.from(info).getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull()

    /** Physical camera of a logical multi-camera with the shortest focal length, if any. */
    private fun ultrawidePhysicalId(logical: CameraInfo): String? {
        val c2 = Camera2CameraInfo.from(logical)
        val caps = c2.getCameraCharacteristic(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: return null
        if (!caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)) return null
        val main = focalLength(logical) ?: return null
        val physical = logical.physicalCameraInfos
        var best: Pair<String, Float>? = null
        for (pi in physical) {
            val pc = Camera2CameraInfo.from(pi)
            val f = pc.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull() ?: continue
            if (f < main && (best == null || f < best.second)) best = pc.cameraId to f
        }
        return best?.first
    }

    private fun describe(info: CameraInfo, physicalId: String?, w: Int, h: Int): CameraDescription {
        val c2 = Camera2CameraInfo.from(info)
        val orientation = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val tsSource = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)
        val calib = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)
        val preCorr = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE)
        val focal = c2.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.minOrNull()
        val physSize: SizeF? = c2.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)

        var source = "fov-fallback"
        var k = Intrinsics.fromHorizontalFov(70f, w, h)
        if (calib != null && calib.size >= 4 && calib[0] > 1f && preCorr != null && physicalId == null) {
            k = fromCalibration(calib, preCorr, w, h); source = "LENS_INTRINSIC_CALIBRATION"
        } else if (focal != null && physSize != null && physicalId == null) {
            k = Intrinsics.fromPhysical(focal, physSize.width, physSize.height, w, h); source = "focal+sensor size"
        } else if (physicalId != null) {
            // Ultrawide physical camera: ~120 degree class lens on S21-S23.
            k = Intrinsics.fromHorizontalFov(105f, w, h); source = "ultrawide estimate"
        }
        return CameraDescription(
            c2.cameraId, physicalId, k, source, orientation,
            tsSource == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME,
        )
    }

    /** Converts calibration (pixels of the pre-correction array) to the centred-crop analysis image. */
    private fun fromCalibration(c: FloatArray, array: Rect, w: Int, h: Int): Intrinsics {
        val aw = array.width().toFloat(); val ah = array.height().toFloat()
        val imgAspect = w.toFloat() / h
        val cropW = if (aw / ah > imgAspect) ah * imgAspect else aw
        val cropH = if (aw / ah > imgAspect) ah else aw / imgAspect
        val offX = (aw - cropW) / 2f; val offY = (ah - cropH) / 2f
        val s = w / cropW
        return Intrinsics(c[0] * s, c[1] * s, (c[2] - offX) * s, (c[3] - offY) * s, w, h)
    }

    companion object { private const val TAG = "DeskVR-Camera" }
}
