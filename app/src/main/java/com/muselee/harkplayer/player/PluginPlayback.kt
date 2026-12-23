package com.muselee.harkplayer.player

import android.content.Context
import com.muselee.harkplayer.data.Http
import com.muselee.harkplayer.data.QuarkAccount
import com.muselee.harkplayer.download.HttpSource
import com.muselee.harkplayer.log.AppLog
import com.muselee.harkplayer.plugin.PluginException
import com.muselee.harkplayer.plugin.PluginHost
import com.muselee.harkplayer.plugin.PluginManifest
import com.muselee.harkplayer.plugin.PluginStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/**
 * Plays a stream a plugin returned (idj1 §4: the plugin only says where and with which headers).
 * HLS → player with the headers. A direct file whose server takes Range requests goes through the local
 * multi-connection proxy (adaptive connections + read-ahead cache, the 原画加速 settings) so large original-quality
 * files start and seek fast; otherwise it is played directly. mkv & co. open in mpv as elsewhere.
 */
object PluginPlayback {
    /** [trusted]: a TVBox spider's stream (no idj1 sandbox; LAN addresses such as a home media server are fine). */
    /** [startMs]: resume position from 观看历史. */
    suspend fun play(context: Context, title: String, stream: PluginStream, manifest: PluginManifest?, trusted: Boolean = false, startMs: Long = 0) =
        launch(context, prepare(title, stream, manifest, trusted), startMs)

    /** What [play] hands to the player. Worked out by [prepare] without opening anything, so the next episode can be ready ahead. */
    class Ready(val name: String, val title: String, val url: String, val mpv: Boolean, val headers: Map<String, String>)

    /** Content keys of encrypted streams by the url the player opens (local proxy url or the stream url); mpv reads them. */
    private val keys = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun keyFor(url: String): String? = keys[url]
    private fun ready(name: String, title: String, url: String, mpv: Boolean, headers: Map<String, String>, key: String): Ready {
        if (key.isEmpty()) return Ready(name, title, url, mpv, headers)
        keys[url] = key
        // ExoPlayer has no plain-key decryption for these files; mpv does (lavf decryption_key), as 小果影视 plays them.
        return Ready(name, title, url, true, headers)
    }

    fun launch(context: Context, r: Ready, startMs: Long = 0) =
        PlayerLauncher.playlist(context, r.name, listOf(r.title), listOf(r.url), 0, mpv = r.mpv, headers = r.headers, startMs = startMs)

    /** Fetches the first bytes of a proxied stream into the cache (no-op for streams played directly). */
    suspend fun warm(r: Ready) = withContext(Dispatchers.IO) {
        if (r.url.startsWith("http://127.0.0.1")) ParallelProxy.get(Http.client).warm(r.url)
    }

    suspend fun prepare(title: String, stream: PluginStream, manifest: PluginManifest?, trusted: Boolean = false): Ready {
        val url = stream.url.toHttpUrlOrNull() ?: throw PluginException("E_PARSE", "播放地址无效")
        val tag = if (trusted) "Spider" else "Plugin:${manifest?.name.orEmpty()}"
        if (!trusted) withContext(Dispatchers.IO) {
            if (PluginHost.resolvesToPrivate(url.host)) throw PluginException("E_PERMISSION", "播放地址指向本机/内网，已拦截")
        }
        if (manifest != null && !manifest.media.allows(url.host)) AppLog.w(tag, "播放域名 ${url.host} 不在 permissions.media 里，仍尝试播放")
        if (stream.unsupported.isNotEmpty()) AppLog.w(tag, "流声明了本 App 不支持的处理 ${stream.unsupported}，按普通流播放，可能失败")
        stream.expiresAt?.let { exp ->
            val min = (exp - System.currentTimeMillis()) / 60_000
            if (min < 120) AppLog.i(tag, "播放链接约 $min 分钟后过期；过期后需要回到详情页重新点播")
        }
        val name = title.ifBlank { stream.name.ifBlank { "视频" } }
        // The file type decides the core (mkv → mpv); the url of a proxied stream carries no extension.
        val typeHint = "$name.${stream.format}"
        if (stream.format == "hls") {
            // ExoPlayer recognises HLS by the url; without an .m3u8 hint mpv probes the content instead.
            val exo = MediaTypes.guess(stream.url) == androidx.media3.common.MimeTypes.APPLICATION_M3U8
            return Ready(name, name, stream.url, !exo, stream.headers)
        }
        // The plugin told us the size (PikPak): no separate check, the first chunk is the first trip (saves ~3 s).
        val range = if (stream.size > 0) stream.size to null
        else withContext(Dispatchers.IO) { runCatching { rangeProbe(stream) }.getOrNull() }
        PlayTiming.mark("检查分段请求")
        val mpv = PlayerLauncher.prefersMpv(typeHint) || PlayerLauncher.prefersMpv(stream.url)
        if (range == null) {
            AppLog.i(tag, "服务器不支持分段请求，直接播放")
            return ready(name, typeHint, stream.url, mpv, stream.headers, stream.key)
        }
        // The size from this check is reused, so the proxy does not ask the server a second time before the first bytes.
        val local = ParallelProxy.get(Http.client).register(stream.url, stream.headers, HttpSource(stream.url, stream.headers), name,
            QuarkAccount.tuning(), QuarkAccount.aheadGb.toLong() shl 30, knownSize = range.first, contentType = range.second)
        return ready(name, typeHint, local, mpv, emptyMap(), stream.key)
    }

    /** Whole size and Content-Type when the server answers a Range request (206 with a total), else null. */
    private fun rangeProbe(s: PluginStream): Pair<Long, String?>? {
        val req = Request.Builder().url(s.url).apply { s.headers.forEach { (k, v) -> header(k, v) } }.header("Range", "bytes=0-0").build()
        // Same client as the proxy's chunks (PikPak: HTTP/1.1 only), so the first chunk reuses this connection (0.8.45).
        return ParallelProxy.get(Http.client).clientFor(s.url).newCall(req).execute().use { r ->
            if (r.code != 206) return@use null
            // 206 without a usable total: still ranged; -1 lets the proxy probe the size itself.
            val total = r.header("Content-Range")?.substringAfter('/')?.trim()?.toLongOrNull() ?: -1L
            total to r.header("Content-Type")
        }
    }
}
