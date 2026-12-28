package com.deskvr.vr

import android.opengl.GLSurfaceView
import android.os.Build
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.util.Log
import com.deskvr.diag.PerfReportFile
import android.view.KeyEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.deskvr.BuildConfig
import com.deskvr.camera.ArCoreCamera
import com.deskvr.camera.CameraController
import com.deskvr.camera.Passthrough
import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.config.HandCompute
import com.deskvr.core.config.StartMode
import com.deskvr.feedback.Feedback
import com.deskvr.hand.HandTracker
import com.deskvr.hand.RemoteHands
import com.deskvr.head.HeadTracker
import com.deskvr.input.DictationController
import com.deskvr.net.PcApi
import com.deskvr.perf.ThermalMonitor
import com.deskvr.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * The VR session: landscape, immersive, screen kept on, 120 Hz requested, sustained performance.
 * Owns the sensors, camera and hand tracker; the GL thread owns [VrScene].
 */
class VrActivity : ComponentActivity(), SceneHost {
    private lateinit var repo: SettingsRepository
    private lateinit var glView: GLSurfaceView
    private lateinit var scene: VrScene
    private lateinit var head: HeadTracker
    private lateinit var hands: HandTracker
    private lateinit var thermal: ThermalMonitor
    private lateinit var dictation: DictationController
    private val passthrough = Passthrough()
    private var camera: CameraController? = null
    /** Position tracking (Settings): ARCore owns the camera instead of CameraX. */
    private var ar: ArCoreCamera? = null
    private var arFailed = false
    private var surfaceReady = false
    /** Double-tap on the goggles: fades your real room in and out over a virtual environment. */
    private lateinit var taps: com.deskvr.env.TapSensor
    @Volatile private var settings = DeskVrSettings()
    /** Phone-only DeX mode, chosen on the start screen (no PC is contacted at all). */
    private var dexMode = false
    @Volatile private var displayRotation = Surface.ROTATION_90
    @Volatile private var widthMeters = 0.15f
    @Volatile private var headroom = Float.NaN
    private var lastHeadroomMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.i(TAG, "Starting VR on ${Build.MANUFACTURER} ${Build.MODEL}")
        repo = SettingsRepository(applicationContext)
        settings = repo.loadBlocking()
        dexMode = intent?.getStringExtra(EXTRA_MODE) == StartMode.DEX.name
        Log.i(TAG, "Mode: ${if (dexMode) "DeX (phone only)" else "Windows PC"}")
        // CI only (debug builds): the emulator runs DeskVR's arm64 code through ARM translation, which aborts
        // inside MediaPipe's inference (a CPU register it can't emulate), so the launch check runs with hands off.
        if (BuildConfig.DEBUG && intent?.getBooleanExtra(EXTRA_CI_NO_HANDS, false) == true) {
            settings = settings.copy(handTrackingEnabled = false)
        }
        // Whichever way round the phone sits in the goggles, the phone's own gravity sensor picks the landscape
        // that is upright (16 Dec: the saved "buttons facing down" no longer matched how the phone sat, so the
        // camera picture and head tracking were 180 degrees out and the screens looked "sideways").
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        passthrough.extraTurnDeg = settings.cameraTurnDeg
        passthrough.mirror = settings.cameraMirror

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        thermal = ThermalMonitor(this)
        if (thermal.sustainedSupported) window.setSustainedPerformanceMode(true)

        @Suppress("DEPRECATION")
        displayRotation = windowManager.defaultDisplay.rotation
        passthrough.displayRotationDegrees = rotationDegrees(displayRotation)
        val dm = resources.displayMetrics
        val dpi = (dm.xdpi + dm.ydpi) / 2f
        widthMeters = maxOf(dm.widthPixels, dm.heightPixels) / dpi * 0.0254f

