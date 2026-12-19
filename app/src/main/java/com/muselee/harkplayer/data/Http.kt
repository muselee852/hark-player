package com.muselee.harkplayer.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

object Http {
    const val USER_AGENT = "okhttp/3.12.13"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(SafeDns)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /** A timeout / dropped connection (flaky VPN, user 12-19) is tried twice more, after 1 s and 3 s. */
    suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
        var last: java.io.IOException? = null
        for (wait in longArrayOf(0, 1000, 3000)) {
            if (wait > 0) kotlinx.coroutines.delay(wait)
            try {
                return@withContext client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw SubscriptionException("请求失败：HTTP ${response.code}")
                    response.body.string()
                }
            } catch (e: SubscriptionException) { throw e } catch (e: java.io.IOException) { last = e }
        }
        throw last ?: java.io.IOException("timeout")
    }
}

/**
 * The phone's own DNS sometimes gives a false address: Facebook's 31.13.82.33 / 2a03:2880:… for *.workers.dev in the
 * user's 12-19 logs (subscription and plugin back end), so every request sat 15 s and timed out — still in v0.8.31,
 * whose AliDNS-first lookup did not help. Now:
 * - *.workers.dev / *.pages.dev, or any host whose system answer is one of those known false addresses, is looked up
 *   over HTTPS at several public resolvers at once (by IP, so no lookup is needed to reach them); the first answer
 *   with no false address wins.
 * - Every other host uses the phone's DNS exactly as before (Quark / PikPak are not touched).
 */
object SafeDns : okhttp3.Dns {
    private val plain = OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).build()
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<java.net.InetAddress>>>()
    private val pool = java.util.concurrent.Executors.newCachedThreadPool { r -> Thread(r, "doh").apply { isDaemon = true } }
    private val servers = listOf(
        "https://1.1.1.1/dns-query?type=A&name=",
        "https://1.0.0.1/dns-query?type=A&name=",
        "https://8.8.8.8/resolve?type=A&name=",
        "https://1.12.12.12/resolve?type=A&name=",
        "https://223.5.5.5/resolve?type=1&name=",
    )

    fun wantsDoh(host: String) = host.endsWith(".workers.dev") || host.endsWith(".pages.dev")

    /** Address blocks that false DNS answers point to (Facebook, Twitter, Dropbox). A real site never lives there. */
    private val poisonV4 = listOf("31.13.64.0/18", "157.240.0.0/16", "69.171.224.0/19", "66.220.144.0/20", "173.252.64.0/18",
        "69.63.176.0/20", "179.60.192.0/22", "185.60.216.0/22", "129.134.0.0/16", "104.244.40.0/21", "199.16.156.0/22",
        "199.59.148.0/22", "108.160.160.0/20", "162.125.0.0/16").map { c ->
        val (ip, bits) = c.split('/'); v4(ip) to bits.toInt()
    }

    private fun v4(ip: String) = ip.split('.').fold(0L) { acc, p -> (acc shl 8) or p.toLong() }

    fun isPoisoned(ip: String): Boolean {
        val lower = ip.lowercase()
        if (lower.startsWith("2a03:2880:")) return true // Facebook IPv6
        if (!Regex("""\d+\.\d+\.\d+\.\d+""").matches(ip)) return false
        val n = v4(ip)
        return poisonV4.any { (net, bits) -> (n shr (32 - bits)) == (net shr (32 - bits)) }
    }

    override fun lookup(hostname: String): List<java.net.InetAddress> {
        cache[hostname]?.let { (until, ips) -> if (System.currentTimeMillis() < until) return ips }
        val system = if (wantsDoh(hostname)) null else runCatching { okhttp3.Dns.SYSTEM.lookup(hostname) }
        if (system != null) {
            val ips = system.getOrNull()
            if (ips != null && ips.none { isPoisoned(it.hostAddress.orEmpty()) }) return ips
            if (ips == null) return system.getOrThrow()
            com.muselee.harkplayer.log.AppLog.w("DNS", "$hostname 系统解析给了假地址 ${ips.first().hostAddress}，改用 DNS over HTTPS")
        }
        val doh = viaDoh(hostname)
        if (doh != null) { cache[hostname] = System.currentTimeMillis() + 10 * 60_000L to doh; return doh }
        return okhttp3.Dns.SYSTEM.lookup(hostname)
    }

    /** All servers at once; the first non-empty, non-false answer within 5 s, else null. */
    private fun viaDoh(host: String): List<java.net.InetAddress>? {
        val done = java.util.concurrent.ExecutorCompletionService<Pair<String, List<String>>>(pool)
        val futures = servers.map { s -> done.submit { s to runCatching { query(s + host) }.getOrDefault(emptyList()) } }
        val until = System.currentTimeMillis() + 5_000
        try {
            repeat(servers.size) {
                val left = until - System.currentTimeMillis()
                if (left <= 0) return null
                val (server, ips) = done.poll(left, TimeUnit.MILLISECONDS)?.get() ?: return null
                val good = ips.filterNot(::isPoisoned)
                if (good.isNotEmpty()) {
                    com.muselee.harkplayer.log.AppLog.i("DNS", "$host → ${good.first()}（${server.substringAfter("//").substringBefore('/')}）")
                    return good.map { java.net.InetAddress.getByName(it) }
                }
            }
            return null
        } finally { futures.forEach { it.cancel(true) } }
    }

    private fun query(url: String): List<String> {
        val req = Request.Builder().url(url).header("Accept", "application/dns-json").build()
        val body = plain.newCall(req).execute().use { if (it.isSuccessful) it.body.string() else return emptyList() }
        return parseAnswers(body)
    }

    /** IPv4 "data" of every type-1 answer in a DNS JSON reply (AliDNS / Cloudflare share the format). */
    fun parseAnswers(json: String): List<String> = Regex("\\{[^{}]*\"type\"\\s*:\\s*1(?![0-9])[^{}]*\\}").findAll(json).mapNotNull { m ->
        Regex("\"data\"\\s*:\\s*\"([0-9.]+)\"").find(m.value)?.groupValues?.get(1)
    }.toList()
}

