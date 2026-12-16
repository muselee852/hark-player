package com.muselee.harkplayer.player

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Local multi-connection accelerator for single-connection-throttled links (e.g. Quark guest links).
 * The player reads http://127.0.0.1:port/s/<id>; each request is served by downloading the requested byte range
 * with [threads] parallel Range requests of [chunkSize] bytes and writing them back in order.
 * After every open/seek the first chunks ramp up (512K, 1M, 2M, 4M) so playback starts fast.
 */
class ParallelProxy(
    private val client: OkHttpClient,
    private val threads: Int = 16,
    private val chunkSize: Long = 8L shl 20,
) {
    private class Upstream(val url: String, val headers: Map<String, String>) {
        @Volatile var size: Long = -1
        @Volatile var contentType: String = "application/octet-stream"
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
    }

    fun register(url: String, headers: Map<String, String>): String {
        val id = UUID.randomUUID().toString().replace("-", "")
        streams[id] = Upstream(url, headers)
        return "http://127.0.0.1:$port/s/$id"
    }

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

        if (up.size < 0) probe(up)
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
        pump(up, start, endIncl, out)
    }

    private fun probe(up: Upstream) {
        client.newCall(request(up, 0, 0)).execute().use { r ->
            up.size = r.header("Content-Range")?.substringAfter('/')?.toLongOrNull()
                ?: r.body.contentLength().takeIf { r.code == 200 } ?: throw IOException("unknown size")
            r.header("Content-Type")?.let { up.contentType = it }
        }
    }

    private fun request(up: Upstream, from: Long, to: Long) = Request.Builder().url(up.url)
        .apply { up.headers.forEach { (k, v) -> header(k, v) } }
        .header("Range", "bytes=$from-$to").build()

    private fun fetch(up: Upstream, from: Long, to: Long): ByteArray {
        var last: Exception? = null
        repeat(3) { attempt ->
            try {
                client.newCall(request(up, from, to)).execute().use { r ->
                    if (r.code != 206 && r.code != 200) throw IOException("HTTP ${r.code}")
                    val bytes = r.body.bytes()
                    if (bytes.size.toLong() != to - from + 1) throw IOException("short read ${bytes.size}")
                    return bytes
                }
            } catch (e: Exception) {
                last = e
                Thread.sleep(300L * (attempt + 1))
            }
        }
        throw last ?: IOException("fetch failed")
    }

    private fun pump(up: Upstream, start: Long, endIncl: Long, out: OutputStream) {
        val pool: ExecutorService = Executors.newFixedThreadPool(threads) { r -> Thread(r, "proxy-dl").apply { isDaemon = true } }
        val pending = ArrayDeque<Future<ByteArray>>()
        val plan = planChunks(start, endIncl, chunkSize).iterator()
        try {
            while (pending.size < threads && plan.hasNext()) { val (a, b) = plan.next(); pending += pool.submit<ByteArray> { fetch(up, a, b) } }
            while (pending.isNotEmpty()) {
                val data = pending.removeFirst().get(120, TimeUnit.SECONDS)
                if (plan.hasNext()) { val (a, b) = plan.next(); pending += pool.submit<ByteArray> { fetch(up, a, b) } }
                out.write(data)
                out.flush()
            }
        } catch (_: Exception) {
            // Player closed the connection (seek / stop) or upstream failed; mpv reopens as needed.
        } finally {
            pending.forEach { it.cancel(true) }
            pool.shutdownNow()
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
        private val RAMP = listOf(512L shl 10, 1L shl 20, 2L shl 20, 4L shl 20)

        /** Splits [start, endIncl] into chunks: a short ramp, then fixed [chunk] sizes. */
        fun planChunks(start: Long, endIncl: Long, chunk: Long): Sequence<Pair<Long, Long>> = sequence {
            var pos = start
            var i = 0
            while (pos <= endIncl) {
                val len = RAMP.getOrNull(i)?.coerceAtMost(chunk) ?: chunk
                val end = minOf(pos + len - 1, endIncl)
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
        fun get(client: OkHttpClient): ParallelProxy =
            instance ?: synchronized(this) { instance ?: ParallelProxy(client).also { instance = it } }
    }
}
