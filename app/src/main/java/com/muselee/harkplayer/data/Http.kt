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
 * The phone's own DNS sometimes gives a wrong address for *.workers.dev (the subscription host; seen in the user's
 * log 12-19, the app goes out directly, not through the VPN). For those hosts ask a public DNS over HTTPS first
 * (AliDNS, then Cloudflare, both by IP so no lookup is needed to reach them); anything else, or when both fail,
 * uses the phone's DNS as before.
 */
object SafeDns : okhttp3.Dns {
    private val plain = OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).build()
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<java.net.InetAddress>>>()
    private val servers = listOf(
        "https://223.5.5.5/resolve?type=1&name=",
        "https://1.1.1.1/dns-query?type=A&name=",
    )

    fun wantsDoh(host: String) = host.endsWith(".workers.dev") || host.endsWith(".pages.dev")

    override fun lookup(hostname: String): List<java.net.InetAddress> {
        if (!wantsDoh(hostname)) return okhttp3.Dns.SYSTEM.lookup(hostname)
        cache[hostname]?.let { (until, ips) -> if (System.currentTimeMillis() < until) return ips }
        for (s in servers) {
            val ips = runCatching { query(s + hostname) }.getOrNull().orEmpty()
            if (ips.isNotEmpty()) { cache[hostname] = System.currentTimeMillis() + 10 * 60_000L to ips; return ips }
        }
        return okhttp3.Dns.SYSTEM.lookup(hostname)
    }

    private fun query(url: String): List<java.net.InetAddress> {
        val req = Request.Builder().url(url).header("Accept", "application/dns-json").build()
        val body = plain.newCall(req).execute().use { if (it.isSuccessful) it.body.string() else return emptyList() }
        return parseAnswers(body).map { java.net.InetAddress.getByName(it) }
    }

    /** IPv4 "data" of every type-1 answer in a DNS JSON reply (AliDNS / Cloudflare share the format). */
    fun parseAnswers(json: String): List<String> = Regex("\\{[^{}]*\"type\"\\s*:\\s*1(?![0-9])[^{}]*\\}").findAll(json).mapNotNull { m ->
        Regex("\"data\"\\s*:\\s*\"([0-9.]+)\"").find(m.value)?.groupValues?.get(1)
    }.toList()
}

