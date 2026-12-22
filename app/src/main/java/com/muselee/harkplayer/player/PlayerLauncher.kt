package com.muselee.harkplayer.player

import android.content.Context
import android.content.Intent

/** Starts [PlayerActivity]. VOD: a playlist of episodes. Live: one channel whose urls are fallbacks. */
object PlayerLauncher {
    const val EXTRA_TITLES = "titles"
    const val EXTRA_URLS = "urls"
    const val EXTRA_INDEX = "index"
    const val EXTRA_LIVE = "live"
    const val EXTRA_NAME = "name"
    const val EXTRA_REFERER = "referer"
    /** PikPak drive files to delete for good when the player closes. */
    const val EXTRA_TEMP_IDS = "pikpak_temp_ids"
    /** Extra HTTP headers for mpv ("Name: value" lines), e.g. Quark transcoded HLS needs the login cookie. */
    const val EXTRA_HEADERS = "headers"
    /** Resume position when ExoPlayer hands a video over to mpv. */
    const val EXTRA_START_MS = "start_ms"
    /** This launch belongs to [PlaybackSession] (player shows its 线路 / 选集). */
    const val EXTRA_SESSION = "session"
    /** User picked ExoPlayer in the player: don't hand over to mpv automatically. */
    const val EXTRA_FORCE_EXO = "force_exo"

    /** Opened from a show before its stream is known: the player waits (cover + spinner) for [playlist]. */
    const val EXTRA_PENDING = "pending"
    /** Opened from a file in a folder: play full screen at once, back goes straight back to the folder (user 12-22). */
    const val EXTRA_FULL = "full"
    private const val EXTRA_SEQ = "launch_seq"

    @Volatile private var seq = 0
    /** [seq] of the last launch of the mpv page (it replaces a waiting ExoPlayer page instead of loading in it). */
    @Volatile private var mpvSeq = 0

    /**
     * A waiting page that the system only creates after an mpv page already replaced it (stream found before the
     * waiting page was ever shown, then back pressed): it must close at once instead of showing up again.
     */
    fun replacedBeforeShown(intent: android.content.Intent?): Boolean {
        val mine = intent?.getIntExtra(EXTRA_SEQ, 0) ?: 0
        return mine != 0 && mpvSeq > mine
    }

    /** Local files and Blu-ray style containers go to mpv; streams go to ExoPlayer. */
    fun prefersMpv(url: String): Boolean {
        val lower = url.lowercase()
        if (lower.startsWith("content://") || lower.startsWith("file://") || lower.startsWith("/")) return true
        val path = lower.substringBefore('?')
        // .mkv opens in ExoPlayer first (it plays MKV, and HDR / 4K60 only show smoothly there); it moves to mpv on its own
        // when a track is unsupported or ASS subtitles need mpv (MpvRouting).
        return listOf(".m2ts", ".mts", ".iso", ".avi", ".wmv", ".rmvb", ".vob").any { path.endsWith(it) }
    }

    fun playlist(
        context: Context, name: String, titles: List<String>, urls: List<String>, index: Int,
        // Proxy/cloud urls often have no extension, so the file name decides too.
        mpv: Boolean = listOfNotNull(urls.getOrNull(index), titles.getOrNull(index)).any(::prefersMpv),
        referer: String? = null,
        tempIds: List<String> = emptyList(),
        headers: Map<String, String> = emptyMap(),
        startMs: Long = 0,
        forceExo: Boolean = false,
        keepSession: Boolean = false,
    ) {
        com.muselee.harkplayer.log.AppLog.i("Play", "播放 ${titles.getOrNull(index).orEmpty()}（${if (mpv) "mpv" else "ExoPlayer"}）${urls.getOrNull(index)?.take(120)}")
        PlayTiming.mark("启动播放器（${if (mpv) "mpv" else "ExoPlayer"}）")
        val session = keepSession || PlaybackSession.claim(name)
        if (mpv) mpvSeq = ++seq
        // A player page is already up (the waiting page or the other core): the new page takes its place with no
        // open animation, so the user sees the same page start playing instead of a second page sliding in.
        val replacing = session || BasePlayerActivity.onScreen
        context.startActivity(
            Intent(context, if (mpv) MpvPlayerActivity::class.java else PlayerActivity::class.java)
                .putExtra(EXTRA_NAME, name)
                .putExtra(EXTRA_TITLES, titles.toTypedArray())
                .putExtra(EXTRA_URLS, urls.toTypedArray())
                .putExtra(EXTRA_INDEX, index)
                .putExtra(EXTRA_REFERER, referer)
                .putExtra(EXTRA_TEMP_IDS, tempIds.toTypedArray())
                .putExtra(EXTRA_HEADERS, headers.map { "${it.key}: ${it.value}" }.toTypedArray())
                .putExtra(EXTRA_START_MS, startMs)
                .putExtra(EXTRA_SESSION, session)
                .putExtra(EXTRA_FORCE_EXO, forceExo)
                // Same core already on screen (next episode): it reloads in place instead of stacking a second player.
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .apply { if (replacing) addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION) }
        )
    }

    /**
     * Opens the player page for a show right away, in portrait with its details under the video; the stream
     * follows through [playlist] (same core: loads in place; other core: replaces this one).
     */
    fun pending(context: Context, name: String, full: Boolean = false) {
        context.startActivity(
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_NAME, name)
                .putExtra(EXTRA_FULL, full)
                .putExtra(EXTRA_PENDING, true)
                .putExtra(EXTRA_SESSION, true)
                .putExtra(EXTRA_SEQ, ++seq)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            // Soft fade like the app's own screens, not the system's sliding page turn.
            android.app.ActivityOptions.makeCustomAnimation(context, android.R.anim.fade_in, android.R.anim.fade_out).toBundle()
        )
    }

    fun live(context: Context, name: String, urls: List<String>) {
        context.startActivity(
            Intent(context, PlayerActivity::class.java)
                .putExtra(EXTRA_NAME, name)
                .putExtra(EXTRA_TITLES, urls.indices.map { "$name 线路${it + 1}" }.toTypedArray())
                .putExtra(EXTRA_URLS, urls.toTypedArray())
                .putExtra(EXTRA_LIVE, true)
        )
    }
}
