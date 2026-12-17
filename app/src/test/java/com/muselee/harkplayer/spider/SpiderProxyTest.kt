package com.muselee.harkplayer.spider

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Test

class SpiderProxyTest {
    @Test
    fun queryIsDecoded() {
        assertEquals(mapOf("do" to "js", "url" to "https://a/b?c=1"), SpiderProxy.query("do=js&url=https%3A%2F%2Fa%2Fb%3Fc%3D1"))
    }

    @Test
    fun answersCheckAndForwardsOtherRequestsWithHeaders() {
        var seen: Map<String, String> = emptyMap()
        SpiderProxy.handler = { p -> seen = p; ProxyResponse(200, "application/vnd.apple.mpegurl", "#EXTM3U".byteInputStream(), mapOf("X-A" to "1")) }
        val client = OkHttpClient()
        client.newCall(Request.Builder().url(SpiderProxy.base() + "?do=ck").build()).execute().use { assertEquals("ok", it.body.string()) }
        client.newCall(Request.Builder().url(SpiderProxy.base() + "?do=js&url=u").header("Range", "bytes=0-").build()).execute().use {
            assertEquals(200, it.code)
            assertEquals("#EXTM3U", it.body.string())
            assertEquals("1", it.header("X-A"))
        }
        assertEquals("js", seen["do"])
        assertEquals("bytes=0-", seen["range"])
    }
}
