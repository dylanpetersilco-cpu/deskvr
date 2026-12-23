package com.deskvr.os

import android.content.ContentUris
import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.KeyEvent
import com.deskvr.core.dex.DexApp
import com.deskvr.core.os.AppLibrary
import com.deskvr.core.os.FileItem
import com.deskvr.core.os.FileKind
import com.deskvr.core.os.Files
import com.deskvr.core.os.LibraryApp
import com.deskvr.core.os.MediaDump
import com.deskvr.core.os.NowPlaying
import com.deskvr.core.os.PcApp
import com.deskvr.dex.DexApps
import com.deskvr.dex.DexBridge
import com.deskvr.net.PcApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * What Home shows, gathered off the GL thread from the phone and the PC: the app library, whether the PC is
 * there, files, and what is playing. Results are handed over with [post] (the GL thread), where all fields live.
 */
class HomeData(private val context: Context, private val pcApi: PcApi, private val post: (() -> Unit) -> Unit) {
    /** The whole library, A to Z (until the first load only DeskVR's own tools and the websites). */
    var apps: List<LibraryApp> = AppLibrary.build(emptyList(), emptyList(), context.packageName); private set
    var phoneApps: List<DexApp> = emptyList(); private set
    /** A PC has been paired, there or not. */
    val pcPaired: Boolean get() = pcApi.configured
    /** The PC answered the last question. */
    var pcOnline = false; private set
    /** The PC answers but won't open or list anything: "Allow mouse and keyboard control" is off there. */
    var pcControlOff = false; private set
    var playing: NowPlaying? = null; private set
    /** Told (GL thread) when the library or the PC's state changed. */
    var onChange: () -> Unit = {}
    /** Told (GL thread) when the PC comes back. */
    var onPcBack: () -> Unit = {}

    private val pcFile = File(context.filesDir, "os/pc_apps.json")
    private val phoneWorker = Executors.newSingleThreadExecutor { r -> Thread(r, "deskvr-home").apply { isDaemon = true } }
    private val pcWorker = Executors.newSingleThreadExecutor { r -> Thread(r, "deskvr-home-pc").apply { isDaemon = true } }
    private var pcApps: List<PcApp> = emptyList()
    private var pcListed = false
    private var pcBusy = false
    private var mediaBusy = false
    private var lastPollMs = 0L
    private var phonePlaying: NowPlaying? = null
    private var pcPlaying: NowPlaying? = null

