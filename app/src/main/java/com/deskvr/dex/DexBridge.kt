package com.deskvr.dex

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import com.deskvr.BuildConfig
import com.deskvr.core.dex.Dex
import com.deskvr.core.dex.DexSetup
import com.deskvr.core.dex.DexSetupState
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * DeskVR's side of DeX mode: checks the one-time Shizuku setup, starts the helper
 * ([DexUserService]) and passes calls to it on one background thread (binder calls never run on
 * the GL thread, so the headset view never waits on the helper).
 */
object DexBridge {
    private const val TAG = "DeskVR-Dex"
    const val PERMISSION_REQUEST = 4711

    /** All helper calls, in order, off the GL and UI threads. */
    val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "deskvr-dex").apply { isDaemon = true } }

    @Volatile var service: IDexService? = null
        private set
    @Volatile var status: String = "Not started"
        private set
    private val binding = AtomicBoolean(false)
    private val listeners = ArrayList<(IDexService?) -> Unit>()
    /** Told when a running helper goes away (its process died: every display it made is gone too). */
    private val lostListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun addHelperLostListener(l: () -> Unit) { lostListeners.addIfAbsent(l) }
    fun removeHelperLostListener(l: () -> Unit) { lostListeners.remove(l) }
    /** Lives as long as DeskVR's process: when it dies the helper removes every display it made. */
    private val clientToken = Binder()

    private val args by lazy {
        Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, DexUserService::class.java.name))
            .daemon(false)
            .processNameSuffix("dex")
            .tag("deskvr-dex")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s = binder?.takeIf { it.pingBinder() }?.let { IDexService.Stub.asInterface(it) }
            binding.set(false)
            if (s == null) { status = "Helper didn't answer"; notifyAll(null); return }
            worker.execute {
                try { s.attach(clientToken) } catch (e: Exception) { Log.w(TAG, "attach: ${e.message}") }
                service = s
                status = "Helper running"
                Log.i(TAG, "DeX helper connected (version ${try { s.version() } catch (_: Exception) { -1 }})")
                notifyAll(s)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            val wasRunning = service != null
            service = null
            binding.set(false)
            status = "Helper stopped"
            Log.w(TAG, "DeX helper disconnected")
            notifyAll(null)
            // Screens showing its displays would otherwise stay black for good (they kept the dead
            // display numbers and "reconnected" to nothing).
            if (wasRunning) lostListeners.forEach { try { it() } catch (e: Exception) { Log.w(TAG, "helper-lost listener: ${e.message}") } }
        }
    }

    private fun notifyAll(s: IDexService?) {
        val ls = synchronized(listeners) { listeners.toList().also { listeners.clear() } }
        ls.forEach { it(s) }
    }

    /** Is Shizuku installed / running / allowed? Safe to call from any thread. */
    fun setupState(context: Context): DexSetupState {
        val installed = try {
            context.packageManager.getPackageInfo(Dex.SHIZUKU_PACKAGE, 0); true
        } catch (_: PackageManager.NameNotFoundException) { false }
        val running = try { Shizuku.pingBinder() } catch (_: Throwable) { false }
        if (!running) return DexSetup.state(installed, false, 0, false, false)
        val version = try { Shizuku.getVersion() } catch (_: Throwable) { 0 }
        val permitted = try { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED } catch (_: Throwable) { false }
        val denied = !permitted && try { Shizuku.shouldShowRequestPermissionRationale() } catch (_: Throwable) { false }
        return DexSetup.state(installed, true, version, permitted, denied)
    }

    /** Shows Shizuku's own "Allow DeskVR?" prompt. The answer comes back to [onResult] on the main thread. */
    fun requestPermission(onResult: (Boolean) -> Unit) {
        val l = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                if (requestCode != PERMISSION_REQUEST) return
                Shizuku.removeRequestPermissionResultListener(this)
                onResult(grantResult == PackageManager.PERMISSION_GRANTED)
            }
        }
        try {
            Shizuku.addRequestPermissionResultListener(l)
            Shizuku.requestPermission(PERMISSION_REQUEST)
        } catch (e: Throwable) {
            Shizuku.removeRequestPermissionResultListener(l)
            Log.w(TAG, "Permission request failed: ${e.message}")
            onResult(false)
        }
    }

    /**
     * Starts the helper if needed; [onReady] gets it (or null if DeX mode can't run Android apps now,
     * with [status] saying why). Called from any thread; [onReady] runs on the helper thread.
     */
    fun connect(context: Context, onReady: (IDexService?) -> Unit) {
        service?.takeIf { it.asBinder().isBinderAlive }?.let { s -> worker.execute { onReady(s) }; return }
        val state = setupState(context)
        if (state != DexSetupState.READY) {
            status = DexSetup.steps(state).first()
            worker.execute { onReady(null) }
            return
        }
        synchronized(listeners) { listeners += onReady }
        if (binding.compareAndSet(false, true)) {
            status = "Starting the helper…"
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                try {
                    Shizuku.bindUserService(args, connection)
                } catch (e: Throwable) {
                    binding.set(false)
                    status = "Couldn't start the helper: ${e.message}"
                    Log.w(TAG, status)
                    notifyAll(null)
                }
            }
        }
    }

    /** Stops the helper; its displays (and the apps on them) close with it. */
    fun shutdown() {
        val s = service ?: return
        service = null
        worker.execute {
            try { s.destroy() } catch (_: Exception) { /* the process exits mid-call */ }
            try { Shizuku.unbindUserService(args, connection, true) } catch (_: Throwable) {}
            status = "Not started"
        }
    }

    /** Desktop windows (freeform) are available: built in, or the developer option is on. */
    fun freeformSupported(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT) ||
            Settings.Global.getInt(context.contentResolver, "enable_freeform_support", 0) != 0
}
