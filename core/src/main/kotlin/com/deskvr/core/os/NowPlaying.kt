package com.deskvr.core.os

/** What is playing on the phone or the PC. */
data class NowPlaying(val title: String, val artist: String, val app: String, val playing: Boolean, val onPc: Boolean)

/**
 * Reads the phone's media sessions out of Android's `dumpsys media_session` text, which DeskVR's Shizuku helper
 * may run. (The other way, a notification listener, would give DeskVR every notification: Dylan doesn't want
 * notifications in VR, so DeskVR never asks for them.) Tested in NowPlayingTest.
 */
object MediaDump {
    /** The session the media buttons go to: a playing one first, else the first with a title. Null = nothing. */
    fun parse(dump: String, labelOf: (String) -> String = { it }): NowPlaying? {
        val found = ArrayList<NowPlaying>()
        var pkg = ""; var playing = false; var title: String? = null; var artist = ""
        fun flush() {
            val t = title
            if (pkg.isNotEmpty() && !t.isNullOrBlank()) found += NowPlaying(t, artist, labelOf(pkg), playing, onPc = false)
            pkg = ""; playing = false; title = null; artist = ""
        }
        for (raw in dump.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("package=") -> { flush(); pkg = line.removePrefix("package=").trim() }
                pkg.isEmpty() -> Unit
                line.startsWith("state=PlaybackState") -> playing = STATE.find(line)?.groupValues?.get(1)?.let { it == "PLAYING" || it == "3" } ?: false
                line.startsWith("metadata:") -> {
                    val d = line.substringAfter("description=", "")
                    if (d.isNotEmpty() && d != "null") {
                        // "title, artist, album": a title may have commas itself, so the last two are taken off its end.
                        val parts = d.split(", ")
                        val n = parts.size
                        title = (if (n >= 3) parts.subList(0, n - 2).joinToString(", ") else parts[0]).takeIf { it != "null" }
                        artist = (if (n >= 3) parts[n - 2] else parts.getOrElse(1) { "" }).takeIf { it != "null" } ?: ""
                    }
                }
            }
        }
        flush()
        return found.firstOrNull { it.playing } ?: found.firstOrNull()
    }

    /** "state=PLAYING(3)" on newer Android, "state=3" on older. */
    private val STATE = Regex("""\{state=([A-Z]+|\d+)""")
}
