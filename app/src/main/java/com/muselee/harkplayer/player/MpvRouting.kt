package com.muselee.harkplayer.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi

/** Decides from the real tracks of a source whether mpv should play it instead of ExoPlayer. */
object MpvRouting {
    /** Returns why to switch, or null to stay on ExoPlayer. */
    @OptIn(UnstableApi::class)
    fun reasonFor(tracks: Tracks): String? {
        for (type in listOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO)) {
            // "Exceeds capabilities" (a 4K HEVC stream above the decoder's advertised level) still plays: the phone's
            // hardware decoder reached the first frame in the logs, so only a truly missing decoder switches.
            if (tracks.containsType(type) && !tracks.isTypeSupported(type, /* allowExceedsCapabilities = */ true)) {
                return if (type == C.TRACK_TYPE_VIDEO) "视频编码不支持" else "音频编码不支持"
            }
        }
        val video = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }?.getTrackFormat(0)
        // As the Jellyfin app does: heavy video (HDR, 4K above 30 fps) stays on ExoPlayer, which sends it straight to
        // the screen (real HDR, no slow OpenGL pass); its basic ASS drawing beats a stuttering picture in mpv.
        if (video != null && isHeavy(video.colorInfo?.colorTransfer, video.width, video.frameRate)) return null
        val mimes = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
            .flatMap { g -> (0 until g.length).map { g.getTrackFormat(it).sampleMimeType ?: "" } }
        return reasonForSubtitles(mimes)
    }

    @OptIn(UnstableApi::class)
    fun isHeavy(colorTransfer: Int?, width: Int, fps: Float): Boolean =
        colorTransfer == C.COLOR_TRANSFER_ST2084 || colorTransfer == C.COLOR_TRANSFER_HLG || (width >= 3000 && fps > 30.5f)

    /** ASS/SSA styling (positions, fonts, effects) is only drawn faithfully by mpv. */
    fun reasonForSubtitles(mimes: List<String>): String? =
        if (mimes.any { it == MimeTypes.TEXT_SSA }) "ASS 特效字幕" else null
}
