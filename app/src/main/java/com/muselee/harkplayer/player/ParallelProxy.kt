package com.muselee.harkplayer.player

import com.muselee.harkplayer.download.BlockCache
import com.muselee.harkplayer.download.BurstPolicy
import com.muselee.harkplayer.download.ConcurrencyTuner
import com.muselee.harkplayer.download.DownloadCenter
import com.muselee.harkplayer.download.MediaSource
import com.muselee.harkplayer.download.ThrottledException
import com.muselee.harkplayer.download.Tuning
import com.muselee.harkplayer.log.AppLog
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.FutureTask
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Local multi-connection accelerator for single-connection-throttled links (Quark, PikPak).
 * The player reads http://127.0.0.1:port/s/<id>; each request is served by downloading the requested byte range
 * with parallel Range requests and writing them back in order. After every open/seek the first 1 MB chunk is
 * fetched alone (full bandwidth, first picture sooner), then the next chunks ramp up (2, 4 MB) in parallel.
 *
 * Per stream ([Tuning]): one connection budget shared by playback reads and read-ahead, adapted by
 * [ConcurrencyTuner] (raised while it helps, lowered on 403/429). With a cache source, a read-ahead
 * worker keeps filling the 12 GB BlockCache up to [aheadBytes] past the playback position.
 */
