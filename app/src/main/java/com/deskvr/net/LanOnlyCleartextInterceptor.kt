package com.deskvr.net

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress

/**
 * Narrow cleartext policy: plain http:// / ws:// is allowed ONLY to the configured PC address,
 * and only if that address is on a private LAN range. Everything else must be https.
 */
class LanOnlyCleartextInterceptor(private val allowedHost: () -> String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url
        if (!url.isHttps) {
            val host = url.host
            if (!host.equals(allowedHost().trim(), ignoreCase = true)) throw IOException("Cleartext to $host is not allowed")
            if (!isPrivateLan(host)) throw IOException("PC address $host is not a private LAN address")
        }
        return chain.proceed(chain.request())
    }

    companion object {
        fun isPrivateLan(host: String): Boolean = try {
            val a = InetAddress.getByName(host)
            a.isSiteLocalAddress || a.isLinkLocalAddress || a.isLoopbackAddress ||
                // Unique local IPv6 fc00::/7
                (a.address.size == 16 && (a.address[0].toInt() and 0xFE) == 0xFC)
        } catch (_: Exception) { false }
    }
}
