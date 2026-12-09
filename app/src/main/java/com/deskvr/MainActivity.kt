package com.deskvr

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.deskvr.debug.DebugActivity
import com.deskvr.settings.GlassTheme
import com.deskvr.settings.SettingsRepository
import com.deskvr.settings.SettingsScreen
import com.deskvr.vr.VrActivity

/** Pre-VR settings screen (Jetpack Compose). */
class MainActivity : ComponentActivity() {

    private lateinit var repo: SettingsRepository
    private var pendingLaunch: Intent? = null

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val cameraOk = result[Manifest.permission.CAMERA] == true || hasPermission(Manifest.permission.CAMERA)
        val target = pendingLaunch
        pendingLaunch = null
        if (cameraOk && target != null) startActivity(target)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i(TAG, "Device model: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE}")
        repo = SettingsRepository(applicationContext)
        setContent {
            GlassTheme {
                SettingsScreen(
                    repo = repo,
                    deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
                    onStartVr = { launchWithPermissions(VrActivity::class.java) },
                    onCalibrate = { launchWithPermissions(VrActivity::class.java) { putExtra(VrActivity.EXTRA_CALIBRATE, true) } },
                    onOpenDebug = { launchWithPermissions(DebugActivity::class.java) },
                    onOpenGallery = { startActivity(Intent(this, com.deskvr.gallery.GalleryActivity::class.java)) },
                )
            }
        }
    }

    private fun hasPermission(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun launchWithPermissions(target: Class<*>, extras: Intent.() -> Unit = {}) {
        val intent = Intent(this, target).apply(extras)
        val needed = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).filterNot { hasPermission(it) }
        if (needed.isEmpty()) {
            startActivity(intent)
        } else {
            pendingLaunch = intent
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    companion object { const val TAG = "DeskVR" }
}