class ParallelProxy(
    private val client: OkHttpClient,
    private val threads: Int = 16,
    private val chunkSize: Long = 8L shl 20,
) {
    private val pikPakClient: OkHttpClient by lazy { pikPakClientOf(client) }

    private inner class Upstream(@Volatile var url: String, @Volatile var headers: Map<String, String>, val source: MediaSource?,
                                 val name: String, val tuning: Tuning, val aheadBytes: Long) {
        @Volatile var size: Long = -1
        val isPikPak: Boolean get() = Tuning.isPikPak(url)
        @Volatile var contentType: String = "application/octet-stream"
        @Volatile var entry: BlockCache.Entry? = null
        @Volatile var closed = false
        /** Last byte position the player asked for / was sent. */
        @Volatile var readPos = 0L
        val tuner = ConcurrencyTuner(tuning.threads, 2, tuning.maxThreads)
        val burst = BurstPolicy(tuning.burst, tuning.maxThreads)
        /** Connections in use now: the burst count after open / seek, else the tuner's. */
        val limit: Int get() = if (burst.active) burst.limit else tuner.limit
        /** Most connections this stream can ever use. */
        val poolSize: Int get() = maxOf(tuning.maxThreads, tuning.burst)
        /** Connection budget: poolSize permits, (poolSize - limit) of them parked. */
        val gate = Semaphore(maxOf(tuning.maxThreads, tuning.burst), true)
        private var parked = 0
        private var owedPark = 0
        val busy = AtomicInteger(0)
        val netBytes = AtomicLong(0)
        @Volatile var prefetching = false
        /** Playback chunks requested and not finished yet; read-ahead only uses connections playback leaves free. */
        val playInFlight = AtomicInteger(0)
        /** Bumped by every new player read (open / seek): older reads of this stream stop and free their connections. */
        val generation = AtomicInteger(0)
        /** Read-ahead chunks in flight by start offset; cancelled on a seek so playback gets the connections. */
        val aheadJobs = ConcurrentHashMap<Long, Future<*>>()
        /**
         * Network requests in flight. Cancelling a Future does not stop a socket read that is already running, so
         * after a seek the old requests kept every connection busy until they finished (user 12-19: after dragging
         * 国宝 to 47:45 it spun for 1.5 min); they are cancelled here instead.
         */
        val calls: MutableSet<okhttp3.Call> = ConcurrentHashMap.newKeySet()
        /** Chunk size, at most 4 MB: at 16 connections × ~0.2 MB/s a 16 MB chunk took ~80 s, and the player waited for it. */
        val chunk: Long get() = minOf(tuning.chunk, MAX_CHUNK)

        init { setLimit(limit) }

        @Synchronized fun setLimit(target: Int) {
            val wantParked = poolSize - target
            while (parked + owedPark < wantParked) { if (gate.tryAcquire()) parked++ else owedPark++ }
            while (parked + owedPark > wantParked) { if (owedPark > 0) owedPark-- else { parked--; gate.release() } }
        }

        fun acquire() { gate.acquire(); busy.incrementAndGet() }
        @Synchronized fun release() {
            busy.decrementAndGet()
            if (owedPark > 0) { owedPark--; parked++ } else gate.release()
        }
    }

    private val streams = ConcurrentHashMap<String, Upstream>()
    private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    val port: Int get() = server.localPort

    init {
        thread(isDaemon = true, name = "proxy-accept") {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true, name = "proxy-conn") { runCatching { serve(socket) }; runCatching { socket.close() } }
            }
        }
        thread(isDaemon = true, name = "proxy-tuner") { tunerLoop() }
    }

    /**
     * With a [source], fetched data also goes into the 12 GB playback cache (and is read back from it), and
     * [aheadBytes] > 0 keeps downloading ahead of playback. [knownSize]: skip the size probe (fully cached files
     * can then play with an empty [url]).
     */
    fun register(url: String, headers: Map<String, String>, source: MediaSource? = null, name: String = "",
                 tuning: Tuning = Tuning(threads, chunkSize), aheadBytes: Long = 0, knownSize: Long = -1,
                 contentType: String? = null): String {
        val tuning = Tuning.forUrl(url, tuning)
        val id = UUID.randomUUID().toString().replace("-", "")
        streams[id] = Upstream(url, headers, source, name, tuning, aheadBytes).also { u ->
            u.size = knownSize
            contentType?.let { u.contentType = it }
        }
        AppLog.i("Proxy", "$name：起始 ${tuning.threads} 线程（最多 ${tuning.maxThreads}）× ${minOf(tuning.chunk, MAX_CHUNK) shr 20}MB，预读 ${aheadBytes shr 20}MB")
        return "http://127.0.0.1:$port/s/$id"
    }

    /** Stops read-ahead and forgets the streams behind these local urls (player closed). */
    fun release(urls: Collection<String>) {
        urls.mapNotNull { it.substringAfter("/s/", "").takeIf(String::isNotEmpty) }.forEach { id ->
            streams.remove(id)?.let { u -> u.closed = true; u.aheadJobs.values.forEach { it.cancel(true) }; u.calls.forEach { it.cancel() } }
        }
    }

    /**
     * Downloads the first chunk of a registered stream into the playback cache before any player asks for it
     * (the next episode, made ready ahead). Starts no read-ahead, so the episode playing now keeps the line.
     */
    fun warm(localUrl: String) {
        val up = streams[localUrl.substringAfter("/s/", "")] ?: return
        if (up.size < 0) probe(up)
        if (up.entry == null && up.source != null) up.entry = runCatching { BlockCache.entry(up.source, up.name, up.size) }.getOrNull()
        if (up.entry == null || up.size <= 0) return
        val (a, b) = planChunks(0, up.size - 1, up.tuning.chunk).first()
        fetch(up, a, b)
    }

    /** Cache keys of streams currently being played; never evicted. */
    private fun activeKeys(): Set<String> = streams.values.mapNotNull { it.source?.key }.toSet()

    fun close() = runCatching { server.close() }

    private fun serve(socket: Socket) {
        socket.soTimeout = 60_000
        val input = socket.getInputStream()
        val requestLine = readLine(input) ?: return
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: return
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        val parts = requestLine.split(' ')
        val method = parts.getOrNull(0) ?: return
        val id = parts.getOrNull(1)?.substringAfter("/s/")?.substringBefore('?')
        val out = BufferedOutputStream(socket.getOutputStream(), 256 * 1024)
        val up = id?.let { streams[it] } ?: run { out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray()); out.flush(); return }

        if (up.size < 0) runCatching { probe(up); PlayTiming.mark("代理取得文件大小") }.onFailure { AppLog.e("Proxy", "获取文件信息失败：${up.name}", it); throw it }
        if (up.entry == null && up.source != null) up.entry = runCatching { BlockCache.entry(up.source, up.name, up.size) }
            .onFailure { AppLog.w("Proxy", "缓存不可用", it) }.getOrNull()
        val size = up.size
        val (start, endIncl) = parseRange(headers["range"], size) ?: run {
            out.write("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */$size\r\nContent-Length: 0\r\n\r\n".toByteArray())
            out.flush(); return
        }
        val partial = headers["range"] != null
        val head = buildString {
            append(if (partial) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            append("Content-Type: ${up.contentType}\r\nAccept-Ranges: bytes\r\n")
            append("Content-Length: ${endIncl - start + 1}\r\n")
            if (partial) append("Content-Range: bytes $start-$endIncl/$size\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(head.toByteArray())
        out.flush()
        if (method == "HEAD") return
        // A player reads one stream over one connection at a time, so a new read is a seek: the previous read's
        // chunks and the read-ahead around the old position would otherwise keep every connection busy for
        // tens of seconds (up to limit × chunk MB) before the new position gets a single byte.
        val gen = up.generation.incrementAndGet()
        up.aheadJobs.values.forEach { it.cancel(true) }
        up.calls.forEach { it.cancel() }
        up.readPos = start
        up.burst.start()
        if (up.burst.active) { up.setLimit(up.limit); AppLog.i("Proxy", "${up.name} @${start shr 20}MB：${up.limit} 线程冲缓存") }
        pump(up, start, endIncl, out, gen)
    }

    private fun probe(up: Upstream) {
        (if (up.isPikPak) pikPakClient else client).newCall(request(up, 0, 0)).execute().use { r ->
            if (r.code >= 400) throw IOException("HTTP ${r.code}")
            up.size = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                ?: r.body.contentLength().takeIf { r.code == 200 } ?: throw IOException("unknown size")
            r.header("Content-Type")?.let { up.contentType = it }
        }
    }

    private fun request(up: Upstream, from: Long, to: Long) = Request.Builder().url(up.url)
        .apply { up.headers.forEach { (k, v) -> header(k, v) } }
        .header("Range", "bytes=$from-$to").build()

    private fun fetch(up: Upstream, from: Long, to: Long): ByteArray {
        val entry = up.entry
        if (entry != null && entry.has(from, to)) return entry.read(from, to)
        val data = fetchNet(up, from, to)
        if (entry != null) runCatching {
            BlockCache.makeRoom(data.size.toLong(), activeKeys())
            entry.write(from, data)
        }.onFailure { AppLog.w("Proxy", "写缓存失败", it) }
        return data
    }

    /**
     * 0.8.42 PikPak only: its server cuts each response after ~50-900 KB (0.8.41 log, HTTP/1.1, correct 206 headers).
     * Restarting the whole chunk from zero never finished it; keep what arrived and ask only for the rest.
     * Three breaks in a row with no new bytes still give up, as before.
     */
    private fun fetchNetResuming(up: Upstream, from: Long, to: Long): ByteArray {
        val need = (to - from + 1).toInt()
        val bytes = ByteArray(need)
        var n = 0
        var fails = 0
        var last: Exception? = null
        while (fails < 3) {
            val before = n
            up.acquire()
            val call = (if (up.isPikPak) pikPakClient else client).newCall(request(up, from + n, to))
            up.calls += call
            try {
                call.execute().use { r ->
                    if (Tuning.isThrottle(r.code)) throw ThrottledException(r.code)
                    if (r.code != 206 && !(r.code == 200 && n == 0)) throw IOException("HTTP ${r.code}")
                    r.body.byteStream().use { input ->
                        while (n < need) {
                            val k = input.read(bytes, n, minOf(64 * 1024, need - n))
                            if (k < 0) break
                            n += k
                            up.netBytes.addAndGet(k.toLong())
                        }
                        if (n == need && input.read() >= 0) throw IOException("long read")
                    }
                    if (n != need) throw IOException("short read $n")
                    return bytes
                }
            } catch (e: Exception) {
                last = e
                if (e is InterruptedException || Thread.currentThread().isInterrupted || call.isCanceled()) throw e
                if (n > before) {
                    fails = 0
                    AppLog.i("Proxy", "${up.name} 区段 $from 断了，已下 ${n shr 10}/${need shr 10}KB，接着下：${e.message}")
                } else {
                    fails++
                    AppLog.w("Proxy", "${up.name} 区段 $from 第 $fails 次失败（没下到新数据）：${e.message}")
                }
                if (e is ThrottledException) {
                    up.setLimit(up.tuner.onThrottle())
                    AppLog.w("Proxy", "${up.name} 被限流，降到 ${up.tuner.limit} 线程")
                }
            } finally {
                up.calls -= call
                up.release()
            }
            if (n == before) Thread.sleep(if (last is ThrottledException) 1500L * fails else 300L * fails)
        }
        throw last ?: IOException("fetch failed")
    }

    private fun fetchNet(up: Upstream, from: Long, to: Long): ByteArray {
        if (up.url.isEmpty()) throw IOException("没有网络地址（只播缓存）")
        if (up.isPikPak || resumeAllForTests) return fetchNetResuming(up, from, to)
        var last: Exception? = null
        repeat(3) { attempt ->
            up.acquire()
            val call = (if (up.isPikPak) pikPakClient else client).newCall(request(up, from, to))
            up.calls += call
            try {
                call.execute().use { r ->
                    if (Tuning.isThrottle(r.code)) throw ThrottledException(r.code)
                    if (r.code != 206 && r.code != 200) throw IOException("HTTP ${r.code}")
                    // Count bytes as they arrive: counting only whole 16 MB chunks made 5-second speed readings jump
                    // between 0 and 3.2 / 6.4 MB/s, and the tuner stopped adding connections on that noise.
                    val need = (to - from + 1).toInt()
                    val bytes = ByteArray(need)
                    var n = 0
                    try {
                        r.body.byteStream().use { input ->
                            while (n < need) {
                                val k = input.read(bytes, n, minOf(64 * 1024, need - n))
                                if (k < 0) break
                                n += k
                                up.netBytes.addAndGet(k.toLong())
                            }
                            if (n == need && input.read() >= 0) throw IOException("long read")
                        }
                    } catch (e: IOException) {
                        // 0.8.40 logging only: what the server answered when a chunk breaks (PikPak "unexpected end of stream").
                        AppLog.w("Proxy", "${up.name} 断流详情 Range=$from-$to HTTP ${r.code} ${r.protocol} " +
                            "Content-Range=${r.header("Content-Range")} Content-Length=${r.header("Content-Length")} 已读=$n/$need")
                        throw e
                    }
                    if (n != need) throw IOException("short read $n")
                    return bytes
                }
            } catch (e: Exception) {
                last = e
                // Cancelled (seek / player closed): stop instead of retrying the request.
                if (e is InterruptedException || Thread.currentThread().isInterrupted || call.isCanceled()) throw e
                AppLog.w("Proxy", "${up.name} 区段 $from 第 ${attempt + 1} 次失败：${e.message}")
                if (e is ThrottledException) {
                    if (up.burst.stop()) AppLog.w("Proxy", "${up.name} 冲缓存时被限流，回到 ${up.tuning.maxThreads} 线程")
                    up.setLimit(up.tuner.onThrottle())
                    AppLog.w("Proxy", "${up.name} 被限流，降到 ${up.tuner.limit} 线程")
                }
            } finally {
                up.calls -= call
                up.release()
            }
            Thread.sleep(if (last is ThrottledException) 1500L * (attempt + 1) else 300L * (attempt + 1))
        }
        throw last ?: IOException("fetch failed")
    }

    private fun pump(up: Upstream, start: Long, endIncl: Long, out: OutputStream, gen: Int) {
        val pool: ExecutorService = Executors.newFixedThreadPool(up.poolSize) { r -> Thread(r, "proxy-dl").apply { isDaemon = true } }
        val pending = ArrayDeque<Future<ByteArray>>()
        val plan = planChunks(start, endIncl, up.chunk).iterator()
        // done() also runs for a chunk cancelled before it started, so the count never leaks.
        fun refill(cap: Int) {
            while (pending.size < cap && plan.hasNext()) {
                val (a, b) = plan.next()
                up.playInFlight.incrementAndGet()
                val task = object : FutureTask<ByteArray>(Callable<ByteArray> { fetch(up, a, b) }) { override fun done() { up.playInFlight.decrementAndGet() } }
                pool.execute(task)
                pending += task
            }
        }
        val t0 = System.currentTimeMillis()
        try {
            // The first chunk alone: sharing the line with the later (bigger) chunks would delay the first bytes
            // the player needs by the whole parallel transfer.
            refill(1)
            var pos = start
            var first = true
            while (pending.isNotEmpty()) {
                val data = awaitChunk(pending.removeFirst(), up, gen)
                refill(up.limit)
                out.write(data)
                out.flush()
                pos += data.size
                up.readPos = pos
                if (first) {
                    first = false
                    val ms = System.currentTimeMillis() - t0
                    if (ms > 1000) AppLog.i("Proxy", "${up.name} @${start shr 20}MB 首块 ${data.size shr 10}KB 用时 $ms ms")
                    PlayTiming.mark("代理送出首块（${start shr 20}MB 处）")
                    // Read-ahead only after playback has its first bytes.
                    startPrefetch(up)
                }
            }
        } catch (_: Exception) {
            // Player closed the connection (seek / stop) or upstream failed; mpv reopens as needed.
        } finally {
            pending.forEach { it.cancel(true) }
            pool.shutdownNow()
        }
    }

    /** Waits for a chunk, giving up as soon as a newer read (seek) of this stream starts or the player closed it. */
    private fun awaitChunk(f: Future<ByteArray>, up: Upstream, gen: Int): ByteArray {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120)
        while (true) {
            try {
                return f.get(250, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                if (up.closed || up.generation.get() != gen) throw CancellationException("superseded")
                if (System.nanoTime() > deadline) throw e
            }
        }
    }

    /**
     * Read-ahead: fills missing cache blocks from just past the playback window up to [Upstream.aheadBytes]
     * ahead, using whatever connections playback leaves free. Paused while a download task fills the same cache.
     */
    private fun startPrefetch(up: Upstream) {
        if (up.aheadBytes <= 0 || up.source == null || up.url.isEmpty()) return
        synchronized(up) { if (up.prefetching) return; up.prefetching = true }
        thread(isDaemon = true, name = "proxy-ahead") {
            val pool = Executors.newFixedThreadPool(up.poolSize) { r -> Thread(r, "proxy-ahead-dl").apply { isDaemon = true } }
            val inflight = up.aheadJobs
            var lastLog = 0L
            try {
                while (!up.closed) {
                    val entry = up.entry
                    if (entry == null || entry.complete || DownloadCenter.isCaching(up.source.key)) { Thread.sleep(2000); continue }
                    val ahead = minOf(up.aheadBytes, BlockCache.limitBytes / 2)
                    val from = up.readPos + up.chunk * up.limit
                    val block = entry.firstMissing((from / BlockCache.BLOCK).toInt().coerceAtMost(entry.blockCount))
                    val chunkStart = block * BlockCache.BLOCK
                    if (block < 0 || chunkStart - up.readPos > ahead || inflight.size + up.playInFlight.get() >= up.limit ||
                        up.gate.availablePermits() == 0) {
                        Thread.sleep(300); continue
                    }
                    if (inflight.containsKey(chunkStart)) { Thread.sleep(200); continue }
                    var endBlock = block
                    val perChunk = (up.chunk / BlockCache.BLOCK).toInt()
                    while (endBlock + 1 < entry.blockCount && endBlock + 1 - block < perChunk && !entry.isCached(endBlock + 1) &&
                        !inflight.containsKey((endBlock + 1) * BlockCache.BLOCK)) endBlock++
                    val end = minOf((endBlock + 1) * BlockCache.BLOCK, up.size) - 1
                    // done() also runs when a seek cancels the job before it started, so the slot is always freed.
                    val job = object : FutureTask<Unit>(Callable<Unit> {
                        try { fetch(up, chunkStart, end) } catch (e: Exception) {
                            if (!Thread.currentThread().isInterrupted) AppLog.w("Proxy", "预读失败 ${up.name} @$chunkStart：${e.message}")
                        }
                        Unit
                    }) { override fun done() { inflight.remove(chunkStart, this) } }
                    inflight[chunkStart] = job
                    pool.execute(job)
                    val now = System.currentTimeMillis()
                    if (now - lastLog > 30_000) {
                        lastLog = now
                        AppLog.i("Proxy", "预读 ${up.name}：已缓存 ${(entry.cachedBytes * 100 / maxOf(1, up.size))}%，领先播放 ${(chunkStart - up.readPos) shr 20}MB")
                    }
                }
            } catch (_: InterruptedException) {
            } finally {
                pool.shutdownNow()
                up.prefetching = false
            }
        }
    }

    /** Every 5 s: measure each stream's network throughput, log it, and let the tuner raise connections. */
    private fun tunerLoop() {
        val last = HashMap<Upstream, Long>()
        var tick = 0
        while (!server.isClosed) {
            Thread.sleep(5000)
            tick++
            for (up in streams.values) {
                if (up.burst.active) {
                    val e = up.entry
                    val lead = if (e == null || up.size <= 0) -1L else {
                        val first = (up.readPos / BlockCache.BLOCK).toInt().coerceAtMost(e.blockCount)
                        val miss = e.firstMissing(first)
                        (if (miss < 0) up.size else miss * BlockCache.BLOCK) - up.readPos
                    }
                    if (up.burst.check(lead)) {
                        up.setLimit(up.tuner.limit)
                        AppLog.i("Proxy", "${up.name} 缓存领先 ${maxOf(0, lead) shr 20}MB，回到固定 ${up.tuner.limit} 线程")
                    }
                }
                val total = up.netBytes.get()
                val delta = total - (last[up] ?: total)
                last[up] = total
                if (delta <= 0) continue
                val rate = delta / 5.0
                val saturated = up.busy.get() >= up.limit
                val before = up.tuner.limit
                val after = up.tuner.onWindow(rate, saturated)
                if (after != before && !up.burst.active) {
                    up.setLimit(after)
                    AppLog.i("Proxy", "${up.name} 加到 $after 线程（上一窗口 ${"%.1f".format(rate / 1048576)} MB/s）")
                }
                if (tick % 6 == 0) AppLog.i("Proxy", "实测 ${up.name}：${"%.1f".format(rate / 1048576)} MB/s，${up.limit} 线程" +
                    "（播放占 ${up.playInFlight.get()}，预读占 ${up.aheadJobs.size}）")
            }
            last.keys.retainAll(streams.values.toSet())
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
            if (sb.length > 8192) return null
        }
    }

    companion object {
        private val RAMP = listOf(1L shl 20, 2L shl 20, 4L shl 20)
        const val MAX_CHUNK = 4L shl 20

        /**
         * Splits [start, endIncl] into chunks: a short ramp (1, 2, 4 MB) after every open/seek, then fixed [chunk] sizes.
         * Chunk ends fall on 1 MB cache block boundaries so every chunk fills whole cache blocks.
         */
        fun planChunks(start: Long, endIncl: Long, chunk: Long): Sequence<Pair<Long, Long>> = sequence {
            val block = BlockCache.BLOCK
            var pos = start
            var i = 0
            while (pos <= endIncl) {
                val len = RAMP.getOrNull(i)?.coerceAtMost(chunk) ?: chunk
                val aligned = ((pos + len) / block) * block - 1
                val end = minOf(if (aligned >= pos) aligned else pos + len - 1, endIncl)
                yield(pos to end)
                pos = end + 1
                i++
            }
        }

        /** Parses "bytes=a-b", "bytes=a-" or "bytes=-n"; no header means the whole file. Null if unsatisfiable. */
        fun parseRange(header: String?, size: Long): Pair<Long, Long>? {
            if (header == null) return 0L to size - 1
            val spec = header.substringAfter("bytes=", "").substringBefore(',').trim()
            val a = spec.substringBefore('-').trim()
            val b = spec.substringAfter('-', "").trim()
            val range = when {
                a.isEmpty() && b.isNotEmpty() -> { val n = b.toLong(); maxOf(0, size - n) to size - 1 }
                a.isNotEmpty() -> a.toLong() to (b.toLongOrNull()?.coerceAtMost(size - 1) ?: (size - 1))
                else -> return null
            }
            return if (range.first > range.second || range.first >= size) null else range
        }

        @Volatile private var instance: ParallelProxy? = null
        /**
         * PikPak chunks over HTTP/1.1 only, so 8 ranges really are 8 separate connections (user's old app Panda 1.7.26,
         * which plays the same PikPak links smoothly, does exactly this; with HTTP/2 they share one connection).
         */
        /** Tests only: use the resuming fetch for every link (test upstreams are not PikPak hosts). */
        @Volatile internal var resumeAllForTests = false

        fun pikPakClientOf(base: OkHttpClient): OkHttpClient = base.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build()

        fun get(client: OkHttpClient): ParallelProxy =
            instance ?: synchronized(this) { instance ?: ParallelProxy(client).also { instance = it } }

        /** Releases streams of a closed player without creating the proxy. */
        fun releaseIfRunning(urls: Collection<String>) { instance?.release(urls) }
    }
}
