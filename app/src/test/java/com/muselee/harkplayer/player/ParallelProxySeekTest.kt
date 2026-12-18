package com.muselee.harkplayer.player

import com.muselee.harkplayer.download.Tuning
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
 * The proxy against a fake upstream: bytes before [SLOW_BELOW] trickle in (a slow area), later bytes come fast.
 * A seek must start loading at the new offset right away instead of waiting for the old position's chunks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParallelProxySeekTest {
    private val mb = 1L shl 20
    private val size = 48 * mb
    private val upstream = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

    private fun byteAt(i: Long): Byte = ((i * 31) xor (i ushr 9)).toByte()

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
                            out.write(ByteArray(n) { byteAt(pos + it) })
                            out.flush()
                            pos += n
                            if (pos < SLOW_BELOW) Thread.sleep(50) // ~320 KB/s: a 1 MB chunk takes ~3 s
                        }
                    }
                    runCatching { s.close() }
                }
            }
        }
    }

    @After fun tearDown() { upstream.close() }

    private val client = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()

    @Test
    fun rangeStartsAtRequestedOffset() {
        val proxy = ParallelProxy(client)
        val local = proxy.register("http://127.0.0.1:${upstream.localPort}/v.mp4", emptyMap(), tuning = Tuning(2, mb, 2))
        val from = 40 * mb + 123
        client.newCall(Request.Builder().url(local).header("Range", "bytes=$from-").build()).execute().use { r ->
            assertEquals(206, r.code)
            assertEquals("bytes $from-${size - 1}/$size", r.header("Content-Range"))
            val got = ByteArray(4096).also { r.body.source().readFully(it) }
            assertArrayEquals(ByteArray(4096) { byteAt(from + it) }, got)
        }
        proxy.close()
    }

    @Test
    fun seekDoesNotWaitForOldPositionChunks() {
        val proxy = ParallelProxy(client)
        // Two connections: the read at 0 takes both, each stuck on a slow chunk for seconds.
        val local = proxy.register("http://127.0.0.1:${upstream.localPort}/v.mp4", emptyMap(), tuning = Tuning(2, mb, 2))
        val first = client.newCall(Request.Builder().url(local).header("Range", "bytes=0-").build()).execute()
        assertEquals(206, first.code)
        Thread.sleep(300) // its chunks are now in flight
        first.close() // player seeks: drops the old connection, opens a new one
        val from = 40 * mb
        val t0 = System.nanoTime()
        client.newCall(Request.Builder().url(local).header("Range", "bytes=$from-").build()).execute().use { r ->
            val got = ByteArray(1024).also { r.body.source().readFully(it) }
            val ms = (System.nanoTime() - t0) / 1_000_000
            assertArrayEquals(ByteArray(1024) { byteAt(from + it) }, got)
            // Old chunks (1 MB + 2 MB at ~320 KB/s) would hold both connections for 3 s+; the new range is fast.
            assertTrue("first byte after seek took $ms ms", ms < 2000)
        }
        proxy.close()
    }

    companion object { private const val SLOW_BELOW = 8L shl 20 }
}
