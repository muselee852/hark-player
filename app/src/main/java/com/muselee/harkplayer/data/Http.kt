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
