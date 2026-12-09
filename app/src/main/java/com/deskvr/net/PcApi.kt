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
    val name: String = "", val virtual: Boolean = false,
) {
    val label get() = (if (virtual) "Virtual display $index" else "Display $index") + " (${width}x$height)"
}

/** [video] is true when the companion can send H.264 (older companions only send MJPEG). */
data class PcInfo(val monitors: List<PcMonitor>, val controlEnabled: Boolean, val controlPort: Int, val video: Boolean = false)

/** A companion that answered "Find my PC". */
data class FoundPc(val address: String, val port: Int, val pairingOpen: Boolean, val name: String)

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

    fun videoUrl(monitor: Int, width: Int, height: Int, fps: Int, kbps: Int): HttpUrl = baseUrl("video").newBuilder()
        .addQueryParameter("monitor", monitor.toString())
        .addQueryParameter("w", width.toString())
        .addQueryParameter("h", height.toString())
        .addQueryParameter("fps", fps.toString())
        .apply { if (kbps > 0) addQueryParameter("kbps", kbps.toString()) }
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
                PcMonitor(m.getInt("index"), m.getInt("width"), m.getInt("height"), m.optInt("left"), m.optInt("top"),
                    m.optBoolean("primary"), m.optString("name", ""), m.optBoolean("virtual", false))
            }
            return PcInfo(list, json.optBoolean("control_enabled", false), json.optInt("control_port", port() + 1), json.optBoolean("video", false))
        }
    }

    /**
     * Blocking: sends the 6-digit code shown on the PC and returns the token it answers with.
     * Throws with a friendly message if the code is wrong or pairing has closed.
     */
    fun pair(code: String, device: String): String {
        if (!configured) throw IllegalStateException("Set the PC address first (or use Find my PC).")
        val url = HttpUrl.Builder().scheme("http").host(host().trim()).port(port()).addPathSegment("pair")
            .addQueryParameter("code", code.trim()).addQueryParameter("device", device.take(40)).build()
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (r.code == 403) throw IllegalStateException("Wrong or expired code. Restart the PC companion for a new one.")
            if (!r.isSuccessful) throw IllegalStateException("PC companion answered ${r.code}")
            return JSONObject(r.body.string()).getString("token")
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
                val targets = listOf("255.255.255.255")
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
