package com.muselee.harkplayer.player

import com.muselee.harkplayer.download.Tuning
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A player opening a file reads the start, jumps to the index at the end, then comes back to the start
 * (user's 12-21 log). The start must be downloaded once, not again after the jump.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParallelProxyHeadKeepTest {
    private val mb = 1L shl 20
    private val size = 48 * mb
    private val upstream = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val fromZero = AtomicInteger(0)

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
                        if (a == 0L && b > 0L) fromZero.incrementAndGet() // not the 1-byte size check
                        val out = BufferedOutputStream(s.getOutputStream())
                        out.write(("HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp4\r\nContent-Length: ${b - a + 1}\r\n" +
                            "Content-Range: bytes $a-$b/$size\r\nConnection: close\r\n\r\n").toByteArray())
                        var pos = a
                        while (pos <= b) {
                            val n = minOf(16 * 1024L, b - pos + 1).toInt()
                            out.write(ByteArray(n) { byteAt(pos + it) })
                            out.flush()
                            pos += n
                            if (pos < 8 * mb) Thread.sleep(20) // ~800 KB/s: the 1 MB start chunk takes ~1.3 s
                        }
                    }
                    runCatching { s.close() }
                }
            }
        }
    }

    @After fun tearDown() { upstream.close() }

    private val client = OkHttpClient.Builder().readTimeout(20, TimeUnit.SECONDS).build()

    private fun read(local: String, from: Long, n: Int): ByteArray =
        client.newCall(Request.Builder().url(local).header("Range", "bytes=$from-").build()).execute().use { r ->
            ByteArray(n).also { r.body.source().readFully(it) }
        }

    @Test
    fun startIsNotDownloadedTwiceAfterJumpToEnd() {
        val proxy = ParallelProxy(client)
        val local = proxy.register("http://127.0.0.1:${upstream.localPort}/v.mp4", emptyMap(), tuning = Tuning(6, 2 * mb, 6))
        val first = client.newCall(Request.Builder().url(local).header("Range", "bytes=0-").build()).execute()
        Thread.sleep(300) // the start chunk is in flight
        first.close()
        val tail = size - 200_000
        assertArrayEquals(ByteArray(1024) { byteAt(tail + it) }, read(local, tail, 1024)) // the index at the end
        assertArrayEquals(ByteArray(4096) { byteAt(it.toLong()) }, read(local, 0, 4096)) // back to the start
        assertEquals("requests for the start of the file", 1, fromZero.get())
        proxy.close()
    }
}
