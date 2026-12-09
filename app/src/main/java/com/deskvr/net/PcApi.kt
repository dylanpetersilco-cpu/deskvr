package com.deskvr.net

import android.util.Log
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class PcMonitor(
    val index: Int, val width: Int, val height: Int, val left: Int, val top: Int, val primary: Boolean,
    /** True for a monitor made by the optional virtual display driver. */
    val virtual: Boolean = false,
) {
    val label get() = "Monitor $index (${width}x$height)"
    val sourceId get() = "monitor:$index"
}

/** A single app window the PC can share (no driver needed). */
data class PcWindow(val id: String, val title: String, val width: Int, val height: Int)

data class PcInfo(
    val monitors: List<PcMonitor>,
    val controlEnabled: Boolean,
    val controlPort: Int,
    val windowsSupported: Boolean = false,
    val h264: Boolean = false,
    val version: String = "",
    val windows: List<PcWindow> = emptyList(),
    val codecs: List<String> = listOf("mjpeg"),
) {
    /** Aspect ratio of a source id ("monitor:N", "window:H" or a bare monitor number), 16:9 if unknown. */
    fun aspectOf(source: String): Float {
        val m = monitors.firstOrNull { it.sourceId == normalizeSource(source) }
        if (m != null && m.height > 0) return m.width.toFloat() / m.height
        val w = windows.firstOrNull { it.id == source }
        if (w != null && w.height > 0) return w.width.toFloat() / w.height
        return 16f / 9f
    }

    fun titleOf(source: String): String {
        val id = normalizeSource(source)
        monitors.firstOrNull { it.sourceId == id }?.let { return "PC monitor ${it.index}" }
        windows.firstOrNull { it.id == id }?.let { return it.title }
        return if (id.startsWith("window:")) "PC window" else "PC monitor ${id.substringAfter(':')}"
    }

    companion object {
        /** Old layouts stored a bare monitor number. */
        fun normalizeSource(source: String): String =
            if (source.isBlank()) "monitor:1" else if (source.all { it.isDigit() }) "monitor:$source" else source
    }
}

/** Client for the DeskVR PC companion (/pc-server). */
class PcApi(private val host: () -> String, private val port: () -> Int, private val token: () -> String) {

    val client: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(LanOnlyCleartextInterceptor(host))
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    val configured: Boolean get() = host().isNotBlank()

    fun baseUrl(path: String): HttpUrl = HttpUrl.Builder()
        .scheme("http").host(host().trim()).port(port()).addPathSegments(path.trimStart('/'))
        .addQueryParameter("token", token().trim())
        .build()

    /** MJPEG ([h264] false) or framed H.264 stream URL for a source id ("monitor:N" / "window:HWND"). */
    fun streamUrl(source: String, width: Int, height: Int, fps: Int, h264: Boolean = false, kbps: Int = 0): HttpUrl =
        baseUrl(if (h264) "h264" else "stream").newBuilder()
        .addQueryParameter("source", PcInfo.normalizeSource(source))
        .apply { if (h264 && kbps > 0) addQueryParameter("kbps", kbps.toString()) }
        .addQueryParameter("w", width.toString())
        .addQueryParameter("h", height.toString())
        .addQueryParameter("fps", fps.toString())
        .build()

    /** Blocking: list of monitors. Throws with a friendly message on failure. */
    fun fetchInfo(): PcInfo {
        if (!configured) throw IllegalStateException("Set the PC address in Settings first.")
        // /info on new PC apps; /monitors on the first version (same JSON, fewer fields).
        val r0 = client.newCall(Request.Builder().url(baseUrl("info")).build()).execute()
        val resp = if (r0.code == 404) { r0.close(); client.newCall(Request.Builder().url(baseUrl("monitors")).build()).execute() } else r0
        resp.use { r ->
            if (r.code == 401 || r.code == 403) throw IllegalStateException("The PC rejected the token. Check it in Settings.")
            if (!r.isSuccessful) throw IllegalStateException("PC companion answered ${r.code}")
            val json = JSONObject(r.body.string())
            val arr: JSONArray = json.getJSONArray("monitors")
            val list = (0 until arr.length()).map {
                val m = arr.getJSONObject(it)
                PcMonitor(m.getInt("index"), m.getInt("width"), m.getInt("height"), m.optInt("left"), m.optInt("top"),
                    m.optBoolean("primary"), m.optBoolean("virtual", false))
            }
            val codecArr = json.optJSONArray("codecs")
            val codecs = if (codecArr == null) listOf("mjpeg") else (0 until codecArr.length()).map { codecArr.optString(it) }
            val winArr = json.optJSONArray("windows")
            val windows = if (winArr == null) emptyList() else (0 until winArr.length()).map {
                val w = winArr.getJSONObject(it)
                PcWindow(w.getString("id"), w.optString("title", "Window"), w.optInt("width"), w.optInt("height"))
            }
            return PcInfo(list, json.optBoolean("control_enabled", false), json.optInt("control_port", port() + 1),
                json.optBoolean("windows_supported", false), "h264" in codecs, json.optString("version", ""), windows, codecs)
        }
    }

    /** Opens the mouse/keyboard control WebSocket (only works if enabled in the PC's config). */
    fun openControl(controlPort: Int, listener: WebSocketListener): WebSocket {
        val url = HttpUrl.Builder().scheme("http").host(host().trim()).port(controlPort)
            .addPathSegment("control").addQueryParameter("token", token().trim()).build()
        val req = Request.Builder().url(url.toString().replaceFirst("http", "ws")).build()
        return client.newWebSocket(req, listener)
    }

    companion object {
        private const val TAG = "DeskVR-PC"
        fun logResponse(r: Response) = Log.d(TAG, "${r.request.url} -> ${r.code}")
    }
}
