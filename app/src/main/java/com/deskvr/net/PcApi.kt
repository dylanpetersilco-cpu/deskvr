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

data class PcMonitor(val index: Int, val width: Int, val height: Int, val left: Int, val top: Int, val primary: Boolean) {
    val label get() = "Monitor $index (${width}x$height)"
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
)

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

    fun streamUrl(monitor: Int, width: Int, height: Int, fps: Int): HttpUrl = baseUrl("stream").newBuilder()
        .addQueryParameter("monitor", monitor.toString())
        .addQueryParameter("w", width.toString())
        .addQueryParameter("h", height.toString())
        .addQueryParameter("fps", fps.toString())
        .build()

    /** Blocking: list of monitors. Throws with a friendly message on failure. */
    fun fetchInfo(): PcInfo {
        if (!configured) throw IllegalStateException("Set the PC address in Settings first.")
        client.newCall(Request.Builder().url(baseUrl("monitors")).build()).execute().use { r ->
            if (r.code == 401 || r.code == 403) throw IllegalStateException("The PC rejected the token. Check it in Settings.")
            if (!r.isSuccessful) throw IllegalStateException("PC companion answered ${r.code}")
            val json = JSONObject(r.body.string())
            val arr: JSONArray = json.getJSONArray("monitors")
            val list = (0 until arr.length()).map {
                val m = arr.getJSONObject(it)
                PcMonitor(m.getInt("index"), m.getInt("width"), m.getInt("height"), m.optInt("left"), m.optInt("top"), m.optBoolean("primary"))
            }
            val codecs = json.optJSONArray("codecs")
            val h264 = codecs != null && (0 until codecs.length()).any { codecs.optString(it) == "h264" }
            return PcInfo(list, json.optBoolean("control_enabled", false), json.optInt("control_port", port() + 1),
                json.optBoolean("windows_supported", false), h264, json.optString("version", ""))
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
