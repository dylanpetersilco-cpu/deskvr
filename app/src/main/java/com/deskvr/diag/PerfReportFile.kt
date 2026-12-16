package com.deskvr.diag

import android.content.Context
import java.io.File

/** The measured performance of the last VR session, kept in app storage and added to the debug report. */
object PerfReportFile {
    fun file(ctx: Context) = File(ctx.filesDir, "perf-last-session.txt")

    fun save(ctx: Context, text: String) { file(ctx).writeText(text) }

    fun load(ctx: Context): String? = file(ctx).takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }
}
