package com.muselee.harkplayer.player

import androidx.media3.common.MimeTypes

/** Picks a MIME type hint for URLs whose extension does not reveal the format (e.g. "...m3u8?token=" or "/play?type=m3u8"). */
object MediaTypes {
    fun guess(url: String): String? {
        val lower = url.lowercase()
        val path = lower.substringBefore('?').substringBefore('#')
        return when {
            lower.startsWith("rtsp://") -> MimeTypes.APPLICATION_RTSP
            path.endsWith(".m3u8") || path.endsWith(".m3u") -> MimeTypes.APPLICATION_M3U8
            path.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
            path.endsWith(".mp4") || path.endsWith(".mkv") || path.endsWith(".flv") ||
                path.endsWith(".ts") || path.endsWith(".webm") || path.endsWith(".mov") -> null
            lower.contains("m3u8") -> MimeTypes.APPLICATION_M3U8
            lower.contains(".mpd") -> MimeTypes.APPLICATION_MPD
            else -> null
        }
    }
}
