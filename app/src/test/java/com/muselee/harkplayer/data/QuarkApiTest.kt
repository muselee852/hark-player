package com.muselee.harkplayer.data

import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuarkApiTest {
    @Test fun downloadUrl() {
        assertEquals("https://dl/x", QuarkApi.parseDownloadUrl("""{"status":200,"code":0,"data":[{"fid":"a","download_url":"https://dl/x"}]}"""))
        val e = runCatching { QuarkApi.parseDownloadUrl("""{"status":400,"code":23018,"message":"too large"}""") }.exceptionOrNull()
        assertEquals(QuarkApi.TOO_LARGE, (e as QuarkApiException).code)
    }

    @Test fun task() {
        assertNull(QuarkApi.parseTask("""{"code":0,"data":{"status":1}}"""))
        assertEquals("f1", QuarkApi.parseTask("""{"code":0,"data":{"status":2,"save_as":{"save_as_top_fids":["f1","f2"]}}}"""))
    }

    @Test fun qrState() {
        assertEquals(QuarkApi.QrState.Waiting, QuarkApi.parseQrState("""{"status":50004001}"""))
        assertEquals(QuarkApi.QrState.Expired, QuarkApi.parseQrState("""{"status":50004002}"""))
        assertEquals(QuarkApi.QrState.Ticket("st"), QuarkApi.parseQrState("""{"status":2000000,"data":{"members":{"service_ticket":"st"}}}"""))
        assertEquals(QuarkApi.QrState.Failed(2000000), QuarkApi.parseQrState("""{"status":2000000,"data":{"members":{}}}"""))
        assertEquals("tok", QuarkApi.parseQrToken("""{"status":2000000,"data":{"members":{"token":"tok"}}}"""))
    }

    @Test fun streamsBestFirstAndSkipInaccessible() {
        val web = QuarkApi.json.parseToJsonElement("""{"video_list":[
            {"resolution":"normal","video_info":{"url":"http://n","width":1280,"height":720}},
            {"resolution":"4k","accessable":false,"video_info":{"url":"http://k","width":3840,"height":2160}},
            {"resolution":"super","video_info":{"url":"http://s","width":1920,"height":1080,"size":5}},
            {"resolution":"high","video_info":{"url":""}}]}""").jsonObject
        val s = QuarkApi.parseStreams(web)
        assertEquals(listOf("http://s", "http://n"), s.map { it.url })
        assertEquals(5L, s[0].size)
        val tv = QuarkApi.json.parseToJsonElement("""{"video_info":[{"resolution":"high","url":"http://h","accessable":1,"width":1920,"height":1080}]}""").jsonObject
        assertEquals("http://h", QuarkApi.parseStreams(tv).single().url)
    }

    @Test fun cookiesMergeOnlyAuthAndKeepOnExpiry() {
        val merged = QuarkCookies.merge("__pus=old; __puus=u1", listOf(
            "__puus=u2; Path=/; HttpOnly",
            "__pus=deleted; Max-Age=0",
            "__kps=; Path=/",
            "tracker=x; Path=/",
        ))
        val m = QuarkCookies.parse(merged)
        assertEquals("old", m["__pus"])
        assertEquals("u2", m["__puus"])
        assertFalse("tracker" in m)
        assertFalse("__kps" in m)
        assertTrue(QuarkCookies.hasLogin(merged))
        assertFalse(QuarkCookies.hasLogin("__puus=u"))
    }
}
