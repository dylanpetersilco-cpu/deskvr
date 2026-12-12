package com.deskvr.diag

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Process
import android.provider.MediaStore
import com.deskvr.BuildConfig
import com.deskvr.core.config.DeskVrSettings
import com.deskvr.core.diag.CheckResult
import com.deskvr.core.diag.DebugReport

/** Builds the debug report and puts it on the clipboard and/or in the phone's Download folder. */
object DebugReportWriter {
    const val FILE_NAME = "DeskVR-debug-report.txt"

    fun build(ctx: Context, settings: DeskVrSettings, checks: List<CheckResult>): String {
        val sections = LinkedHashMap<String, String>()
        CrashHandler.pending(ctx)?.let { sections["Last crash"] = it }
        PerfReportFile.load(ctx)?.let { sections["Last VR session performance (measured on this phone)"] = it }
        sections["Recent log"] = recentLog()
        return DebugReport.build(
            "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.BUILD_TYPE}",
            "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE}",
            checks, settings.toString(), sections,
        )
    }

    /** This app's own recent log lines (no other apps' logs are readable or included). */
    private fun recentLog(): String = try {
        val p = ProcessBuilder("logcat", "-d", "-t", "300", "--pid=${Process.myPid()}").redirectErrorStream(true).start()
        p.inputStream.bufferedReader().use { it.readText() }.takeLast(40_000)
    } catch (e: Exception) { "(log unavailable: ${e.message})" }

    fun copyToClipboard(ctx: Context, text: String) {
        val cm = ctx.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("DeskVR debug report", text))
    }

    /** Saves to Download/DeskVR-debug-report.txt (visible in My Files > Downloads). Returns a description of where. */
    fun saveToDownloads(ctx: Context, text: String): String {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, FILE_NAME)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Couldn't create the file")
        resolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
        return "My Files > Downloads > $FILE_NAME"
    }
}
