package com.muselee.harkplayer.player

import com.muselee.harkplayer.download.Tuning
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
 * Upstream like PikPak in the 0.8.41 log: correct 206 headers for the whole range, then hangs up after ~100 KB.
 * Restarting each 4 MB chunk from zero can never finish it; resuming from the bytes already read must.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ParallelProxyResumeTest {
    private val mb = 1L shl 20
    private val size = 16 * mb
    private val cut = 100 * 1024L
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
                        val end = minOf(b, a + cut - 1)
                        out.write(ByteArray((end - a + 1).toInt()) { byteAt(a + it) })
                        out.flush()
                    }
                    runCatching { s.close() }
                }
            }
        }
    }

    @After fun tearDown() {
        ParallelProxy.resumeAllForTests = false
        upstream.close()
    }

    private val client = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()

    @Test
    fun brokenResponsesAreResumedNotRestarted() {
        ParallelProxy.resumeAllForTests = true
        val proxy = ParallelProxy(client)
        val local = proxy.register("http://127.0.0.1:${upstream.localPort}/v.mp4", emptyMap(), tuning = Tuning(8, 4 * mb, 8))
        val from = 1 * mb + 5
        client.newCall(Request.Builder().url(local).header("Range", "bytes=$from-${from + 5 * mb}").build()).execute().use { r ->
            val got = r.body.bytes()
            assertArrayEquals(ByteArray((5 * mb + 1).toInt()) { byteAt(from + it) }, got)
        }
        proxy.close()
    }
}
