package com.deskvr.net

import android.util.Log
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import com.deskvr.core.net.CertPin
import com.deskvr.core.net.ClockSync
import com.deskvr.core.os.FileItem
import com.deskvr.core.os.Files
import com.deskvr.core.os.NowPlaying
import com.deskvr.core.os.PcApp
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

data class PcMonitor(
    val index: Int, val width: Int, val height: Int, val left: Int, val top: Int, val primary: Boolean,
    val name: String = "",
    /** True for a monitor made by the optional virtual display driver. */
    val virtual: Boolean = false,
) {
    val label get() = (if (virtual) "Virtual display $index" else "Display $index") + " (${width}x$height)"
    val sourceId get() = "monitor:$index"
}

/** A single app window the PC can share (no driver needed, MJPEG only). */
data class PcWindow(val id: String, val title: String, val width: Int, val height: Int)

/**
 * What the companion offers. [video] is true when it can send H.264 (older companions only send MJPEG).
 * [windows] lists single app windows when [windowsSupported].
 */
data class PcInfo(
    val monitors: List<PcMonitor>,
    val controlEnabled: Boolean,
    val controlPort: Int,
    val video: Boolean = false,
    val windowsSupported: Boolean = false,
    val windows: List<PcWindow> = emptyList(),
    /** Which displays the headset may change: "virtual" (default), "all" or "off". */
    val displayChanges: String = "virtual",
    /** Virtual Display Driver monitors on the PC (0 = not installed). */
    val virtualCount: Int = 0,
) {
    fun canChange(monitor: Int): Boolean = when (displayChanges) {
        "all" -> true
        "virtual" -> monitors.firstOrNull { it.index == monitor }?.virtual == true
        else -> false
    }

    /** Aspect ratio of a source id ("monitor:N", "window:H" or a bare monitor number), 16:9 if unknown. */
    fun aspectOf(source: String): Float {
        val id = normalizeSource(source)
        val m = monitors.firstOrNull { it.sourceId == id }
        if (m != null && m.height > 0) return m.width.toFloat() / m.height
        val w = windows.firstOrNull { it.id == id }
        if (w != null && w.height > 0) return w.width.toFloat() / w.height
        return 16f / 9f
    }

    /** Human title for a source id, used as the screen title. */
    fun titleOf(source: String): String {
        val id = normalizeSource(source)
        monitors.firstOrNull { it.sourceId == id }?.let { return if (it.virtual) "PC virtual display ${it.index}" else "PC display ${it.index}" }
        windows.firstOrNull { it.id == id }?.let { return it.title }
        return if (id.startsWith("window:")) "PC window" else "PC display ${id.substringAfter(':')}"
    }

    companion object {
        /** Old layouts stored a bare monitor number. */
        fun normalizeSource(source: String): String =
            if (source.isBlank()) "monitor:1" else if (source.all { it.isDigit() }) "monitor:$source" else source

        /** Monitor number of a "monitor:N" source, or null for a window. */
        fun monitorOf(source: String): Int? = normalizeSource(source).takeIf { it.startsWith("monitor:") }
            ?.substringAfter(':')?.toIntOrNull()
    }
}

/** A companion that answered "Find my PC". */
data class FoundPc(val address: String, val port: Int, val pairingOpen: Boolean, val name: String)

/**
 * Client for the DeskVR PC companion (/pc-server). Everything goes over TLS (HTTPS and WSS) to the
 * PC's own certificate, which is **pinned**: [pin] is its SHA-256 from the pairing QR code or from
 * the first connection after pairing by code. With no pin yet, the first certificate seen is
 * accepted and handed to [onPinLearned] to be saved (trust on first use); after that a different
 * certificate is refused with [PinMismatch].
 */