        head = HeadTracker(this) { displayRotation }
        hands = HandTracker(applicationContext)
        hands.enabled = settings.handTrackingEnabled
        hands.preferGpu = settings.handModelGpu
        val pcApi = PcApi({ settings.pcEffectiveHost }, { settings.pcPort }, { settings.pcToken }, { settings.pcCertPin }) { fp ->
            // Paired before the encrypted link existed (or by typing a token): keep the PC's key from now on.
            settings = settings.copy(pcCertPin = fp)
            lifecycleScope.launch(Dispatchers.IO) { repo.savePcCertPin(fp) }
        }
        val feedback = Feedback(this)
        taps = com.deskvr.env.TapSensor(this) { glView.queueEvent { scene.onHeadsetDoubleTap() } }
        scene = VrScene(this, settings, head, hands, passthrough, feedback, pcApi, this, dexMode)
        // Thin client: the hand model runs on the PC when paired; the phone's own model loads only if the PC can't.
        // DeX mode has no PC: hands are always found on the phone.
        val handsOnPc = !dexMode && settings.handCompute == HandCompute.PC && pcApi.configured
        if (handsOnPc) hands.remote = RemoteHands(pcApi) { scene.pcControlPort() }
        if (intent?.getBooleanExtra(EXTRA_CALIBRATE, false) == true) scene.startCalibration()
        // CI only: the emulator check also runs cinema mode, the tabletop and the third-person camera.
        if (BuildConfig.DEBUG && intent?.getBooleanExtra(EXTRA_CI_NO_HANDS, false) == true) scene.ciExerciseNewFeatures()
        dictation = DictationController(this,
            onText = { text -> glView.queueEvent { scene.typeText(text) } },
            onState = { listening, msg -> glView.queueEvent { scene.setListening(listening, msg) } },
        )

        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            // RGBA8888 + depth, recordable when the phone allows: "Record" draws the same GL context into the video encoder.
            setEGLConfigChooser(com.deskvr.record.RecordableConfigChooser())
            preserveEGLContextOnPause = true
            setRenderer(object : GLSurfaceView.Renderer {
                override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                    scene.onSurfaceCreated()
                    runOnUiThread { surfaceReady = true; startCamera() }
                }
                override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) = scene.onSurfaceChanged(width, height)
                override fun onDrawFrame(gl: GL10?) = scene.onDrawFrame()
            })
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            keepScreenOn = true
        }
        glView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = applyFrameRate(settings.effective().refreshHz)
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
            override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
        })
        setContentView(glView)
        setRefreshRate(settings.effective().refreshHz)
        hands.start(lazy = handsOnPc)
        hands.lastError?.let { Log.e(TAG, it) }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        @Suppress("DEPRECATION")
        val r = windowManager.defaultDisplay.rotation
        if (r != displayRotation) {
            Log.i(TAG, "Display rotation now $r")
            displayRotation = r
            passthrough.displayRotationDegrees = rotationDegrees(r)
            ar?.displayRotationChanged()
        }
    }

    private fun rotationDegrees(r: Int) = when (r) {
        Surface.ROTATION_90 -> 90; Surface.ROTATION_180 -> 180; Surface.ROTATION_270 -> 270; else -> 0
    }

    private fun startCamera() {
        if (camera != null) return
        if (settings.positionTracking && !arFailed) {
            val a = ar ?: ArCoreCamera(this, hands, passthrough, { displayRotation }, settings.passthroughHighRes).also { created ->
                created.onCameraDescribed = { desc -> scene.onCameraReady(desc) }
                ar = created
            }
            if (a.running) return
            when (a.start()) {
                ArCoreCamera.Start.RUNNING -> { scene.arCamera = a; return }
                ArCoreCamera.Start.INSTALLING -> return // Play Store is open; onResume tries again
                ArCoreCamera.Start.FAILED -> {
                    arFailed = true
                    scene.arCamera = null
                    scene.notice("Position tracking is off: ${a.lastError}. Using head rotation only.")
                }
            }
        }
        val c = CameraController(this, this, settings.cameraLens, displayRotation, settings.passthroughHighRes)
        camera = c
        c.start(
            passthrough.surfaceProvider(this), hands,
            onReady = { desc -> scene.onCameraReady(desc) },
            onError = { msg -> Log.e(TAG, msg) },
        )
    }

    override fun onResume() {
        super.onResume()
        head.start()
        taps.start()
        thermal.start()
        glView.onResume()
        // ARCore is resumed by hand (CameraX follows the activity's lifecycle by itself).
        if (surfaceReady && settings.positionTracking && camera == null) startCamera()
        scene.startEventPolling()
    }

    override fun onPause() {
        // Leaving VR (home button, phone call, screen off) ends a recording and saves what was recorded.
        scene.stopRecording("VR paused")
        glView.onPause()
        // The GL thread is paused now, so the scene's numbers can be read safely.
        val report = scene.perfReport()
        Thread { try { PerfReportFile.save(this, report) } catch (e: Exception) { Log.w("DeskVR-Perf", "not saved", e) } }.start()
        ar?.pause()
        scene.stopEventPolling()
        head.stop()
        taps.stop()
        thermal.stop()
        dictation.stop()
        super.onPause()
    }

    override fun onDestroy() {
        camera?.stop()
        ar?.release()
        hands.remote?.close()
        hands.close()
        dictation.release()
        // The GL thread ends as soon as the view is taken off the window, right after this: wait for the
        // scene to be closed (microphone, encoder, PC links), or it could end before it got there.
        val released = java.util.concurrent.CountDownLatch(1)
        glView.queueEvent { try { scene.release() } finally { released.countDown() } }
        if (!released.await(600, java.util.concurrent.TimeUnit.MILLISECONDS)) Log.w(TAG, "scene not released in time")
        // Leaving VR (DeX mode, or PC mode with the phone screen open): the helper removes its phone
        // displays (and closes the apps on them), so nothing keeps drawing in the background.
        if (isFinishing) { com.deskvr.content.DexDisplayContent.forgetAll(); com.deskvr.dex.DexBridge.shutdown() }
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) WindowInsetsControllerCompat(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
    }

    /**
     * Volume-down recenters; other keys (Bluetooth keyboard) go to the focused screen. A system Back
     * (virtual device) still goes to the framework / OnBackPressedDispatcher (predictive back); only a
     * physical keyboard's Back key is routed to the screen.
     */
    // RestrictedApi: known lint false positive for super.dispatchKeyEvent in androidx ComponentActivity.
    @android.annotation.SuppressLint("GestureBackNavigation", "RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) head.requestRecenter()
                return true
            }
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_POWER -> return super.dispatchKeyEvent(event)
            KeyEvent.KEYCODE_BACK -> if (event.device?.isVirtual != false) return super.dispatchKeyEvent(event)
        }
        val copy = KeyEvent(event)
        glView.queueEvent { scene.onKeyEvent(copy) }
        return true
    }

    // ---------------------------------------------------------------- SceneHost (called on GL thread)

    override fun saveSettings(s: DeskVrSettings) {
        settings = s
        lifecycleScope.launch(Dispatchers.IO) { repo.save(s) }
    }

    override fun saveLayout(text: String) {
        lifecycleScope.launch(Dispatchers.IO) { repo.saveLayout(text, dexMode) }
    }

    override fun loadLayout(): String = repo.loadLayoutBlocking(dexMode)

    override fun saveWorkspace(slot: Int, text: String) {
        lifecycleScope.launch(Dispatchers.IO) { repo.saveWorkspace(slot, text) }
    }

    override fun loadWorkspace(slot: Int): String = repo.loadWorkspaceBlocking(slot)

    override fun exit() = runOnUiThread { finish() }

    override fun toggleDictation() = runOnUiThread { dictation.toggle() }

    override fun setRefreshRate(hz: Int) = runOnUiThread {
        @Suppress("DEPRECATION")
        val display = windowManager.defaultDisplay
        val current = display.mode
        val best = display.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .minByOrNull { kotlin.math.abs(it.refreshRate - hz) }
        if (best != null) {
            window.attributes = window.attributes.also { it.preferredDisplayModeId = best.modeId }
            Log.i(TAG, "Requested display mode ${best.modeId}: ${best.refreshRate} Hz")
        }
        applyFrameRate(hz)
    }

    private fun applyFrameRate(hz: Int) {
        if (Build.VERSION.SDK_INT >= 30 && ::glView.isInitialized) {
            try { glView.holder.surface.setFrameRate(hz.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_DEFAULT) } catch (_: Exception) {}
        }
    }

    override fun thermalStatus(): Int = thermal.status

    override fun displayRefreshHz(): Float = try {
        @Suppress("DEPRECATION") windowManager.defaultDisplay.refreshRate
    } catch (_: Exception) { 0f }

    override fun thermalHeadroom(): Float {
        val now = System.currentTimeMillis()
        if (now - lastHeadroomMs > 2000) { lastHeadroomMs = now; headroom = thermal.headroom() }
        return headroom
    }

    override val displayWidthMeters: Float get() = widthMeters

    companion object {
        private const val TAG = "DeskVR"
        /** Intent extra: start the reach calibration as soon as VR opens. */
        const val EXTRA_CALIBRATE = "com.deskvr.CALIBRATE"
        /** StartMode name: "PC" (default) or "DEX". */
        const val EXTRA_MODE = "com.deskvr.MODE"
        const val EXTRA_CI_NO_HANDS = "deskvr.ci_no_hands"
    }

    // Battery and volume come from sticky system state; safe to read from the GL thread.
    override fun battery(): Pair<Int, Boolean> {
        val i = registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)) ?: return -1 to false
        val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100)
        val st = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        return pct to (st == android.os.BatteryManager.BATTERY_STATUS_CHARGING || st == android.os.BatteryManager.BATTERY_STATUS_FULL)
    }

    override fun batteryTempC(): Float {
        val i = registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)) ?: return Float.NaN
        val t = i.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        return if (t == Int.MIN_VALUE) Float.NaN else t / 10f
    }

    private val audio by lazy { getSystemService(android.media.AudioManager::class.java) }

    override fun mediaVolume(): Float {
        val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() / max
    }

    override fun setMediaVolume(v: Float) {
        val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
        val idx = (v.coerceIn(0f, 1f) * max).toInt()
        if (idx != audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)) audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, idx, 0)
    }

    /** A physical alphabetic keyboard is attached (Bluetooth keyboards report this; no extra permission needed). */
    override fun keyboardConnected(): Boolean {
        val c = resources.configuration
        return c.keyboard == android.content.res.Configuration.KEYBOARD_QWERTY &&
            c.hardKeyboardHidden == android.content.res.Configuration.HARDKEYBOARDHIDDEN_NO
    }

    override fun openSettings() = runOnUiThread {
        startActivity(android.content.Intent(this, com.deskvr.MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }
}
