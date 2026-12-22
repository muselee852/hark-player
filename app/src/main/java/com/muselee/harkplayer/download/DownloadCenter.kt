package com.muselee.harkplayer.download

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import com.muselee.harkplayer.data.Http
import com.muselee.harkplayer.log.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException

enum class DlStatus { QUEUED, RUNNING, REMUXING, DONE, FAILED, PAUSED }

@Serializable
data class DownloadTask(
    val id: String, val name: String, val source: MediaSource,
    val size: Long = -1, val done: Long = 0, val status: DlStatus = DlStatus.QUEUED,
    val message: String? = null, val output: String? = null, val speed: Long = 0, val progress: Float = 0f,
    /** 先缓存再看: fill the playback cache only (no MKV copy); the cache is kept for playing. */
    val cacheOnly: Boolean = false,
)

/**
 * Download queue. Every download is first cached (BlockCache / HlsCache; connections per source, see [Tuning]),
 * then remuxed losslessly to MKV into Download/HarkPlayer, and the cache copy is removed.
 * Finished downloads are not limited by the 12 GB cache, only by free phone storage.
 */
object DownloadCenter {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks
    private var worker: Job? = null
    private var current: Pair<String, Job>? = null
    private lateinit var store: File
    private lateinit var appContext: Context

