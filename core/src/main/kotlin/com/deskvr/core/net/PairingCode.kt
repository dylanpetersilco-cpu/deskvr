package com.deskvr.core.net

/**
 * What the PC app's QR code holds: `deskvr://pair?host=..&port=..&code=..&name=..&fp=..`.
 * [fingerprint] is the SHA-256 of the PC's TLS certificate (see [CertPin]); "" from older PC apps.
 * [code] is the 6-digit one-time pairing code (the same one shown as text). The phone trades it for
 * the long-lived token with `GET /pair?code=..`, so the QR never contains the token itself.
 */
data class PairingCode(val host: String, val port: Int, val code: String, val name: String = "", val fingerprint: String = "") {
    companion object {
        /** Null if [text] is not a DeskVR pairing QR. */
        fun parse(text: String): PairingCode? {
            val t = text.trim()
            if (!t.startsWith("deskvr://pair?")) return null
            val q = t.removePrefix("deskvr://pair?").split('&').mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null else it.substring(0, i) to try { java.net.URLDecoder.decode(it.substring(i + 1), "UTF-8") } catch (_: IllegalArgumentException) { return null }
            }.toMap()
            val host = q["host"]?.takeIf { it.isNotBlank() } ?: return null
            val port = q["port"]?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val code = q["code"]?.filter(Char::isDigit)?.takeIf { it.length == 6 } ?: return null
            return PairingCode(host, port, code, q["name"] ?: "", CertPin.normalize(q["fp"]))
        }
    }
}
