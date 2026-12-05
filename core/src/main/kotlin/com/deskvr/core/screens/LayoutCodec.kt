package com.deskvr.core.screens

/**
 * Plain-text layout format for auto-save / restore. One screen per line:
 *   kind|yaw|pitch|distance|widthIn|heightIn|curved|resW|resH|source
 * The source (URL) is percent-escaped for '|', '%' and newlines.
 */
object LayoutCodec {
    private const val HEADER = "deskvr-layout-v1"

    fun encode(screens: List<ScreenState>): String = buildString {
        append(HEADER).append('\n')
        for (s in screens) {
            append(s.kind.name).append('|')
            append(s.pose.yaw).append('|').append(s.pose.pitch).append('|').append(s.pose.distance).append('|')
            append(s.size.widthIn).append('|').append(s.size.heightIn).append('|')
            append(if (s.curved) 1 else 0).append('|')
            append(s.resolution.width).append('|').append(s.resolution.height).append('|')
            append(escape(s.source)).append('\n')
        }
    }

    /** Decodes, skipping malformed lines. Ids are reassigned starting at [firstId]. */
    fun decode(text: String, firstId: Int = 1): List<ScreenState> {
        val lines = text.lines()
        if (lines.firstOrNull()?.trim() != HEADER) return emptyList()
        val out = ArrayList<ScreenState>()
        var id = firstId
        for (line in lines.drop(1)) {
            if (line.isBlank()) continue
            val p = line.split('|')
            if (p.size != 10) continue
            try {
                val kind = ScreenKind.valueOf(p[0])
                val pose = ScreenPose(p[1].toFloat(), p[2].toFloat(), p[3].toFloat()).clamped()
                val size = ScreenSize.clamp(ScreenSize(p[4].toFloat(), p[5].toFloat()), lockAspect = false)
                val res = ContentResolution(p[7].toInt().coerceIn(2, 2560), p[8].toInt().coerceIn(2, 2560))
                out += ScreenState(id++, kind, pose, size, p[6] == "1", res, unescape(p[9]))
            } catch (_: Exception) {
                // skip corrupt line
            }
        }
        return out
    }

    private fun escape(s: String) = s.replace("%", "%25").replace("|", "%7C").replace("\n", "%0A")
    private fun unescape(s: String) = s.replace("%0A", "\n").replace("%7C", "|").replace("%25", "%")
}
