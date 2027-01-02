package com.deskvr.dex

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.input.InputManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import androidx.annotation.RequiresApi
import com.deskvr.core.dex.DexLaunch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * The DeX mode helper. Shizuku starts this class in a separate process that runs as Android's
 * "shell" user (the same rights `adb shell` has), with no PC and no root. That is what lets it:
 * - make a TRUSTED virtual display (ordinary apps may only make private ones, which other apps
 *   can't open on), drawing straight into a DeskVR texture through the Surface it is given;
 * - open any installed app on that display (`am start --display`), in desktop windows;
 * - inject touches, wheel, keys and text into that display.
 *
 * The display flags, the shell-package context and the input injection follow scrcpy's server
 * (Genymobile/scrcpy, Apache-2.0: NewDisplayCapture, FakeContext, wrappers/InputManager,
 * wrappers/WindowManager), adapted to run inside a Shizuku user service. See THIRD_PARTY.md.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "BlockedPrivateApi")
class DexUserService(private val given: Context?) : IDexService.Stub() {

    /** Shizuku older than v13 uses the no-argument constructor. */
    constructor() : this(null)

    private val displays = ConcurrentHashMap<Int, VirtualDisplay>()
    @Volatile private var lastErr = ""
    private val shell: Context by lazy { ShellContext(given ?: systemContext()) }
    private val displayManager: DisplayManager by lazy {
        val ctor = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
        ctor.isAccessible = true
        ctor.newInstance(shell)
    }
    private val inputManager: InputManager by lazy { shell.getSystemService(Context.INPUT_SERVICE) as InputManager }
    private val injectMethod by lazy { InputManager::class.java.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType) }
    private val setDisplayIdMethod by lazy { InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType) }

    override fun destroy() {
        releaseAll()
        exitProcess(0)
    }

    override fun attach(client: IBinder?) {
        // DeskVR crashed or was closed without saying goodbye: take the displays away (their apps go
        // with them) and stop, so nothing keeps drawing in the background.
        client?.linkToDeath({ Log.i(TAG, "DeskVR went away: removing its displays"); releaseAll(); exitProcess(0) }, 0)
    }

    override fun createDisplay(name: String?, width: Int, height: Int, dpi: Int, surface: Surface?, desktop: Boolean): Int = guard(-1) {
        val vd = displayManager.createVirtualDisplay(name ?: "DeskVR", width, height, dpi, surface, flags(desktop))
            ?: throw IllegalStateException("the phone refused to make a display")
        val id = vd.display.displayId
        displays[id] = vd
        // Keyboards that appear for a text box show inside that display (in the headset), not on the
        // phone's own screen over the VR view.
        setImePolicy(id, IME_POLICY_LOCAL)
        Log.i(TAG, "Display $id ${width}x$height@$dpi desktop=$desktop")
        id
    }

    override fun setSurface(displayId: Int, surface: Surface?) { guard(Unit) { displays[displayId]?.surface = surface } }

    override fun releaseDisplay(displayId: Int) { guard(Unit) { displays.remove(displayId)?.release() } }

    override fun launchApp(displayId: Int, component: String?, freeform: Boolean): String = guard("helper error") {
        val c = component ?: throw IllegalArgumentException("no app")
        exec(DexLaunch.forApp(c, displayId, freeform)) ?: ""
    }.let { if (it.isNotEmpty() && freeform && component != null) launchApp(displayId, component, false) else it }

    override fun openUrl(displayId: Int, url: String?, freeform: Boolean): String = guard("helper error") {
        exec(DexLaunch.forUrl(url ?: throw IllegalArgumentException("no address"), displayId, freeform)) ?: ""
    }.let { if (it.isNotEmpty() && freeform && url != null) openUrl(displayId, url, false) else it }

    /** Runs `am start …` (argument list, no shell); null when it worked, else the reason. */
    private fun exec(cmd: List<String>): String? {
        val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
        // Wait first, then read: reading to the end blocked until `am` exited, so the time limit never
        // applied and a stuck `am` froze every later helper call. Its output is a few lines (far below
        // the pipe's buffer), so waiting before reading cannot deadlock.
        if (!p.waitFor(10, TimeUnit.SECONDS)) { p.destroyForcibly(); return "the phone took too long" }
        val out = p.inputStream.bufferedReader().readText()
        return if (DexLaunch.failed(p.exitValue(), out)) DexLaunch.reason(out).also { Log.w(TAG, "am: $out") } else null
    }

    override fun touch(displayId: Int, action: Int, x: Float, y: Float, downTime: Long) = guard(Unit) {
        val now = SystemClock.uptimeMillis()
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coords = arrayOf(MotionEvent.PointerCoords().apply {
            this.x = x; this.y = y; pressure = if (action == MotionEvent.ACTION_UP) 0f else 1f; size = 1f
        })
        val ev = MotionEvent.obtain(downTime, now, action, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        inject(ev, displayId)
        ev.recycle()
    }

    override fun key(displayId: Int, action: Int, keyCode: Int, metaState: Int, repeat: Int, downTime: Long) = guard(Unit) {
        val ev = KeyEvent(downTime, SystemClock.uptimeMillis(), action, keyCode, repeat, metaState,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
        inject(ev, displayId)
    }

    override fun text(displayId: Int, text: String?) = guard(Unit) {
        val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
        for (ch in text.orEmpty()) {
            // Characters the virtual keyboard map can't type (emoji, most accents) are skipped.
            val events = map.getEvents(charArrayOf(ch)) ?: continue
            for (e in events) inject(KeyEvent.changeTimeRepeat(e, SystemClock.uptimeMillis(), 0), displayId)
        }
    }

    override fun lastError(): String = lastErr

    /** Only the first part: with many apps the text is long, and a binder call carries at most ~1 MB. */
    override fun mediaSessions(): String = guard("") {
        val p = ProcessBuilder("dumpsys", "media_session").redirectErrorStream(true).start()
        val out = StringBuilder()
        p.inputStream.bufferedReader().use { r ->
            val buf = CharArray(4096)
            while (out.length < 60_000) { val n = r.read(buf); if (n < 0) break; out.append(buf, 0, n) }
        }
        p.destroy()
        out.toString()
    }

    override fun version(): Int = com.deskvr.BuildConfig.VERSION_CODE

    private fun inject(ev: InputEvent, displayId: Int) {
        setDisplayIdMethod.invoke(ev, displayId)
        val ok = injectMethod.invoke(inputManager, ev, INJECT_ASYNC) as Boolean
        if (!ok) lastErr = "input was refused on display $displayId"
    }

    private fun releaseAll() {
        for (id in displays.keys.toList()) try { displays.remove(id)?.release() } catch (_: Exception) {}
    }

    /** Same flags as scrcpy's `--new-display`, by Android version. */
    private fun flags(desktop: Boolean): Int {
        var f = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or
            FLAG_SUPPORTS_TOUCH or FLAG_ROTATES_WITH_CONTENT or FLAG_DESTROY_CONTENT_ON_REMOVAL or
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        // The desktop gets the system's home screen and navigation buttons where the phone offers them.
        if (desktop) f = f or FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS
        if (Build.VERSION.SDK_INT >= 33) {
            f = f or FLAG_TRUSTED or FLAG_OWN_DISPLAY_GROUP or FLAG_ALWAYS_UNLOCKED or FLAG_TOUCH_FEEDBACK_DISABLED
            if (Build.VERSION.SDK_INT >= 34) f = f or FLAG_OWN_FOCUS or FLAG_DEVICE_DISPLAY_GROUP
        }
        return f
    }

    private fun setImePolicy(displayId: Int, policy: Int) {
        try {
            val binder = Class.forName("android.os.ServiceManager").getDeclaredMethod("getService", String::class.java).invoke(null, "window") as IBinder
            val wm = Class.forName("android.view.IWindowManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            if (Build.VERSION.SDK_INT >= 31) wm.javaClass.getMethod("setDisplayImePolicy", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(wm, displayId, policy)
            else wm.javaClass.getMethod("setShouldShowIme", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType).invoke(wm, displayId, policy == IME_POLICY_LOCAL)
        } catch (e: Exception) {
            Log.w(TAG, "Keyboard placement not set: ${e.cause?.message ?: e.message}")
        }
    }

    private inline fun <T> guard(fallback: T, block: () -> T): T = try {
        lastErr = ""
        block()
    } catch (e: Throwable) {
        val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
        lastErr = "${cause.javaClass.simpleName}: ${cause.message}".take(200)
        Log.w(TAG, "DeX helper: $lastErr")
        fallback
    }

    /**
     * Context that says it is the shell package: the system checks that the package a caller names
     * belongs to the caller's user id (shell here). Like scrcpy's FakeContext.
     */
    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName(): String = SHELL_PACKAGE
        override fun getOpPackageName(): String = SHELL_PACKAGE
        override fun getApplicationContext(): Context = this
        @RequiresApi(31)
        override fun getAttributionSource(): AttributionSource =
            AttributionSource.Builder(SHELL_UID).setPackageName(SHELL_PACKAGE).build()
    }

    companion object {
        private const val TAG = "DeskVR-DexHelper"
        private const val SHELL_PACKAGE = "com.android.shell"
        private const val SHELL_UID = 2000
        private const val INJECT_ASYNC = 0
        private const val IME_POLICY_LOCAL = 0
        // Hidden DisplayManager flags (values from AOSP, as used by scrcpy).
        private const val FLAG_SUPPORTS_TOUCH = 1 shl 6
        private const val FLAG_ROTATES_WITH_CONTENT = 1 shl 7
        private const val FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
        private const val FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS = 1 shl 9
        private const val FLAG_TRUSTED = 1 shl 10
        private const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11
        private const val FLAG_ALWAYS_UNLOCKED = 1 shl 12
        private const val FLAG_TOUCH_FEEDBACK_DISABLED = 1 shl 13
        private const val FLAG_OWN_FOCUS = 1 shl 14
        private const val FLAG_DEVICE_DISPLAY_GROUP = 1 shl 15

        private fun systemContext(): Context {
            val at = Class.forName("android.app.ActivityThread")
            val thread = at.getMethod("currentActivityThread").invoke(null) ?: at.getMethod("systemMain").invoke(null)
            return at.getMethod("getSystemContext").invoke(thread) as Context
        }
    }
}
