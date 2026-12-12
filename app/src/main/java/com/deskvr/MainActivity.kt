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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.deskvr.debug.DebugActivity
import com.deskvr.diag.CrashHandler
import com.deskvr.diag.CrashScreen
import com.deskvr.diag.SelfTestScreen
import com.deskvr.pair.FirstRunWizard
import com.deskvr.pair.PairScreen
import com.deskvr.settings.GlassTheme
import com.deskvr.settings.SettingsRepository
import com.deskvr.settings.SettingsScreen
import com.deskvr.vr.VrActivity
import kotlinx.coroutines.flow.first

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
                var screen by remember { mutableStateOf(if (CrashHandler.pending(this) != null) "crash" else "settings") }
                LaunchedEffect(Unit) {
                    if (screen == "settings" && !repo.settings.first().firstRunDone) screen = "wizard"
                }
                when (screen) {
                    "crash" -> CrashScreen(CrashHandler.pending(this) ?: "", repo) { screen = "settings" }
                    "selftest" -> SelfTestScreen(repo) { screen = "settings" }
                    "pair" -> PairScreen(repo, this@MainActivity) { screen = "settings" }
                    "wizard" -> FirstRunWizard(
                        repo, this@MainActivity,
                        onStartVr = { screen = "settings"; launchWithPermissions(VrActivity::class.java) },
                        onCalibrate = { screen = "settings"; launchWithPermissions(VrActivity::class.java) { putExtra(VrActivity.EXTRA_CALIBRATE, true) } },
                        onFinish = { screen = "settings" },
                    )
                    else -> SettingsScreen(
                    repo = repo,
                    deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
                    onStartVr = { mode -> launchWithPermissions(VrActivity::class.java) { putExtra(VrActivity.EXTRA_MODE, mode.name) } },
                    onCalibrate = { launchWithPermissions(VrActivity::class.java) { putExtra(VrActivity.EXTRA_CALIBRATE, true) } },
                    onOpenDebug = { launchWithPermissions(DebugActivity::class.java) },
                    onOpenGallery = { startActivity(Intent(this, com.deskvr.gallery.GalleryActivity::class.java)) },
                    onSelfTest = { screen = "selftest" },
                    onPair = { screen = "pair" },
                )
                }
            }
        }
        // CI only (debug builds): the emulator launch check opens the VR view without tapping the UI.
        if (BuildConfig.DEBUG && savedInstanceState == null && intent?.getBooleanExtra(EXTRA_CI_ENTER_VR, false) == true) {
            launchWithPermissions(VrActivity::class.java) { putExtra(VrActivity.EXTRA_CI_NO_HANDS, true) }
        }
    }

    private fun hasPermission(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun launchWithPermissions(target: Class<*>, extras: Intent.() -> Unit = {}) {
        val intent = Intent(this, target).apply(extras)
        val needed = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).filterNot { hasPermission(it) } +
            com.deskvr.net.LocalNetwork.needed(this)
        if (needed.isEmpty()) {
            startActivity(intent)
        } else {
            pendingLaunch = intent
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    companion object {
        const val TAG = "DeskVR"
        const val EXTRA_CI_ENTER_VR = "deskvr.ci_enter_vr"
    }
}
