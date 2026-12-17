package com.muselee.harkplayer.player

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks

/** Decides from the real tracks of a source whether mpv should play it instead of ExoPlayer. */
object MpvRouting {
    /** Returns why to switch, or null to stay on ExoPlayer. */
    fun reasonFor(tracks: Tracks): String? {
        for (type in listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO)) {
            if (tracks.containsType(type) && !tracks.isTypeSupported(type)) {
                return if (type == C.TRACK_TYPE_VIDEO) "视频编码不支持" else "音频编码不支持"
            }
        }
        val mimes = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
            .flatMap { g -> (0 until g.length).map { g.getTrackFormat(it).sampleMimeType ?: "" } }
        return reasonForSubtitles(mimes)
    }

    /** ASS/SSA styling (positions, fonts, effects) is only drawn faithfully by mpv. */
    fun reasonForSubtitles(mimes: List<String>): String? =
        if (mimes.any { it == MimeTypes.TEXT_SSA }) "ASS 特效字幕" else null
}
