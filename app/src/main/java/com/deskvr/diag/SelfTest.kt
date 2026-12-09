package com.deskvr.diag

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.speech.SpeechRecognizer
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.diag.CheckResult
import com.deskvr.core.diag.CheckStatus
import com.deskvr.net.PcApi
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.util.Locale

/**
 * "Check my setup": everything DeskVR needs, checked on the phone, with a plain-words fix for each
 * problem. Runs on a background thread (it opens the hand model and may call the PC).
 */
object SelfTest {
    fun run(ctx: Context, s: DeskVrSettings): List<CheckResult> {
        val out = ArrayList<CheckResult>()
        fun add(title: String, status: CheckStatus, detail: String, fix: String? = null) { out += CheckResult(title, status, detail, fix) }
        fun guard(title: String, block: () -> Unit) {
            try { block() } catch (e: Throwable) { add(title, CheckStatus.FAIL, "Check crashed: ${e.message}", "Copy the debug report and send it.") }
        }

        add("Phone", CheckStatus.INFO, "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")

        guard("Camera permission") {
            val ok = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            if (ok) add("Camera permission", CheckStatus.PASS, "Allowed")
            else add("Camera permission", CheckStatus.FAIL, "Not allowed yet",
                "Tap Start VR and choose \"While using the app\", or open Settings > Apps > DeskVR > Permissions > Camera > Allow.")
        }

        guard("Back camera") {
            val cm = ctx.getSystemService(CameraManager::class.java)
            val back = cm.cameraIdList.filter { cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK }
            if (back.isEmpty()) add("Back camera", CheckStatus.FAIL, "No back camera found", "DeskVR needs the back camera for passthrough and hand tracking.")
            else {
                val c = cm.getCameraCharacteristics(back.first())
                val calib = c.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION) != null
                add("Back camera", CheckStatus.PASS, "${back.size} back camera(s); lens calibration ${if (calib) "available" else "not reported (estimated from focal length)"}")
            }
        }

        guard("Hand tracking model") {
            val size = try { ctx.assets.openFd("hand_landmarker.task").use { it.length } } catch (_: Exception) { -1L }
            if (size < 1_000_000) {
                add("Hand tracking model", CheckStatus.FAIL, "hand_landmarker.task missing from the app", "Reinstall DeskVR.apk from the PC program's download page.")
            } else {
                val t0 = System.nanoTime()
                val lm = HandLandmarker.createFromOptions(ctx, HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").setDelegate(Delegate.CPU).build())
                    .setRunningMode(RunningMode.IMAGE).setNumHands(2).build())
                lm.close()
                val ms = (System.nanoTime() - t0) / 1_000_000
                add("Hand tracking model", CheckStatus.PASS, String.format(Locale.US, "Loads in %d ms (%.1f MB)", ms, size / 1e6))
            }
        }

        guard("Motion sensors") {
            val sm = ctx.getSystemService(SensorManager::class.java)
            val game = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            val gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
            when {
                game != null && gyro != null -> add("Motion sensors", CheckStatus.PASS, "Gyroscope + game rotation vector (${game.name})")
                rot != null -> add("Motion sensors", CheckStatus.WARN, "Using the compass-based rotation sensor; the view may drift near magnets",
                    "Keep the phone away from magnets (some headset clips have them).")
                else -> add("Motion sensors", CheckStatus.FAIL, "No rotation sensor", "This phone can't track head movement.")
            }
        }

        guard("Graphics") {
            val am = ctx.getSystemService(ActivityManager::class.java)
            val gl = am.deviceConfigurationInfo.reqGlEsVersion
            val ver = "${gl shr 16}.${gl and 0xFFFF}"
            if (gl >= 0x30000) add("Graphics", CheckStatus.PASS, "OpenGL ES $ver")
            else add("Graphics", CheckStatus.FAIL, "OpenGL ES $ver", "DeskVR needs OpenGL ES 3.0.")
        }

