package com.muselee.harkplayer.player

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build

/** What this phone's video decoders can do, so the user can see if 4K60 is decoded in hardware. */
object DecoderInfo {
    data class Row(val format: String, val decoder: String, val hardware: Boolean, val can4k60: Boolean)

    private val formats = listOf(
        "H.265 / HEVC" to "video/hevc",
        "H.264 / AVC" to "video/avc",
        "AV1" to "video/av01",
        "VP9" to "video/x-vnd.on2.vp9",
        "Dolby Vision" to "video/dolby-vision",
    )

    fun rows(): List<Row> {
        val codecs = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
        return formats.map { (label, mime) ->
            val candidates = codecs.filter { info -> info.supportedTypes.any { it.equals(mime, ignoreCase = true) } }
            val best = candidates.sortedByDescending { score(it, mime) }.firstOrNull()
            if (best == null) Row(label, "不支持", hardware = false, can4k60 = false)
            else Row(label, best.name, isHardware(best), supports4k60(best, mime))
        }
    }

    private fun score(info: MediaCodecInfo, mime: String) =
        (if (isHardware(info)) 2 else 0) + (if (supports4k60(info, mime)) 1 else 0)

    private fun isHardware(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
        else !info.name.lowercase().let { it.startsWith("omx.google.") || it.startsWith("c2.android.") }

    private fun supports4k60(info: MediaCodecInfo, mime: String): Boolean = runCatching {
        val type = info.supportedTypes.first { it.equals(mime, ignoreCase = true) }
        val video = info.getCapabilitiesForType(type).videoCapabilities ?: return false
        video.areSizeAndRateSupported(3840, 2160, 60.0) || video.areSizeAndRateSupported(2160, 3840, 60.0)
    }.getOrDefault(false)
}
