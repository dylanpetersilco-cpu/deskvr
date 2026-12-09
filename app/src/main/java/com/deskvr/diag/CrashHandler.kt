package com.deskvr.diag

import android.content.Context
import android.os.Build
import android.util.Log
import com.deskvr.BuildConfig
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves the stack trace of a crash to the app's private storage, then lets Android close the app
 * as usual. On the next start the settings screen shows a friendly "DeskVR closed unexpectedly"
 * card with "Copy debug report". Nothing is uploaded anywhere and no third-party service is used.
 */
object CrashHandler {
    private const val TAG = "DeskVR-Crash"

    fun file(ctx: Context) = File(File(ctx.filesDir, "crash"), "last_crash.txt")

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try { write(app, thread, error) } catch (_: Throwable) {}
            previous?.uncaughtException(thread, error)
        }
    }

    private fun write(ctx: Context, thread: Thread, error: Throwable) {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        val text = buildString {
            appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}")
            appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
            appendLine("Thread: ${thread.name}")
            append(sw.toString().take(60_000))
        }
        val f = file(ctx)
        f.parentFile?.mkdirs()
        f.writeText(text)
        Log.e(TAG, "Crash saved to ${f.absolutePath}")
    }

    /** The saved crash from last time, or null. */
    fun pending(ctx: Context): String? = file(ctx).takeIf { it.exists() }?.readText()

    fun clear(ctx: Context) { file(ctx).delete() }
}
