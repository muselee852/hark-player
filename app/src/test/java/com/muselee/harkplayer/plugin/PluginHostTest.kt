package com.muselee.harkplayer.plugin

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files

class PluginHostTest {
    private val js = "export default {};"
    private val manifestJson = """
        {"schema":1,"id":"com.example.demo","name":"Demo","version":"1","type":"video","adult":false,"entry":"main.js",
         "capabilities":["play"],"permissions":{"http":["api.example.com","*.cdn.example.com","internal.example.com"],"storage":true,"login":true,
         "cookieShare":[{"from":"api.example.com","to":["x.cdn.example.com"],"names":["sid"]}]},
         "settings":[{"key":"token","name":"Token","type":"secret"},{"key":"mirror","name":"镜像","type":"text","default":"m1"}]}
    """
    private val manifest = PluginManifest.parse(PluginFormat.json.parseToJsonElement(manifestJson) as JsonObject)
    val seen = mutableListOf<Request>()

    /** Fake network: answers from [routes] by "host/path", records requests. */
    private fun host(routes: Map<String, (Request) -> Response>, settings: Map<String, String> = emptyMap(),
                     isPrivate: (String) -> Boolean = { it == "internal.example.com" }): PluginHost {
        val client = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val r = chain.request(); seen += r
            val f = routes[r.url.host + r.url.encodedPath] ?: { resp(r, 404, "") }
            f(r)
        }).build()
        return PluginHost(manifest, Files.createTempDirectory("plug").toFile(), { settings }, {}, client,
            isPrivate = isPrivate)
    }

    private fun resp(r: Request, code: Int, body: String, vararg headers: Pair<String, String>) = Response.Builder()
        .request(r).protocol(Protocol.HTTP_1_1).code(code).message("x")
        .apply { headers.forEach { (k, v) -> addHeader(k, v) } }
        .body(body.toResponseBody()).build()

    private fun call(h: PluginHost, op: String, args: String): String = h.handle(op, args)
    private fun obj(s: String) = PluginFormat.json.parseToJsonElement(s).jsonObject

    @Test fun allowedRequestReturnsStatusAndBody() {
        val h = host(mapOf("api.example.com/a" to { r -> resp(r, 200, "hello") }))
        val o = obj(call(h, "http.request", """{"url":"https://api.example.com/a","headers":{"X-A":"1"}}"""))
        assertEquals(200, o["status"]!!.jsonPrimitive.int)
        assertEquals("hello", o["body"]!!.jsonPrimitive.content)
        assertEquals("1", seen.single().header("X-A"))
    }

    @Test fun undeclaredDomainIsBlocked() {
        val h = host(emptyMap())
        expect("E_PERMISSION") { call(h, "http.request", """{"url":"https://evil.com/"}""") }
        expect("E_PERMISSION") { call(h, "http.request", """{"url":"https://api.example.com:8443/"}""") }
        expect("E_PERMISSION") { call(h, "http.request", """{"url":"https://1.2.3.4/"}""") }
        expect("E_PERMISSION") { call(h, "http.request", """{"url":"https://internal.example.com/"}""") }
        assertTrue(seen.isEmpty())
    }

    @Test fun redirectToUndeclaredDomainIsBlocked() {
        val h = host(mapOf("api.example.com/r" to { r -> resp(r, 302, "", "Location" to "https://evil.com/x") }))
        expect("E_PERMISSION") { call(h, "http.request", """{"url":"https://api.example.com/r"}""") }
        assertEquals(1, seen.size)
    }

    @Test fun redirectInsideWhitelistIsFollowed() {
        val h = host(mapOf(
            "api.example.com/r" to { r -> resp(r, 302, "", "Location" to "https://v.cdn.example.com/f") },
            "v.cdn.example.com/f" to { r -> resp(r, 200, "ok") }))
        val o = obj(call(h, "http.request", """{"url":"https://api.example.com/r"}"""))
        assertEquals("ok", o["body"]!!.jsonPrimitive.content)
        assertEquals("https://v.cdn.example.com/f", o["url"]!!.jsonPrimitive.content)
    }

    @Test fun requestsPerCallAreCapped() {
        val h = host(mapOf("api.example.com/a" to { r -> resp(r, 200, "") }))
        h.beginCall()
        repeat(PluginHost.MAX_REQUESTS_PER_CALL) { call(h, "http.request", """{"url":"https://api.example.com/a"}""") }
        expect("E_RATE_LIMIT") { call(h, "http.request", """{"url":"https://api.example.com/a"}""") }
        h.beginCall()
        call(h, "http.request", """{"url":"https://api.example.com/a"}""")
    }

    @Test fun secretSettingIsAHandleReplacedOnTheWire() {
        val h = host(mapOf("api.example.com/a" to { r -> resp(r, 200, "") }), mapOf("token" to "s3cret"))
        val settings = obj(call(h, "settings.all", "null"))
        val handle = settings["token"]!!.jsonPrimitive.content
        assertFalse(handle.contains("s3cret"))
        assertEquals("m1", settings["mirror"]!!.jsonPrimitive.content)
        call(h, "http.request", """{"url":"https://api.example.com/a","headers":{"Cookie":"t=$handle"}}""")
        assertTrue(seen.single().header("Cookie")!!.contains("t=s3cret"))
    }

    @Test fun emptySecretIsEmptyString() {
        val h = host(emptyMap())
        assertEquals("", obj(call(h, "settings.all", "null"))["token"]!!.jsonPrimitive.content)
    }

    @Test fun cookiesAreKeptPerPluginAndShared() {
        val h = host(mapOf(
            "api.example.com/login" to { r -> resp(r, 200, "", "Set-Cookie" to "sid=abc; Path=/", "Set-Cookie" to "other=1; Path=/") },
            "api.example.com/me" to { r -> resp(r, 200, "") },
            "x.cdn.example.com/v" to { r -> resp(r, 200, "") }))
        call(h, "http.request", """{"url":"https://api.example.com/login"}""")
        call(h, "http.request", """{"url":"https://api.example.com/me"}""")
        assertTrue(seen[1].header("Cookie")!!.contains("sid=abc"))
        call(h, "http.request", """{"url":"https://x.cdn.example.com/v"}""")
        assertEquals("sid=abc", seen[2].header("Cookie"))
    }

    @Test fun storageIsLimitedToOneMegabyte() {
        val h = host(emptyMap())
        call(h, "storage.set", """{"k":"a","v":"x"}""")
        assertEquals("\"x\"", call(h, "storage.get", """{"k":"a"}"""))
        val big = "y".repeat(1 shl 20)
        expect("E_STORAGE_FULL") { call(h, "storage.set", """{"k":"b","v":"$big"}""") }
        assertEquals("\"x\"", call(h, "storage.get", """{"k":"a"}"""))
        assertEquals("null", call(h, "storage.get", """{"k":"b"}"""))
    }

    @Test fun codecAndCrypto() {
        val h = host(emptyMap())
        assertEquals("\"5d41402abc4b2a76b9719d911017c592\"", call(h, "crypto.hash", """{"alg":"md5","data":"hello"}"""))
        assertEquals("\"aGVsbG8=\"", call(h, "codec.convert", """{"data":"hello","from":"utf8","to":"base64"}"""))
        val enc = obj("""{"v":${call(h, "crypto.aes", """{"op":"encrypt","mode":"cbc","key":"0123456789abcdef","iv":"abcdef9876543210","data":"hi"}""")}}""")["v"]!!.jsonPrimitive.content
        assertEquals("\"hi\"", call(h, "crypto.aes", """{"op":"decrypt","mode":"cbc","key":"0123456789abcdef","iv":"abcdef9876543210","data":"$enc"}"""))
    }

    @Test fun htmlParseSelects() {
        val h = host(emptyMap())
        val root = call(h, "html.parse", """{"text":"<ul><li><a href='/x'>A</a></li><li>B</li></ul>","base":"https://api.example.com/"}""")
        val ids = PluginFormat.json.parseToJsonElement(call(h, "html.select", """{"id":$root,"q":"li"}""")) as kotlinx.serialization.json.JsonArray
        assertEquals(2, ids.size)
        assertEquals("\"B\"", call(h, "html.text", """{"id":${ids[1]}}"""))
        val a = PluginFormat.json.parseToJsonElement(call(h, "html.select", """{"id":$root,"q":"a","first":true}""")) as kotlinx.serialization.json.JsonArray
        assertEquals("\"https://api.example.com/x\"", call(h, "html.attr", """{"id":${a[0]},"k":"abs:href"}"""))
    }

    @Test fun m3u8ParseResolvesUrls() {
        val h = host(emptyMap())
        val text = "#EXTM3U\\n#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=1280x720\\nlow/index.m3u8\\n"
        val o = obj(call(h, "m3u8.parse", """{"text":"$text","base":"https://v.cdn.example.com/a/master.m3u8"}"""))
        val v = (o["variants"] as kotlinx.serialization.json.JsonArray)[0].jsonObject
        assertEquals("https://v.cdn.example.com/a/low/index.m3u8", v["url"]!!.jsonPrimitive.content)
        assertEquals(800000, v["bandwidth"]!!.jsonPrimitive.int)
    }

    @Test fun unknownCapabilityFailsClearly() {
        expect("E_UNSUPPORTED") { call(host(emptyMap()), "danmaku.send", "{}") }
    }

    /** Bug v0.7.0: a blocking DNS lookup (slow VPN) in the private-address check ignored the request timeout. */
    @Test fun slowDnsCheckIsBoundedByRequestTimeout() {
        val h = host(mapOf("api.example.com/a" to { r -> resp(r, 200, "hello") }), isPrivate = { Thread.sleep(5_000); false })
        val t = System.currentTimeMillis()
        expect("E_TIMEOUT") { call(h, "http.request", """{"url":"https://api.example.com/a","timeout":1000}""") }
        assertTrue("took ${System.currentTimeMillis() - t}ms", System.currentTimeMillis() - t < 3_000)
        assertTrue(seen.isEmpty())
    }

    @Test fun publicHostIsResolvedOncePerCacheWindow() {
        var lookups = 0
        val h = host(mapOf("api.example.com/a" to { r -> resp(r, 200, "hello") }), isPrivate = { lookups++; false })
        repeat(3) { call(h, "http.request", """{"url":"https://api.example.com/a"}""") }
        assertEquals(1, lookups)
    }

    @Test fun fakeIpCompanionUlaIsNotPrivate() {
        fun ip(s: String) = java.net.InetAddress.getByName(s)
        assertFalse(PluginHost.isPrivateSet(listOf(ip("198.18.0.7"), ip("fc00::7"))))
        assertTrue(PluginHost.isPrivateSet(listOf(ip("fc00::7"))))
        assertTrue(PluginHost.isPrivateSet(listOf(ip("8.8.8.8"), ip("10.0.0.1"))))
        assertTrue(PluginHost.isPrivateSet(listOf(ip("127.0.0.1"))))
    }

    private fun expect(code: String, f: () -> Unit) {
        try { f(); fail("expected $code") } catch (e: PluginException) { assertEquals(e.message, code, e.code) }
    }
}
