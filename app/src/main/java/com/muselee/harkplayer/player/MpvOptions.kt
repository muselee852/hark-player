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
     * 4K above 30 fps or HDR is too heavy for the OpenGL path on phones (frame timeouts, A/V desync seen on a
     * 4K 50 fps HDR film), so it goes straight to the screen. That path draws no subtitles, so text subtitles are
     * shown by the app instead; only a picture subtitle (Blu-ray PGS, DVD) being shown keeps the OpenGL path.
     */
    fun wantsDirect(width: Int, fps: Double, gamma: String, pictureSubtitle: Boolean): Boolean =
        !pictureSubtitle && (gamma == "pq" || gamma == "hlg" || (width >= 3000 && fps > 30.5))

    /** Subtitle codecs that are pictures, not text (cannot be shown from mpv's sub-text). */
    fun isPictureSubtitle(codec: String): Boolean = codec in setOf("hdmv_pgs_subtitle", "dvd_subtitle", "dvb_subtitle", "xsub")

    fun nextSpeed(current: Double): Double {
        val i = speeds.indexOfFirst { kotlin.math.abs(it - current) < 0.01 }
        return speeds[(i + 1).mod(speeds.size)]
    }
}