        guard("Display") {
            @Suppress("DEPRECATION")
            val d = ctx.getSystemService(WindowManager::class.java).defaultDisplay
            val rates = d.supportedModes.map { it.refreshRate.toInt() }.distinct().sorted()
            val max = rates.maxOrNull() ?: 60
            if (max >= 120) add("Display", CheckStatus.PASS, "Refresh rates: ${rates.joinToString()} Hz")
            else add("Display", CheckStatus.WARN, "Max ${max} Hz", "Turn on Settings > Display > Motion smoothness > Adaptive for 120 Hz.")
        }

        guard("Wi-Fi") {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) add("Wi-Fi", CheckStatus.PASS, "Connected to Wi-Fi")
            else add("Wi-Fi", CheckStatus.WARN, "Not on Wi-Fi", "Connect the phone to the same Wi-Fi as your PC to see PC screens.")
        }

        guard("PC program") {
            if (s.pcHost.isBlank()) {
                add("PC program", CheckStatus.WARN, "Not paired yet", "Start DeskVR-PC.exe on your PC, then tap \"Pair with PC\" and scan its QR code.")
            } else {
                val api = PcApi({ s.pcEffectiveHost }, { s.pcPort }, { s.pcToken }, { s.pcCertPin })
                try {
                    val info = api.fetchInfo()
                    add("PC program", CheckStatus.PASS, "Reached ${s.pcHost}:${s.pcPort}: ${info.monitors.size} monitor(s)" +
                        (if (info.windowsSupported) ", window sharing available" else "") + (if (info.video) ", H.264" else ", MJPEG only"))
                    add("PC mouse/keyboard control", CheckStatus.INFO, if (info.controlEnabled) "On" else "Off (default)")
                    add("Encrypted link", if (s.pcCertPin.isEmpty()) CheckStatus.INFO else CheckStatus.PASS,
                        "TLS, security check code ${com.deskvr.core.net.CertPin.checkCode(api.seenFingerprint)}" +
                            if (s.pcCertPin.isEmpty()) " (will be remembered when VR starts)" else " (pinned)")
                } catch (e: Exception) {
                    add("PC program", CheckStatus.FAIL, "Can't reach ${s.pcHost}:${s.pcPort} (${PcApi.explain(e)})",
                        "Make sure DeskVR-PC is running, both devices are on the same Wi-Fi, and Windows Firewall allows DeskVR-PC on Private networks.")
                }
            }
        }

        guard("Voice typing") {
            if (SpeechRecognizer.isRecognitionAvailable(ctx)) add("Voice typing", CheckStatus.PASS, "Speech recognition available")
            else add("Voice typing", CheckStatus.WARN, "No speech service", "Install or enable Google speech services to use the mic key.")
        }

        guard("Temperature and battery") {
            val pm = ctx.getSystemService(PowerManager::class.java)
            val bm = ctx.getSystemService(BatteryManager::class.java)
            val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val thermal = pm.currentThermalStatus
            val st = when {
                thermal >= PowerManager.THERMAL_STATUS_SEVERE -> CheckStatus.FAIL
                thermal >= PowerManager.THERMAL_STATUS_MODERATE || pct in 0..19 -> CheckStatus.WARN
                else -> CheckStatus.PASS
            }
            add("Temperature and battery", st, "Battery $pct%, thermal status $thermal",
                if (st != CheckStatus.PASS) "Let the phone cool down and charge before a long session; use Low-power mode." else null)
        }

        guard("Storage") {
            val free = StatFs(ctx.filesDir.absolutePath).availableBytes / 1_000_000
            if (free > 300) add("Storage", CheckStatus.PASS, "$free MB free")
            else add("Storage", CheckStatus.WARN, "Only $free MB free", "Free some space; web pages need cache room.")
        }

        CrashHandler.pending(ctx)?.let {
            add("Last session", CheckStatus.WARN, "DeskVR closed unexpectedly last time", "Copy the debug report (it includes the crash) and send it.")
        }
        return out
    }
}
