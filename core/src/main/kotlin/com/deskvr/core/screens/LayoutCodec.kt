package com.deskvr.core.screens

/**
 * Plain-text layout format for auto-save / restore and named workspaces. One screen per line:
 *   v1: kind|yaw|pitch|distance|widthIn|heightIn|curved|resW|resH|source
 *   v2: v1 fields then |tilt|turn|aspectLocked|minimized
 * The source (URL) is percent-escaped for '|', '%' and newlines. v1 text still decodes (upright,
 * aspect locked, shown).
 */
object LayoutCodec {
    private const val HEADER_V1 = "deskvr-layout-v1"
    private const val HEADER = "deskvr-layout-v2"

    fun encode(screens: List<ScreenState>): String = buildString {
        append(HEADER).append('\n')
        for (s in screens) {
            append(s.kind.name).append('|')
            append(s.pose.yaw).append('|').append(s.pose.pitch).append('|').append(s.pose.distance).append('|')
            append(s.size.widthIn).append('|').append(s.size.heightIn).append('|')
            append(if (s.curved) 1 else 0).append('|')
            append(s.resolution.width).append('|').append(s.resolution.height).append('|')
            append(escape(s.source)).append('|')
            append(s.tilt).append('|').append(s.turn).append('|')
            append(if (s.aspectLocked) 1 else 0).append('|').append(if (s.minimized) 1 else 0).append('\n')
        }
    }

    /** Decodes, skipping malformed lines. Ids are reassigned starting at [firstId]. */
    fun decode(text: String, firstId: Int = 1): List<ScreenState> {
        val lines = text.lines()
        val header = lines.firstOrNull()?.trim()
        if (header != HEADER && header != HEADER_V1) return emptyList()
        val fields = if (header == HEADER) 14 else 10
        val out = ArrayList<ScreenState>()
        var id = firstId
        for (line in lines.drop(1)) {
            if (line.isBlank()) continue
            val p = line.split('|')
            if (p.size != fields) continue
            try {
                val kind = ScreenKind.valueOf(p[0])
                val pose = ScreenPose(p[1].toFloat(), p[2].toFloat(), p[3].toFloat()).clamped()
                val size = ScreenSize.clamp(ScreenSize(p[4].toFloat(), p[5].toFloat()), lockAspect = false)
                val res = ContentResolution(p[7].toInt().coerceIn(2, 2560), p[8].toInt().coerceIn(2, 2560))
                var st = ScreenState(id++, kind, pose, size, p[6] == "1", res, unescape(p[9]))
                if (fields == 14) {
                    val lim = 1.58f
                    fun ang(t: String) = t.toFloat().takeIf { it.isFinite() }?.coerceIn(-lim, lim) ?: 0f
                    st = st.copy(tilt = ang(p[10]), turn = ang(p[11]),
                        aspectLocked = p[12] != "0", minimized = p[13] == "1")
                }
                out += st
            } catch (_: Exception) {
                // skip corrupt line
            }
        }
        return out
    }

    private fun escape(s: String) = s.replace("%", "%25").replace("|", "%7C").replace("\n", "%0A")
    private fun unescape(s: String) = s.replace("%0A", "\n").replace("%7C", "|").replace("%25", "%")
}
