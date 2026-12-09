package com.deskvr.core.net

/**
 * H.264 Annex-B helpers for the headset's decoder: find the SPS (type 7) and PPS (type 8) in a
 * keyframe so Android's MediaCodec can be configured with them (csd-0 / csd-1) before the first frame.
 */
object AnnexB {
    const val SPS = 7
    const val PPS = 8
    const val IDR = 5

    /** NAL units in [data], each returned WITH its start code, plus its type. */
    fun split(data: ByteArray): List<Pair<Int, ByteArray>> {
        val starts = ArrayList<Pair<Int, Int>>() // (start-code position, header position)
        var i = 0
        while (i + 3 <= data.size - 1) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0) {
                if (data[i + 2].toInt() == 1) { starts += Pair(i, i + 3); i += 3; continue }
                if (i + 3 < data.size && data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1) { starts += Pair(i, i + 4); i += 4; continue }
            }
            i++
        }
        return starts.mapIndexedNotNull { k, (pos, hdr) ->
            val end = if (k + 1 < starts.size) starts[k + 1].first else data.size
            if (hdr >= end) null else Pair(data[hdr].toInt() and 0x1F, data.copyOfRange(pos, end))
        }
    }

    fun types(data: ByteArray): List<Int> = split(data).map { it.first }

    /** (SPS, PPS) with start codes, or null if the buffer doesn't carry both. */
    fun parameterSets(data: ByteArray): Pair<ByteArray, ByteArray>? {
        val nals = split(data)
        val sps = nals.firstOrNull { it.first == SPS }?.second ?: return null
        val pps = nals.firstOrNull { it.first == PPS }?.second ?: return null
        return Pair(sps, pps)
    }
}
