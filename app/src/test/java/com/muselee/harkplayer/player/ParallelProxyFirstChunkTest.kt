package com.muselee.harkplayer.player

import com.muselee.harkplayer.download.Tuning
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The proxy against a fake upstream whose bandwidth is shared by all its connections (like a phone's own line):
 * the first bytes of a new read must not wait while the later, bigger chunks share the line with the first one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParallelProxyFirstChunkTest {
    private val mb = 1L shl 20
    private val size = 64 * mb
    private val upstream = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val line = Any()
    private var nextFreeNs = 0L

    private fun byteAt(i: Long): Byte = ((i * 31) xor (i ushr 9)).toByte()

    /** All connections together get [RATE] bytes/s. */
    private fun pace(n: Int) {
        val waitNs = synchronized(line) {
            val now = System.nanoTime()
            val t = maxOf(now, nextFreeNs)
            nextFreeNs = t + n * 1_000_000_000L / RATE
            t - now
        }
        if (waitNs > 0) Thread.sleep(waitNs / 1_000_000, (waitNs % 1_000_000).toInt())
    }

    init {
        thread(isDaemon = true) {
            while (!upstream.isClosed) {
                val s = runCatching { upstream.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        val input = s.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                        input.readLine()
                        var range: String? = null
                        while (true) {
                            val l = input.readLine() ?: break
                            if (l.isEmpty()) break
                            if (l.startsWith("Range:", true)) range = l.substringAfter(':').trim()
                        }
                        val (a, b) = ParallelProxy.parseRange(range, size)!!
                        val out = BufferedOutputStream(s.getOutputStream())
                        out.write(("HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp4\r\nContent-Length: ${b - a + 1}\r\n" +
                            "Content-Range: bytes $a-$b/$size\r\nConnection: close\r\n\r\n").toByteArray())
                        var pos = a
                        while (pos <= b) {
                            val n = minOf(16 * 1024L, b - pos + 1).toInt()
                            pace(n)
                            out.write(ByteArray(n) { byteAt(pos + it) })
                            out.flush()
                            pos += n
                        }
                    }
                    runCatching { s.close() }
                }
            }
        }
    }

    @After fun tearDown() { upstream.close() }

    private val client = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()

    @Test
    fun firstBytesGetTheWholeLine() {
        val proxy = ParallelProxy(client)
        // 8 connections × 4 MB: started together, each would get 1/8 of the line and the first 1 MB would take ~4 s.
        val local = proxy.register("http://127.0.0.1:${upstream.localPort}/v.mkv", emptyMap(), tuning = Tuning(8, 4 * mb, 8))
        val t0 = System.nanoTime()
        client.newCall(Request.Builder().url(local).header("Range", "bytes=0-").build()).execute().use { r ->
            val got = ByteArray(4096).also { r.body.source().readFully(it) }
            val ms = (System.nanoTime() - t0) / 1_000_000
            assertArrayEquals(ByteArray(4096) { byteAt(it.toLong()) }, got)
            // Alone on the line the first 1 MB takes ~0.5 s.
            assertTrue("first bytes took $ms ms", ms < 2000)
        }
        proxy.close()
    }

    @Test
    fun laterChunksStillArriveInOrder() {
        val proxy = ParallelProxy(client)
        val local = proxy.register("http://127.0.0.1:${upstream.localPort}/v.mkv", emptyMap(), tuning = Tuning(4, 2 * mb, 4))
        val from = 3 * mb + 77
        client.newCall(Request.Builder().url(local).header("Range", "bytes=$from-${from + 6 * mb}").build()).execute().use { r ->
            val got = r.body.bytes()
            assertArrayEquals(ByteArray((6 * mb + 1).toInt()) { byteAt(from + it) }, got)
        }
        proxy.close()
    }

    companion object { private const val RATE = 2L shl 20 }
}
