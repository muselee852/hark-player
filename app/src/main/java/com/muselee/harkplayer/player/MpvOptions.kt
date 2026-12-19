package com.muselee.harkplayer.player

/** mpv settings tuned for high-bitrate 4K / Blu-ray remux playback on phones. Pure Kotlin so it is unit-tested. */
object MpvOptions {
    const val VO = "gpu"
    /** Decoder output goes straight to the screen: no OpenGL colour conversion, the panel shows HDR itself. */
    const val VO_DIRECT = "mediacodec_embed"
    const val HWDEC = "mediacodec,mediacodec-copy"
    const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    private val speeds = listOf(1.0, 1.25, 1.5, 2.0, 0.75)

    fun base(configDir: String): List<Pair<String, String>> = listOf(
        "config" to "no",
        "config-dir" to configDir,
        // Same phone defaults as mpv-android (is.xyz.mpv MPVView.initOptions).
        "profile" to "fast",
        "vo" to VO,
        "gpu-context" to "android",
        "opengl-es" to "yes",
        // Zero-copy MediaCodec first (needed for 4K60 HEVC 10-bit); copy-back only as fallback, like mpv-android.
        "hwdec" to HWDEC,
        "hwdec-codecs" to "h264,hevc,av1,vp9,vp8,mpeg2video,mpeg4,vc1",
        "ao" to "audiotrack,opensles",
        "audio-channels" to "auto",
        // Large demuxer cache so 60-100 Mbps remuxes read ahead smoothly.
        "cache" to "yes",
        "demuxer-max-bytes" to "512MiB",
        "demuxer-max-back-bytes" to "64MiB",
        "demuxer-readahead-secs" to "30",
        // After running dry, wait for 15 s of video before playing on (mpv's default is 1 s, which plays a second
        // and stalls again on a slow source — user 12-19, 国宝 on mpv). Same as ExoPlayer's 15 s since 0.8.19.
        "cache-pause" to "yes",
        "cache-pause-wait" to "15",
        "video-sync" to "audio",
        "framedrop" to "vo",
        "tls-verify" to "no",
        "user-agent" to USER_AGENT,
        "sub-auto" to "fuzzy",
        "slang" to "chi,chs,zh,zho,cht,eng",
        "alang" to "chi,zh,zho,eng",
        "keep-open" to "no",
        "save-position-on-quit" to "no",
    )

    /**
     * As Tigerest-Theater 2.9.3 ships it: on an HDR screen, HDR10 / HLG video goes from MediaCodec straight to the
     * SurfaceView (the system shows it as HDR; the OpenGL path tone-maps it and was too slow for a 4K 50 fps HDR
     * film here). Text subtitles are drawn by the app; a picture subtitle (Blu-ray PGS, DVD) keeps the OpenGL path.
     */
    fun wantsDirect(gamma: String, hdrScreen: Boolean, pictureSubtitle: Boolean): Boolean =
        hdrScreen && !pictureSubtitle && (gamma == "pq" || gamma == "hlg")

    /** Subtitle codecs that are pictures, not text (cannot be shown from mpv's sub-text). */
    /** One subtitle track as mpv lists it. */
    data class SubTrack(val id: String, val lang: String, val title: String, val selected: Boolean)

    private val zhLang = Regex("^(chi|zho|zh|chs|cht|zh-.*|cmn|yue)$", RegexOption.IGNORE_CASE)
    private val zhTitle = Regex("中|简|繁|國|国语|chs|cht|chinese|mandarin|cantonese", RegexOption.IGNORE_CASE)

    /**
     * mpv picks by language tag (slang); many files leave the Chinese track untagged, so English won (user 12-19,
     * 国宝). When the selected track is not Chinese, pick the first track tagged or titled Chinese; null = keep.
     */
    fun chineseSubToSelect(tracks: List<SubTrack>): String? {
        fun zh(t: SubTrack) = zhLang.matches(t.lang) || zhTitle.containsMatchIn(t.title)
        if (tracks.any { it.selected && zh(it) }) return null
        return tracks.firstOrNull { zhLang.matches(it.lang) }?.id ?: tracks.firstOrNull { zhTitle.containsMatchIn(it.title) }?.id
    }

    fun isPictureSubtitle(codec: String): Boolean = codec in setOf("hdmv_pgs_subtitle", "dvd_subtitle", "dvb_subtitle", "xsub")

    fun nextSpeed(current: Double): Double {
        val i = speeds.indexOfFirst { kotlin.math.abs(it - current) < 0.01 }
        return speeds[(i + 1).mod(speeds.size)]
    }
}
