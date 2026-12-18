package com.muselee.harkplayer.player

import android.content.Context
import com.muselee.harkplayer.data.Http
import com.muselee.harkplayer.data.QuarkAccount
import com.muselee.harkplayer.download.BlockCache
import com.muselee.harkplayer.download.MediaSource
import com.muselee.harkplayer.download.QuarkOwnSource
import com.muselee.harkplayer.download.QuarkSource
import com.muselee.harkplayer.download.Sources
import com.muselee.harkplayer.log.AppLog

/** Plays a cloud file in mpv: from the cache when complete, else through the parallel proxy with read-ahead. */
object SourcePlayer {
    suspend fun play(context: Context, name: String, source: MediaSource) {
        PlayTiming.start("网盘 $name")
        val proxy = ParallelProxy.get(Http.client)
        BlockCache.completeSize(source.key)?.let { size ->
            AppLog.i("Play", "已完整缓存，直接从本机播放：$name")
            val local = proxy.register("", emptyMap(), source, name, knownSize = size)
            PlayerLauncher.playlist(context, "", listOf(name), listOf(local), 0, mpv = true)
            return
        }
        val r = Sources.resolve(source)
        PlayTiming.mark("网盘取直链")
        if (r.hls) {
            // shortcut: HLS goes straight to mpv with no parallel segment prefetch through the proxy, add segment prefetch when HLS sources stall on throttled links.
            PlayerLauncher.playlist(context, "", listOf(name), listOf(r.url), 0, mpv = true,
                tempIds = listOfNotNull(r.tempId), headers = r.headers)
            return
        }
        val ahead = if (source is QuarkSource || source is QuarkOwnSource) QuarkAccount.aheadGb.toLong() shl 30 else 0L
        val local = proxy.register(r.url, r.headers, source, name, r.tuning, ahead)
        PlayerLauncher.playlist(context, "", listOf(name), listOf(local), 0, mpv = true, tempIds = listOfNotNull(r.tempId))
    }
}