    /** Reads the phone's apps again (new ones may have been installed) and the PC's list as last saved. */
    fun refresh() = phoneWorker.execute {
        val phone = try { DexApps.load(context) } catch (e: Exception) { Log.w(TAG, "phone apps: ${e.message}"); emptyList() }
        val saved = try {
            JSONArray(pcFile.readText()).let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { PcApp(it.getString("id"), it.getString("name")) } } }
        } catch (_: Exception) { emptyList() }
        post { phoneApps = phone; if (pcApps.isEmpty()) pcApps = saved; rebuild() }
    }

    private fun rebuild() { apps = AppLibrary.build(phoneApps, pcApps, context.packageName); onChange() }

    /** While Home is open (or something waits for the PC): is the PC there, and what is playing? Every few seconds. */
    fun poll(nowMs: Long, media: Boolean) {
        if (lastPollMs != 0L && nowMs - lastPollMs < POLL_MS) return
        lastPollMs = nowMs
        pollPc()
        if (media) pollPhoneMedia()
    }

    /** The next [poll] asks straight away. */
    fun pollSoon() { lastPollMs = 0L }

    private fun pollPc() {
        if (!pcApi.configured) { if (pcOnline) { pcOnline = false; pcPlaying = null; choosePlaying(); onChange() }; return }
        if (pcBusy) return
        pcBusy = true
        val list = !pcListed
        pcWorker.execute {
            var online = true; var off = false; var now: NowPlaying? = null; var found: List<PcApp>? = null
            try {
                now = pcApi.homePlaying()
                // Slow the first time (Windows gathers its Start menu); late is not the same as gone.
                if (list) found = try { pcApi.homeApps().ifEmpty { null } } catch (e: java.io.IOException) { Log.d(TAG, "PC programs: ${e.message}"); null }
            } catch (_: PcApi.ControlOff) { off = true
            } catch (e: java.io.IOException) { online = false
            } catch (e: Exception) { Log.d(TAG, "PC: ${e.message}") } // answered, but e.g. an older PC app
            if (found != null) try {
                pcFile.parentFile?.mkdirs()
                pcFile.writeText(JSONArray(found.map { JSONObject().put("id", it.id).put("name", it.name) }).toString())
            } catch (e: Exception) { Log.w(TAG, "PC app list not saved: ${e.message}") }
            post {
                pcBusy = false
                val back = online && !pcOnline
                val changed = pcOnline != online || pcControlOff != off
                pcOnline = online; pcControlOff = off; pcPlaying = now
                if (!online) pcListed = false // it may have new programs when it returns
                if (found != null) { pcListed = true; pcApps = found; rebuild() } else if (changed) onChange()
                choosePlaying()
                if (back) onPcBack()
            }
        }
    }

    private fun pollPhoneMedia() {
        val s = DexBridge.service
        if (s == null) { phonePlaying = null; choosePlaying(); return }
        if (mediaBusy) return
        mediaBusy = true
        DexBridge.worker.execute {
            val p = try { MediaDump.parse(s.mediaSessions()) { pkg -> labelOf(pkg) } } catch (e: Exception) { null }
            post { mediaBusy = false; phonePlaying = p; choosePlaying() }
        }
    }

    private fun labelOf(pkg: String): String = try {
        context.packageManager.let { pm -> pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }
    } catch (_: Exception) { "" }

    /** The one that is playing; with both or neither, the phone's. */
    private fun choosePlaying() { playing = listOfNotNull(phonePlaying, pcPlaying).let { l -> l.firstOrNull { it.playing } ?: l.firstOrNull() } }

    /** [action]: "toggle", "next" or "previous", on whichever device is playing. */
    fun media(action: String) {
        val p = playing
        if (p?.onPc == true) pcWorker.execute { try { pcApi.homeMedia(action) } catch (e: Exception) { Log.w(TAG, "PC media: ${e.message}") } }
        else {
            // Like the button on a headphone cable: Android hands it to the app that is playing.
            val code = when (action) { "next" -> KeyEvent.KEYCODE_MEDIA_NEXT; "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE }
            val am = context.getSystemService(AudioManager::class.java)
            val t = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
            am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
        }
        // Show the change at once; the next answer confirms it.
        if (p != null && action == "toggle") playing = p.copy(playing = !p.playing)
        lastPollMs = SystemClock.uptimeMillis() - POLL_MS + 700L
    }

    // ------------------------------------------------------------------ files

    /** What is in [folder] (null = the start: phone and PC side by side), or a reason it can't be shown. */
    fun files(folder: FileItem?, done: (List<FileItem>, String) -> Unit) {
        val onPc = folder?.onPc == true
        (if (onPc) pcWorker else phoneWorker).execute {
            var note = ""
            val list = try {
                when {
                    folder == null -> ROOT
                    onPc -> Files.sorted(pcApi.homeFiles(folder.path))
                    else -> phoneFiles(folder.path)
                }
            } catch (e: SecurityException) { note = "Allow photos and videos for DeskVR in the phone's settings first."; emptyList()
            } catch (e: Exception) { note = if (onPc) PcApi.explain(e) else "Couldn't read this folder."; emptyList() }
            if (list.isEmpty() && note.isEmpty()) note = if (onPc || mediaAllowed()) "Nothing here." else "Allow photos and videos for DeskVR in the phone's settings first."
            post { done(list, note) }
            if (folder == null && pcApi.configured) pcWorker.execute {
                val pc = try { pcApi.homeFiles("") } catch (_: Exception) { emptyList() }
                if (pc.isNotEmpty()) post { done(ROOT + pc, "") }
            }
        }
    }

    private fun mediaAllowed(): Boolean = (MEDIA_PERMISSIONS + "android.permission.READ_MEDIA_VISUAL_USER_SELECTED").any { context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }

    private fun phoneFiles(path: String): List<FileItem> {
        val images = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        return when {
            path == "phone:photos" -> query(images, FileKind.PHOTO, null)
            path == "phone:videos" -> query(videos, FileKind.VIDEO, null)
            path == "phone:music" -> query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, FileKind.MUSIC, null)
            path == "phone:albums" -> albums(images) .let { a -> a + albums(videos).filter { v -> a.none { it.path == v.path } } }.sortedBy { it.name.lowercase() }
            path.startsWith("phone:album:") -> path.removePrefix("phone:album:").let { query(images, FileKind.PHOTO, it) + query(videos, FileKind.VIDEO, it) }
            else -> emptyList()
        }
    }

    private fun query(uri: android.net.Uri, kind: FileKind, album: String?): List<FileItem> {
        val cols = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME) + if (kind == FileKind.PHOTO) emptyArray() else arrayOf(MediaStore.MediaColumns.DURATION)
        val out = ArrayList<FileItem>()
        context.contentResolver.query(uri, cols, album?.let { "${MediaStore.MediaColumns.BUCKET_ID} = ?" }, album?.let { arrayOf(it) },
            "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
            while (c.moveToNext() && out.size < MAX_FILES) {
                val s = if (kind == FileKind.PHOTO) 0L else c.getLong(2) / 1000
                out += FileItem(c.getString(1) ?: "?", ContentUris.withAppendedId(uri, c.getLong(0)).toString(), kind, onPc = false,
                    detail = if (s > 0) "%d:%02d".format(s / 60, s % 60) else "")
            }
        }
        return out
    }

    private fun albums(uri: android.net.Uri): List<FileItem> {
        val seen = LinkedHashMap<String, String>()
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.BUCKET_ID, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) c.getString(0)?.let { id -> if (id !in seen) seen[id] = c.getString(1) ?: "Album" }
        }
        return seen.map { (id, name) -> FileItem(name, "phone:album:$id", FileKind.FOLDER, onPc = false) }
    }

    /** The phone's own file manager (it can reach every folder; DeskVR itself only asks for photos, videos and music). */
    fun phoneFilesApp(): DexApp? = FILE_APPS.firstNotNullOfOrNull { try { DexApps.launcherFor(context, it, "Phone files") } catch (_: Exception) { null } }

    fun release() { phoneWorker.shutdownNow(); pcWorker.shutdownNow() }

    companion object {
        private const val TAG = "DeskVR-Home"
        private const val POLL_MS = 3000L
        private const val MAX_FILES = 1000
        const val FILES_APP = "phone:files-app"
        private val FILE_APPS = listOf("com.sec.android.app.myfiles", "com.google.android.apps.nbu.files", "com.google.android.documentsui", "com.android.documentsui")
        private fun folder(name: String, path: String) = FileItem(name, path, FileKind.FOLDER, onPc = false, detail = "Phone")
        private val ROOT = listOf(folder("Photos", "phone:photos"), folder("Videos", "phone:videos"), folder("Albums", "phone:albums"),
            folder("Music", "phone:music"), FileItem("All phone files", FILES_APP, FileKind.OTHER, onPc = false, detail = "Phone"))
        /** Asked for once, on the start screen. Without them the phone's half of Files stays empty. */
        val MEDIA_PERMISSIONS: List<String> = if (android.os.Build.VERSION.SDK_INT >= 33)
            listOf(android.Manifest.permission.READ_MEDIA_IMAGES, android.Manifest.permission.READ_MEDIA_VIDEO, android.Manifest.permission.READ_MEDIA_AUDIO)
            else listOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
    }
}