class PcApi(
    private val host: () -> String,
    private val port: () -> Int,
    private val token: () -> String,
    private val pin: () -> String = { "" },
    private val onPinLearned: (String) -> Unit = {},
) {
    /** Thrown (as the cause of an SSL error) when the PC presents a different certificate. */
    class PinMismatch(msg: String) : CertificateException(msg)

    /** Fingerprint learned this session before [onPinLearned]'s save shows up in [pin]. */
    @Volatile var learnedPin: String = ""; private set

    /** Fingerprint of the certificate the PC presented last (for the "security check code"). */
    @Volatile var seenFingerprint: String = ""; private set

    private fun effectivePin(): String = CertPin.normalize(pin()).ifEmpty { learnedPin }

    private val trust = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
            throw CertificateException("DeskVR does not accept client certificates")

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            val leaf = chain?.firstOrNull() ?: throw CertificateException("PC sent no certificate")
            val fp = CertPin.fingerprint(leaf.encoded)
            seenFingerprint = fp
            val expected = effectivePin()
            if (expected.isEmpty()) {
                learnedPin = fp
                onPinLearned(fp)
                return
            }
            if (!CertPin.matches(expected, fp)) throw PinMismatch(
                "This PC's security key (${CertPin.checkCode(fp)}) is not the one you paired with " +
                    "(${CertPin.checkCode(expected)}). Pair again from Settings > Pair with PC.")
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    /** The certificate was already checked against the pin; the address is an IP, so names don't apply. */
    private val pinnedHost = HostnameVerifier { _, session ->
        val leaf = session.peerCertificates.firstOrNull() as? X509Certificate
        leaf != null && CertPin.matches(effectivePin(), CertPin.fingerprint(leaf.encoded))
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }.socketFactory, trust)
        .hostnameVerifier(pinnedHost)
        .addInterceptor(LanOnlyCleartextInterceptor(host))
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    val configured: Boolean get() = host().isNotBlank()

    fun baseUrl(path: String): HttpUrl = HttpUrl.Builder()
        .scheme("https").host(host().trim()).port(port()).addPathSegments(path.trimStart('/'))
        .addQueryParameter("token", token().trim())
        .build()

    /** H.264 stream of one Windows display (`/video`). Windows (app windows) have no H.264 path. */
    fun videoUrl(monitor: Int, width: Int, height: Int, fps: Int, kbps: Int, window: Long? = null): HttpUrl = baseUrl("video").newBuilder()
        .apply { if (window != null) addQueryParameter("source", "window:$window") else addQueryParameter("monitor", monitor.toString()) }
        .addQueryParameter("w", width.toString())
        .addQueryParameter("h", height.toString())
        .addQueryParameter("fps", fps.toString())
        .apply { if (kbps > 0) addQueryParameter("kbps", kbps.toString()) }
        .build()

    /** MJPEG stream of a source id: "monitor:N" (or a bare number) or "window:HWND". */
    fun streamUrl(source: String, width: Int, height: Int, fps: Int): HttpUrl = baseUrl("stream").newBuilder()
        .apply {
            val mon = PcInfo.monitorOf(source)
            if (mon != null) addQueryParameter("monitor", mon.toString())
            else addQueryParameter("source", PcInfo.normalizeSource(source))
        }
        .addQueryParameter("w", width.toString())
        .addQueryParameter("h", height.toString())
        .addQueryParameter("fps", fps.toString())
        .build()

    /** Blocking: list of monitors. Throws with a friendly message on failure. */
    fun fetchInfo(): PcInfo {
        if (!configured) throw IllegalStateException("Set the PC address in Settings first.")
        client.newCall(Request.Builder().url(baseUrl("monitors")).build()).execute().use { r ->
            if (r.code == 401 || r.code == 403) throw IllegalStateException("The PC rejected the token. Check it in Settings.")
            if (r.code == 426) throw IllegalStateException("The PC app needs updating to match this phone app.")
            if (!r.isSuccessful) throw IllegalStateException("PC companion answered ${r.code}")
            val json = JSONObject(r.body.string())
            val arr: JSONArray = json.getJSONArray("monitors")
            val list = (0 until arr.length()).map {
                val m = arr.getJSONObject(it)
                PcMonitor(m.getInt("index"), m.getInt("width"), m.getInt("height"), m.optInt("left"), m.optInt("top"),
                    m.optBoolean("primary"), m.optString("name", ""), m.optBoolean("virtual", false))
            }
            val winArr = json.optJSONArray("windows")
            val windows = if (winArr == null) emptyList() else (0 until winArr.length()).map {
                val w = winArr.getJSONObject(it)
                PcWindow(w.getString("id"), w.optString("title", "Window"), w.optInt("width"), w.optInt("height"))
            }
            return PcInfo(list, json.optBoolean("control_enabled", false), json.optInt("control_port", port() + 1),
                json.optBoolean("video", false), json.optBoolean("windows_supported", false), windows,
                json.optString("display_changes", "virtual"), json.optInt("virtual_count", 0))
        }
    }

    /**
     * Blocking: sends the 6-digit code shown on the PC and returns the token it answers with.
     * Throws with a friendly message if the code is wrong or pairing has closed.
     */
    fun pair(code: String, device: String): String {
        if (!configured) throw IllegalStateException("Set the PC address first (or use Find my PC).")
        val url = HttpUrl.Builder().scheme("https").host(host().trim()).port(port()).addPathSegment("pair")
            .addQueryParameter("code", code.trim()).addQueryParameter("device", device.take(40)).build()
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (r.code == 403) throw IllegalStateException("Wrong or expired code. Press \"New pairing code\" on the PC and try again.")
            if (r.code == 426) throw IllegalStateException("The PC app is older or newer than this phone app. Update both from the same DeskVR download.")
            if (!r.isSuccessful) throw IllegalStateException("PC companion answered ${r.code}")
            return JSONObject(r.body.string()).getString("token")
        }
    }

    /**
     * Blocking: changes a Windows display's mode. Exactly one of: [next] (next bigger resolution),
     * [aspect] (the listed mode closest to that width/height, e.g. a freeform-resized screen), or [width]x[height].
     * Returns the new "WxH" or throws with the PC's reason.
     */
    fun setDisplayMode(monitor: Int, next: Boolean = false, aspect: Float = 0f, width: Int = 0, height: Int = 0): String {
        val b = baseUrl("display/set").newBuilder().addQueryParameter("monitor", monitor.toString())
        when {
            next -> b.addQueryParameter("next", "1")
            aspect > 0f -> b.addQueryParameter("aspect", "%.4f".format(java.util.Locale.ROOT, aspect))
            else -> b.addQueryParameter("w", width.toString()).addQueryParameter("h", height.toString())
        }
        client.newCall(Request.Builder().url(b.build()).build()).execute().use { r ->
            val text = r.body.string()
            if (!r.isSuccessful) throw IllegalStateException(text.ifBlank { "PC answered ${r.code}" })
            val m = JSONObject(text).getJSONObject("mode")
            return "${m.getInt("width")}x${m.getInt("height")}"
        }
    }

    /** Blocking: asks the PC for [count] virtual monitors. The PC window asks the user, then Windows asks (UAC). */
    fun requestVirtualCount(count: Int): String {
        val url = baseUrl("display/count").newBuilder().addQueryParameter("n", count.toString()).build()
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            val text = r.body.string()
            if (!r.isSuccessful) throw IllegalStateException(text.ifBlank { "PC answered ${r.code}" })
            return JSONObject(text).optString("message", "Confirm on your PC.")
        }
    }

    /** Opens the hand-tracking WebSocket: camera pictures go to the PC, hand points come back. */
    fun openHands(controlPort: Int, listener: WebSocketListener): WebSocket {
        val url = HttpUrl.Builder().scheme("https").host(host().trim()).port(controlPort)
            .addPathSegment("hands").addQueryParameter("token", token().trim()).build()
        return client.newWebSocket(Request.Builder().url(url.toString().replaceFirst("https", "wss")).build(), listener)
    }

    /** Opens the "Show VR view" link: the PC says when to send, the headset's view goes to the PC as H.264. */
    fun openMirror(controlPort: Int, listener: WebSocketListener): WebSocket {
        val url = HttpUrl.Builder().scheme("https").host(host().trim()).port(controlPort)
            .addPathSegment("mirror").addQueryParameter("token", token().trim()).build()
        return client.newWebSocket(Request.Builder().url(url.toString().replaceFirst("https", "wss")).build(), listener)
    }

    /** Client for the long poll: waits up to 20 s on the PC, so it needs a longer read timeout. */
    private val pollClient: OkHttpClient by lazy { client.newBuilder().readTimeout(30, TimeUnit.SECONDS).build() }

    /**
     * Blocking long poll for PC keyboard shortcuts (GET /events). Returns (latest seq, commands newer
     * than [after]); [after] < 0 asks only for the current seq (old key presses are never replayed).
     */
    fun pollEvents(after: Long): Pair<Long, List<String>> {
        val url = baseUrl("events").newBuilder().addQueryParameter("after", after.toString()).build()
        pollClient.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("PC answered ${r.code}")
            val o = JSONObject(r.body.string())
            val ev = o.optJSONArray("events")
            val cmds = ArrayList<String>()
            if (ev != null) for (i in 0 until ev.length()) ev.optJSONObject(i)?.optString("command")?.takeIf { it.isNotEmpty() }?.let { cmds += it }
            return o.optLong("seq", after) to cmds
        }
    }

    /**
     * Blocking: the PC's own measured load and per-display encode timings from `/stats`, for the session
     * performance report. Keys are metric names; only numbers the PC actually measured are present.
     */
    fun fetchLoad(): Map<String, Float> {
        client.newCall(Request.Builder().url(baseUrl("stats")).build()).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("PC answered ${r.code}")
            val o = JSONObject(r.body.string())
            val out = LinkedHashMap<String, Float>()
            o.optJSONObject("pc")?.let { pc ->
                fun put(key: String, name: String) { if (pc.has(key)) out[name] = pc.optDouble(key).toFloat() }
                put("cpu_pct", "PC CPU use (%)")
                put("gpu_3d_pct", "PC GPU 3D use (%)")
                put("companion_cpu_pct", "PC companion CPU use (%)")
                put("companion_mem_mb", "PC companion memory (MB)")
                put("mem_used_pct", "PC memory in use (%)")
            }
            o.optJSONObject("streams")?.let { streams ->
                for (k in streams.keys()) {
                    val st = streams.optJSONObject(k) ?: continue
                    if (!st.has("display")) continue
                    val d = st.optInt("display")
                    if (st.has("capture_ms")) out["display $d PC capture (ms)"] = st.optDouble("capture_ms").toFloat()
                    if (st.has("encode_ms")) out["display $d PC encode (ms)"] = st.optDouble("encode_ms").toFloat()
                }
            }
            return out
        }
    }

    /** Blocking: the PC's mouse pointer onto [monitor] (keyboard-and-mouse mode, you looked at it). */
    fun pointerTo(monitor: Int) {
        val url = baseUrl("pointer/to").newBuilder().addQueryParameter("monitor", monitor.toString()).build()
        client.newCall(Request.Builder().url(url).build()).execute().use { }
    }

    /** Blocking: opens [url] in the PC's browser on display [monitor]. Returns the PC's message. */
    fun openOnPc(url: String, monitor: Int): String {
        val u = baseUrl("open").newBuilder().addQueryParameter("url", url).addQueryParameter("monitor", monitor.toString()).build()
        client.newCall(Request.Builder().url(u).build()).execute().use { r ->
            val text = r.body.string()
            if (!r.isSuccessful) throw IllegalStateException(text.ifBlank { "PC answered ${r.code}" })
            return JSONObject(text).optString("message", "Opened on the PC")
        }
    }

    /**
     * Blocking: starts the PC program (Start menu app) called [name] on display [monitor]. Returns the
     * PC's message, or null when the PC has no program by that name (or is too old to launch programs,
     * or "Allow mouse and keyboard control" is off), so the caller opens the website instead.
     */
    fun launchOnPc(name: String, monitor: Int): String? {
        val u = baseUrl("launch").newBuilder().addQueryParameter("name", name).addQueryParameter("monitor", monitor.toString()).build()
        client.newCall(Request.Builder().url(u).build()).execute().use { r ->
            val text = r.body.string()
            if (r.code == 404 || r.code == 403) return null
            if (!r.isSuccessful) throw IllegalStateException(text.ifBlank { "PC answered ${r.code}" })
            val j = JSONObject(text)
            return if (j.optBoolean("launched", false)) j.optString("message", "Opened on the PC") else null
        }
    }

    // ------------------------------------------------------------------ Home: the PC's programs, files and media (OS2, OS5, OS6)

    /** The PC answered, but "Allow mouse and keyboard control" is off there, so it opens and lists nothing. */
    class ControlOff : IllegalStateException("On the PC, tick \"Allow mouse and keyboard control\" in the DeskVR window first.")

    private fun <T> home(path: String, vararg args: Pair<String, String>, http: OkHttpClient = client, read: (Response) -> T): T {
        val u = baseUrl(path).newBuilder().apply { for ((k, v) in args) addQueryParameter(k, v) }.build()
        http.newCall(Request.Builder().url(u).build()).execute().use { r ->
            if (r.code == 403) { val why = r.body.string(); if ("shared" in why) throw IllegalStateException(why) else throw ControlOff() }
            if (!r.isSuccessful) throw IllegalStateException(if (r.code == 404) "The PC doesn't have that (or its DeskVR app needs updating)." else "PC answered ${r.code}")
            return read(r)
        }
    }

    /** Blocking: every program in the PC's Start menu. */
    fun homeApps(): List<PcApp> = home("apps", http = pollClient) { r ->
        val a = JSONObject(r.body.string()).getJSONArray("apps")
        (0 until a.length()).map { i -> a.getJSONObject(i).let { PcApp(it.getString("id"), it.getString("name")) } }
    }

    fun homeAppIcon(id: String): ByteArray = home("apps/icon", "id" to id) { it.body.bytes() }

    /** Starts the program with Start-menu id [id] on [monitor]; the PC's message, e.g. "Opened Steam on the PC". */
    fun launchById(id: String, monitor: Int): String = home("launch", "id" to id, "monitor" to monitor.toString()) { r ->
        JSONObject(r.body.string()).optString("message", "Opened on the PC")
    }

    /** What is in a PC folder ("" = the folders DeskVR shows: Desktop, Documents, Downloads...). */
    fun homeFiles(path: String): List<FileItem> = home("files", "path" to path) { r ->
        val a = JSONObject(r.body.string()).getJSONArray("files")
        (0 until a.length()).map { i ->
            val f = a.getJSONObject(i)
            val name = f.getString("name")
            FileItem(name, f.getString("path"), Files.kindOf(name, f.optBoolean("folder")), onPc = true, detail = if (path.isEmpty()) "PC" else "")
        }
    }

    fun homeFileThumb(path: String): ByteArray = home("files/thumb", "path" to path) { it.body.bytes() }

    fun homeOpenFile(path: String, monitor: Int): String = home("files/open", "path" to path, "monitor" to monitor.toString()) { r ->
        JSONObject(r.body.string()).optString("message", "Opened on the PC")
    }

    fun homePlaying(): NowPlaying? = home("media") { r ->
        JSONObject(r.body.string()).optJSONObject("playing")?.let {
            NowPlaying(it.optString("title"), it.optString("artist"), it.optString("app"), it.optBoolean("playing"), onPc = true)
        }
    }

    /** [action]: toggle, next or previous. */
    fun homeMedia(action: String) = home("media/do", "action" to action) { }

    /** Opens the mouse/keyboard control WebSocket (only works if enabled in the PC's config). */
    fun openControl(controlPort: Int, listener: WebSocketListener): WebSocket {
        val url = HttpUrl.Builder().scheme("https").host(host().trim()).port(controlPort)
            .addPathSegment("control").addQueryParameter("token", token().trim()).build()
        // OkHttp takes wss:// as https:// for the handshake, so the same pinned TLS applies.
        val req = Request.Builder().url(url.toString().replaceFirst("https", "wss")).build()
        return client.newWebSocket(req, listener)
    }

    /**
     * Blocking: a few `/time` round trips to learn the PC clock offset, so a screen can tell how old
     * each decoded frame is (capture on the PC to decoded on the phone). Returns false if the PC is
     * too old to have /time.
     */
    /** PC clock offset shared by every screen of this PC (see [ensureClockSynced]). */
    val clock = ClockSync()
    @Volatile private var clockSyncedAtMs = 0L

    /** Re-measures the PC clock offset at most once a minute (clocks drift slowly). */
    fun ensureClockSynced() {
        val now = System.currentTimeMillis()
        if (now - clockSyncedAtMs < 60_000) return
        clockSyncedAtMs = now
        syncClock(clock)
    }

    fun syncClock(sync: ClockSync, rounds: Int = 5): Boolean {
        var ok = false
        repeat(rounds) {
            val sent = System.currentTimeMillis() * 1000
            try {
                client.newCall(Request.Builder().url(baseUrl("time")).build()).execute().use { r ->
                    val received = System.currentTimeMillis() * 1000
                    if (!r.isSuccessful) return ok
                    sync.add(ClockSync.Sample(sent, JSONObject(r.body.string()).getLong("now_us"), received))
                    ok = true
                }
            } catch (e: Exception) { Log.w(TAG, "clock sync: ${e.message}"); return ok }
        }
        return ok
    }

    companion object {
        private const val TAG = "DeskVR-PC"

        /** Friendly text for an exception, pointing at re-pairing when the PC's key changed. */
        fun explain(e: Throwable): String {
            var c: Throwable? = e
            while (c != null) { if (c is PinMismatch) return c.message ?: "PC security key changed"; c = c.cause }
            return e.message ?: e.javaClass.simpleName
        }

        /**
         * Blocking: broadcasts "Find my PC" on the Wi-Fi network for [timeoutMs] and returns every
         * DeskVR companion that answered. Needs no address or token; the answer carries no secrets.
         */
        fun discover(timeoutMs: Int = 1500): List<FoundPc> {
            val found = LinkedHashMap<String, FoundPc>()
            java.net.DatagramSocket().use { sock ->
                sock.broadcast = true
                sock.soTimeout = 250
                val query = com.deskvr.core.net.PcDiscovery.FIND.toByteArray()
                // Every interface's own broadcast address too: with USB tethering the PC sits on the phone's
                // tether network (rndis/ncm), which the 255.255.255.255 broadcast may not leave through.
                val targets = (listOf("255.255.255.255") + try {
                    java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
                        .flatMap { it.interfaceAddresses }.mapNotNull { it.broadcast?.hostAddress }
                } catch (_: Exception) { emptyList() }).distinct()
                for (t in targets) {
                    try { sock.send(java.net.DatagramPacket(query, query.size, java.net.InetAddress.getByName(t), com.deskvr.core.net.PcDiscovery.PORT)) }
                    catch (e: Exception) { Log.w(TAG, "discovery send to $t failed: ${e.message}") }
                }
                val buf = ByteArray(512)
                val end = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < end) {
                    val pkt = java.net.DatagramPacket(buf, buf.size)
                    try { sock.receive(pkt) } catch (_: java.net.SocketTimeoutException) { continue }
                    val text = String(pkt.data, 0, pkt.length)
                    val a = com.deskvr.core.net.PcDiscovery.parseAnswer(text) ?: continue
                    val addr = pkt.address.hostAddress ?: continue
                    found[addr] = FoundPc(addr, a.httpPort, a.pairingOpen, a.name)
                }
            }
            return found.values.toList()
        }

        fun logResponse(r: Response) = Log.d(TAG, "${r.request.url} -> ${r.code}")
    }
}
