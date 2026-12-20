package com.muselee.harkplayer.player

import okhttp3.OkHttpClient
import okhttp3.Protocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PikPakHttp1Test {
    @Test fun pikPakClientUsesHttp1OnlyAndKeepsBaseSettings() {
        val base = OkHttpClient.Builder().readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build()
        assertTrue(Protocol.HTTP_2 in base.protocols) // default client may negotiate HTTP/2 (one shared connection)
        val p = ParallelProxy.pikPakClientOf(base)
        assertEquals(listOf(Protocol.HTTP_1_1), p.protocols)
        assertEquals(base.readTimeoutMillis, p.readTimeoutMillis)
    }
}
