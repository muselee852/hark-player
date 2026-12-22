package com.muselee.harkplayer.download

import com.muselee.harkplayer.data.Http
import com.muselee.harkplayer.log.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.File
import java.io.IOException

/** m3u8 downloads: segments go into the cache (cache/media/hls/<key>/), then a local playlist is remuxed to MKV. */
object HlsCache {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val root: File get() = File(BlockCache.root, "hls").apply { mkdirs() }

    data class Segment(val uri: String, val duration: Double, val keyUri: String?, val iv: String?, val mapUri: String?)
    data class Playlist(val segments: List<Segment>, val variants: List<Pair<Long, String>>, val mediaSequence: Long = 0)

    /** Parses a media or master playlist; relative URIs are resolved against [base]. */
    fun parse(text: String, base: String): Playlist {
        val segs = mutableListOf<Segment>(); val variants = mutableListOf<Pair<Long, String>>()
        var dur = 0.0; var key: String? = null; var iv: String? = null; var map: String? = null; var bw: Long? = null
        var seq = 0L
        fun abs(u: String) = runCatching { base.toHttpUrl().resolve(u)?.toString() }.getOrNull() ?: u
        fun attr(line: String, name: String) = Regex("""$name=("([^"]*)"|[^,]*)""").find(line)?.let { it.groupValues[2].ifEmpty { it.groupValues[1] } }
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
            when {
                line.startsWith("#EXT-X-STREAM-INF") -> bw = attr(line, "BANDWIDTH")?.toLongOrNull() ?: 0
                line.startsWith("#EXTINF") -> dur = line.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: 0.0
                line.startsWith("#EXT-X-KEY") -> {
                    val method = attr(line, "METHOD")
                    if (method == "NONE") { key = null; iv = null }
                    else if (method == "AES-128") { key = attr(line, "URI")?.let(::abs); iv = attr(line, "IV") }
                    else throw IOException("不支持的加密方式 $method")
                }
                line.startsWith("#EXT-X-MEDIA-SEQUENCE") -> seq = line.substringAfter(':').trim().toLongOrNull() ?: 0
                line.startsWith("#EXT-X-MAP") -> map = attr(line, "URI")?.let(::abs)
                line.startsWith("#") -> Unit
                bw != null -> { variants += bw!! to abs(line); bw = null }
                else -> { segs += Segment(abs(line), dur, key, iv, map); dur = 0.0 }
            }
        }
        return Playlist(segs, variants, seq)
    }

    private fun get(url: String, headers: Map<String, String>): ByteArray {
        val req = Request.Builder().url(url).apply { headers.forEach { (k, v) -> header(k, v) } }.build()
        Http.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return r.body.bytes()
        }
    }

    fun dir(key: String) = File(root, key)

    fun list(): List<BlockCache.Info> = root.listFiles().orEmpty().mapNotNull { d ->
        runCatching {
            val meta = json.decodeFromString(BlockCache.Meta.serializer(), File(d, "meta.json").readText())
            val total = meta.size.toInt() // number of segments
            val done = d.listFiles { f -> f.name.startsWith("seg_") }.orEmpty()
            val bytes = done.sumOf { it.length() }
            BlockCache.Info(meta, bytes, File(d, "local.m3u8").exists(), if (total > 0) done.size.toFloat() / total else 0f)
        }.getOrNull()
    }

    fun delete(key: String) { dir(key).takeIf { it.exists() }?.deleteRecursively() }

    /**
     * Downloads every segment (16 at a time) into the cache and writes local.m3u8.
     * Already downloaded segments are skipped, so a stopped download resumes.
     */
    suspend fun download(src: HlsSource, name: String, onProgress: (done: Int, total: Int, bytes: Long) -> Unit): File =
        withContext(Dispatchers.IO) {
            var pl = parse(String(get(src.url, src.headers)), src.url)
            if (pl.segments.isEmpty() && pl.variants.isNotEmpty()) {
                val best = pl.variants.maxBy { it.first }.second
                AppLog.i("HLS", "选择最高码率：$best")
                pl = parse(String(get(best, src.headers)), best)
            }
            if (pl.segments.isEmpty()) throw IOException("m3u8 里没有分片")
            val d = dir(src.key).apply { mkdirs() }
            val meta = BlockCache.Meta(src.key, name, pl.segments.size.toLong(), src)
            File(d, "meta.json").writeText(json.encodeToString(BlockCache.Meta.serializer(), meta))
            val keys = pl.segments.mapNotNull { it.keyUri }.distinct().withIndex().associate { (i, u) -> u to "key_$i.bin" }
            keys.forEach { (u, f) -> File(d, f).takeIf { !it.exists() }?.writeBytes(get(u, src.headers)) }
            val maps = pl.segments.mapNotNull { it.mapUri }.distinct().withIndex().associate { (i, u) -> u to "init_$i.mp4" }
            maps.forEach { (u, f) -> File(d, f).takeIf { !it.exists() }?.writeBytes(get(u, src.headers)) }

            val total = pl.segments.size
            var done = d.listFiles { f -> f.name.startsWith("seg_") }.orEmpty().size
            var bytes = d.listFiles { f -> f.name.startsWith("seg_") }.orEmpty().sumOf { it.length() }
            val gate = Semaphore(16)
            BlockCache.busy += src.key
            try { coroutineScope {
                pl.segments.mapIndexed { i, s ->
                    async {
                        val f = File(d, "seg_%05d.ts".format(i))
                        if (f.exists()) return@async
                        gate.withPermit {
                            ensureActive()
                            BlockCache.makeRoom(4L shl 20, setOf(src.key))
                            var data: ByteArray? = null
                            for (attempt in 0 until 4) {
                                data = runCatching { get(s.uri, src.headers) }.onFailure {
                                    AppLog.w("HLS", "分片 $i 第 ${attempt + 1} 次失败：${it.message}")
                                }.getOrNull()
                                if (data != null) break
                                Thread.sleep(500L * (attempt + 1))
                            }
                            val ok = data ?: throw IOException("分片 $i 下载失败")
                            val tmp = File(d, "tmp_$i"); tmp.writeBytes(ok); tmp.renameTo(f)
                            synchronized(this@HlsCache) { done++; bytes += ok.size; onProgress(done, total, bytes) }
                        }
                    }
                }.awaitAll()
            } } finally { BlockCache.busy -= src.key }
            // Local playlist for FFmpeg (file + crypto protocols).
            val sb = StringBuilder("#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:${pl.segments.maxOf { it.duration }.toInt() + 1}\n#EXT-X-MEDIA-SEQUENCE:${pl.mediaSequence}\n")
            var lastKey: String? = "-"; var lastMap: String? = null
            pl.segments.forEachIndexed { i, s ->
                if (s.mapUri != lastMap && s.mapUri != null) { sb.append("#EXT-X-MAP:URI=\"${maps[s.mapUri]}\"\n"); lastMap = s.mapUri }
                if (s.keyUri != lastKey) {
                    sb.append(if (s.keyUri == null) "#EXT-X-KEY:METHOD=NONE\n"
                    else "#EXT-X-KEY:METHOD=AES-128,URI=\"${keys[s.keyUri]}\"" + (s.iv?.let { ",IV=$it" } ?: "") + "\n")
                    lastKey = s.keyUri
                }
                sb.append("#EXTINF:${s.duration},\nseg_%05d.ts\n".format(i))
            }
            sb.append("#EXT-X-ENDLIST\n")
            File(d, "local.m3u8").also { it.writeText(sb.toString()) }
        }
}