    val outputDir: File get() = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "HarkPlayer")

    fun init(context: Context) {
        appContext = context.applicationContext
        store = File(context.filesDir, "downloads.json")
        val saved = runCatching { json.decodeFromString(ListSerializer(DownloadTask.serializer()), store.readText()) }.getOrDefault(emptyList())
        // Interrupted work is shown as paused; the cache keeps what was already fetched.
        _tasks.value = saved.map { if (it.status == DlStatus.RUNNING || it.status == DlStatus.REMUXING || it.status == DlStatus.QUEUED) it.copy(status = DlStatus.PAUSED, speed = 0) else it }
    }

    private fun save() = runCatching { store.writeText(json.encodeToString(ListSerializer(DownloadTask.serializer()), _tasks.value)) }

    private fun set(id: String, f: (DownloadTask) -> DownloadTask) {
        _tasks.update { list -> list.map { if (it.id == id) f(it) else it } }
    }

    fun enqueue(context: Context, name: String, source: MediaSource, cacheOnly: Boolean = false) {
        if (_tasks.value.any { it.source.key == source.key && it.status != DlStatus.DONE && it.status != DlStatus.FAILED }) return
        val t = DownloadTask(UUID.randomUUID().toString(), name, source, cacheOnly = cacheOnly)
        _tasks.update { it + t }
        save()
        AppLog.i("Download", (if (cacheOnly) "加入先缓存：" else "加入下载：") + name)
        DownloadService.start(context)
    }

    fun enqueueAll(context: Context, items: List<Pair<String, MediaSource>>) = items.forEach { (n, s) -> enqueue(context, n, s) }

    fun resume(context: Context, id: String) { set(id) { it.copy(status = DlStatus.QUEUED, message = null) }; save(); DownloadService.start(context) }

    fun pause(id: String) {
        if (current?.first == id) current?.second?.cancel()
        set(id) { it.copy(status = DlStatus.PAUSED, speed = 0) }; save()
    }

    /** Removes the task; [deleteFiles] also removes its cache (and the finished file). */
    fun remove(id: String, deleteFiles: Boolean) {
        if (current?.first == id) current?.second?.cancel()
        val t = _tasks.value.firstOrNull { it.id == id } ?: return
        _tasks.update { list -> list.filterNot { it.id == id } }
        save()
        if (deleteFiles) {
            BlockCache.delete(t.source.key)
            t.output?.let { File(it).delete() }
        }
    }

    fun clearFinished() { _tasks.update { l -> l.filterNot { it.status == DlStatus.DONE } }; save() }

    /** A task is filling this cache entry right now (the player's read-ahead then stays out of its way). */
    fun isCaching(key: String) = _tasks.value.any { it.status == DlStatus.RUNNING && it.source.key == key }

    fun hasWork() = _tasks.value.any { it.status == DlStatus.QUEUED || it.status == DlStatus.RUNNING || it.status == DlStatus.REMUXING }

    /** Runs queued tasks one after another (each uses 16 connections). Returns when the queue is empty. */
    suspend fun runQueue() {
        while (true) {
            val next = _tasks.value.firstOrNull { it.status == DlStatus.QUEUED } ?: return
            val job = scope.launch { runTask(next) }
            current = next.id to job
            job.join()
            current = null
        }
    }

    private suspend fun runTask(t: DownloadTask) {
        set(t.id) { it.copy(status = DlStatus.RUNNING, message = null) }
        AppLog.i("Download", "开始：${t.name}")
        val temps = mutableListOf<String>()
        try {
            suspend fun hls(src: HlsSource) = HlsCache.download(src, t.name) { done, total, bytes ->
                set(t.id) { it.copy(done = bytes, progress = done.toFloat() / total, message = "$done/$total 分片") }
            }.path
            val input: String = when (val src = t.source) {
                is HlsSource -> hls(src)
                else -> {
                    val r = Sources.resolve(src); r.tempId?.let(temps::add)
                    if (r.hls) {
                        AppLog.w("Download", "${t.name}：原画拿不到，改下转码版")
                        hls(HlsSource(r.url, r.headers))
                    } else {
                        val file = fetchToCache(t, src, r) { it.tempId?.let(temps::add) }
                        if (t.cacheOnly) {
                            set(t.id) { it.copy(status = DlStatus.DONE, progress = 1f, message = "已缓存完整，可直接播放", speed = 0) }
                            AppLog.i("Download", "先缓存完成：${t.name}")
                            return
                        }
                        file.path
                    }
                }
            }
            set(t.id) { it.copy(status = DlStatus.REMUXING, message = "转封装 MKV…", speed = 0) }
            val out = remuxToDownloads(t, input)
            BlockCache.delete(t.source.key)
            set(t.id) { it.copy(status = DlStatus.DONE, output = out.path, progress = 1f, message = null, speed = 0) }
            AppLog.i("Download", "完成：${out.path}")
            MediaScannerConnection.scanFile(appContext, arrayOf(out.path), null, null)
        } catch (e: CancellationException) {
            AppLog.i("Download", "已暂停：${t.name}")
            set(t.id) { if (it.status == DlStatus.RUNNING || it.status == DlStatus.REMUXING) it.copy(status = DlStatus.PAUSED, speed = 0) else it }
        } catch (e: Throwable) {
            AppLog.e("Download", "失败：${t.name}", e)
            set(t.id) { it.copy(status = DlStatus.FAILED, message = e.message ?: e.javaClass.simpleName, speed = 0) }
        } finally {
            if (temps.isNotEmpty()) scope.launch { TempFiles.delete(temps) }
            save()
        }
    }

    private fun probeSize(r: Resolved): Long {
        val req = Request.Builder().url(r.url).apply { r.headers.forEach { (k, v) -> header(k, v) } }.header("Range", "bytes=0-0").build()
        Http.client.newCall(req).execute().use { resp ->
            if (resp.code >= 400) throw IOException("HTTP ${resp.code}")
            return resp.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                ?: resp.body.contentLength().takeIf { it > 0 } ?: throw IOException("无法获取文件大小")
        }
    }

    /**
     * Fills every missing block of the cache entry with parallel range requests sized by the source's [Tuning].
     * Workers beyond the [ConcurrencyTuner] limit wait, so connections rise while it helps and drop on 403/429.
     * [onResolved] sees re-resolved (expired) links so their temp files get cleaned up too.
     */
    private suspend fun fetchToCache(t: DownloadTask, src: MediaSource, first: Resolved, onResolved: (Resolved) -> Unit): File = withContext(Dispatchers.IO) {
        var resolved = first
        val tuning = first.tuning
        val size = probeSize(resolved)
        val entry = BlockCache.entry(src, t.name, size)
        val ranges = java.util.concurrent.ConcurrentLinkedQueue<LongRange>()
        var b = entry.firstMissing()
        val blocksPerChunk = (tuning.chunk / BlockCache.BLOCK).toInt()
        while (b >= 0) {
            var e = b
            while (e + 1 < entry.blockCount && e + 1 - b < blocksPerChunk && !entry.isCached(e + 1)) e++
            ranges += (b * BlockCache.BLOCK)..minOf((e + 1) * BlockCache.BLOCK, size) - 1
            b = entry.firstMissing(e + 1)
        }
        val tuner = ConcurrencyTuner(tuning.threads, 2, tuning.maxThreads)
        val busy = AtomicInteger(0)
        val got = AtomicLong(entry.cachedBytes)
        var lastBytes = got.get(); var lastTime = System.currentTimeMillis()
        var windowBytes = got.get(); var windowTime = lastTime; var windowSaturated = true
        AppLog.i("Download", "${t.name}：起始 ${tuning.threads} 线程（最多 ${tuning.maxThreads}）× ${tuning.chunk shr 20}MB")
        set(t.id) { it.copy(size = size, done = got.get(), progress = got.get().toFloat() / size) }
        BlockCache.busy += src.key
        try { coroutineScope {
            (0 until tuning.maxThreads).map { worker ->
                async {
                    while (true) {
                        ensureActive()
                        if (worker >= tuner.limit) { kotlinx.coroutines.delay(500); if (ranges.isEmpty()) break else continue }
                        val range = ranges.poll() ?: break
                        BlockCache.makeRoom(range.last - range.first + 1, setOf(src.key))
                        var attempt = 0
                        busy.incrementAndGet()
                        try {
                            while (true) {
                                ensureActive()
                                try {
                                    val data = fetch(resolved, range.first, range.last)
                                    entry.write(range.first, data)
                                    break
                                } catch (e: IOException) {
                                    attempt++
                                    AppLog.w("Download", "${t.name} 区段 ${range.first} 第 $attempt 次失败：${e.message}")
                                    if (e is ThrottledException) AppLog.w("Download", "${t.name} 被限流，降到 ${tuner.onThrottle()} 线程")
                                    if (attempt == 3 && src !is HttpSource) runCatching { resolved = Sources.resolve(src).also(onResolved) } // link expired
                                    if (attempt >= 6) throw e
                                    kotlinx.coroutines.delay((if (e is ThrottledException) 2000L else 1000L) * attempt)
                                }
                            }
                        } finally { busy.decrementAndGet() }
                        val now = got.addAndGet(range.last - range.first + 1)
                        val ms = System.currentTimeMillis()
                        synchronized(this@DownloadCenter) {
                            if (busy.get() + 1 < tuner.limit && ranges.isNotEmpty()) windowSaturated = false
                            if (ms - lastTime >= 1000) {
                                val speed = (now - lastBytes) * 1000 / (ms - lastTime)
                                lastBytes = now; lastTime = ms
                                val eta = if (speed > 0) " · 还需 ${formatEta((size - now) / speed)}" else ""
                                set(t.id) { it.copy(done = now, progress = now.toFloat() / size, speed = speed,
                                    message = "${tuner.limit} 线程$eta") }
                            }
                            if (ms - windowTime >= 5000) {
                                val rate = (now - windowBytes) * 1000.0 / (ms - windowTime)
                                val before = tuner.limit
                                val after = tuner.onWindow(rate, windowSaturated)
                                AppLog.i("Download", "实测 ${t.name}：${"%.1f".format(rate / 1048576)} MB/s，$before 线程" +
                                    if (after != before) "，加到 $after" else "")
                                windowBytes = now; windowTime = ms; windowSaturated = true
                            }
                        }
                    }
                }
            }.awaitAll()
        } } finally { BlockCache.busy -= src.key }
        if (!entry.complete) throw IOException("缓存不完整")
        entry.file
    }

    fun formatEta(sec: Long): String = when {
        sec >= 3600 -> "%d小时%02d分".format(sec / 3600, sec % 3600 / 60)
        sec >= 60 -> "%d分%02d秒".format(sec / 60, sec % 60)
        else -> "${sec}秒"
    }

    private fun fetch(r: Resolved, from: Long, to: Long): ByteArray {
        val req = Request.Builder().url(r.url).apply { r.headers.forEach { (k, v) -> header(k, v) } }.header("Range", "bytes=$from-$to").build()
        Http.client.newCall(req).execute().use { resp ->
            if (Tuning.isThrottle(resp.code)) throw ThrottledException(resp.code)
            if (resp.code != 206 && !(resp.code == 200 && from == 0L)) throw IOException("HTTP ${resp.code}")
            val bytes = resp.body.bytes()
            if (bytes.size.toLong() < to - from + 1) throw IOException("数据不完整 ${bytes.size}")
            return if (bytes.size.toLong() == to - from + 1) bytes else bytes.copyOf((to - from + 1).toInt())
        }
    }

    fun outputFile(name: String, ext: String): File {
        outputDir.mkdirs()
        val base = name.substringBeforeLast('.', name).replace(Regex("""[\\/:*?"<>|\n\r\t]"""), "_").take(150).ifBlank { "video" }
        var f = File(outputDir, "$base.$ext"); var i = 1
        while (f.exists()) f = File(outputDir, "$base (${i++}).$ext")
        return f
    }

    /** Remux to MKV; if FFmpeg cannot handle the input, the original file is moved over unchanged. */
    private suspend fun remuxToDownloads(t: DownloadTask, input: String): File = withContext(Dispatchers.IO) {
        val out = outputFile(t.name, "mkv")
        val remuxer = Remuxer()
        val err = try {
            val job = coroutineContext[Job]
            val watcher = scope.launch { while (isActive) { if (job?.isActive == false) { remuxer.cancel(); break }; kotlinx.coroutines.delay(300) } }
            remuxer.remux(input, out.path) { pos, dur ->
                if (dur > 0) set(t.id) { it.copy(progress = pos.toFloat() / dur, message = "转封装 MKV ${pos * 100 / dur}%") }
            }.also { watcher.cancel() }
        } finally { remuxer.release() }
        ensureActive()
        if (err == null) return@withContext out
        out.delete()
        AppLog.w("Download", "转封装失败（$err），保留原格式")
        val ext = t.name.substringAfterLast('.', "").lowercase().takeIf { it.length in 2..4 } ?: if (input.endsWith(".m3u8")) "ts" else "mp4"
        val raw = outputFile(t.name, ext)
        val src = File(input)
        if (input.endsWith(".m3u8")) {
            raw.outputStream().use { o -> src.parentFile!!.listFiles { f -> f.name.startsWith("seg_") }!!.sortedBy { it.name }.forEach { s -> s.inputStream().use { it.copyTo(o) } } }
        } else if (!src.renameTo(raw)) src.copyTo(raw, overwrite = true)
        raw
    }
}
