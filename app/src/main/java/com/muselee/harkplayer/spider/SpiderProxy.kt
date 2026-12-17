package com.muselee.harkplayer.spider

import java.io.BufferedOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * The TVBox local proxy at http://127.0.0.1:9978/proxy (next free port up to 9999): spiders hand out
 * `proxy://do=…` / `…/proxy?do=js…` urls and jars probe `?do=ck` for "ok". Every other request is answered by
 * [handler] (the spider's proxy()). Request headers are passed along with the query parameters.
 */
object SpiderProxy {
    @Volatile var handler: (Map<String, String>) -> ProxyResponse? = { null }
    @Volatile var log: (String) -> Unit = {}
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "spider-proxy").apply { isDaemon = true } }

    fun port(): Int = ensure().localPort
    fun base(): String = "http://127.0.0.1:${port()}/proxy"

    @Synchronized private fun ensure(): ServerSocket {
        server?.takeIf { !it.isClosed }?.let { return it }
        val lo = InetAddress.getByName("127.0.0.1")
        val s = (9978..9999).firstNotNullOfOrNull { runCatching { ServerSocket(it, 32, lo) }.getOrNull() } ?: ServerSocket(0, 32, lo)
        server = s
        pool.execute {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                pool.execute { runCatching { serve(c) }.onFailure { log("代理请求失败：${it.message}") }; runCatching { c.close() } }
            }
        }
        log("本地代理已启动：127.0.0.1:${s.localPort}")
        return s
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = 60_000
        val input = socket.getInputStream()
        val parts = readLine(input)?.split(' ') ?: return
        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: return
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        val method = parts.getOrNull(0).orEmpty()
        val target = parts.getOrNull(1).orEmpty()
        val out = BufferedOutputStream(socket.getOutputStream(), 64 shl 10)
        if (!target.startsWith("/proxy")) { out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); out.flush(); return }
        val params = query(target.substringAfter('?', ""))
        headers.forEach { (k, v) -> params.putIfAbsent(k, v) }
        val r = if (params["do"] == "ck") ProxyResponse(200, "text/plain", "ok".byteInputStream())
        else runCatching { handler(params) }.onFailure { log("spider proxy 出错：${it.message}") }.getOrNull()
            ?: ProxyResponse(404, "text/plain", ByteArray(0).inputStream())
        r.body.use { body ->
            val head = StringBuilder("HTTP/1.1 ${r.code} ${if (r.code in 200..399) "OK" else "Error"}\r\nContent-Type: ${r.mime}\r\n")
            r.headers.forEach { (k, v) -> if (!k.equals("Content-Type", true) && !k.equals("Connection", true)) head.append("$k: $v\r\n") }
            head.append("Connection: close\r\n\r\n")
            out.write(head.toString().toByteArray())
            if (method != "HEAD") body.copyTo(out, 64 shl 10)
            out.flush()
        }
    }

    internal fun query(q: String): LinkedHashMap<String, String> {
        val m = LinkedHashMap<String, String>()
        q.split('&').filter { it.isNotEmpty() }.forEach { p ->
            val k = p.substringBefore('='); val v = p.substringAfter('=', "")
            m[dec(k)] = dec(v)
        }
        return m
    }

    private fun dec(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    private fun readLine(s: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = s.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
            if (sb.length > 16384) return null
        }
    }
}
