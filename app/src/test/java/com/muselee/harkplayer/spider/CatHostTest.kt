package com.muselee.harkplayer.spider

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.nio.file.Files
import java.util.Base64

class CatHostTest {
    private val seen = mutableListOf<Request>()
    private val dir = Files.createTempDirectory("cat").toFile()

    private fun host(answer: (Request) -> Response): CatHost = CatHost(OkHttpClient.Builder().addInterceptor(Interceptor { c ->
        seen += c.request(); answer(c.request())
    }).build(), dir, {})

    private fun resp(r: Request, body: String, vararg h: Pair<String, String>) = Response.Builder().request(r).protocol(Protocol.HTTP_1_1)
        .code(200).message("OK").apply { h.forEach { (k, v) -> addHeader(k, v) } }.body(body.toResponseBody()).build()

    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject
    private fun bodyOf(r: Request) = Buffer().also { r.body!!.writeTo(it) }.readUtf8()

    @Test
    fun reqGetReturnsCodeHeadersContent() {
        val h = host { resp(it, "hello", "Set-Cookie" to "a=1", "Set-Cookie" to "b=2", "X-One" to "1") }
        val r = obj(h.handle("req", """["https://s.example.com/x",{"headers":{"Referer":"https://s.example.com/"}}]"""))
        assertEquals("200", r["code"]!!.jsonPrimitive.content)
        assertEquals("hello", r["content"]!!.jsonPrimitive.content)
        assertEquals("1", r["headers"]!!.jsonObject["x-one"]!!.jsonPrimitive.content)
        assertEquals("[\"a=1\",\"b=2\"]", r["headers"]!!.jsonObject["set-cookie"].toString())
        assertEquals("https://s.example.com/", seen.single().header("Referer"))
        assertTrue(seen.single().header("User-Agent")!!.startsWith("Mozilla"))
    }

    @Test
    fun reqPostsFormDataJsonDataAndRawBody() {
        val h = host { resp(it, "{}") }
        h.handle("req", """["https://s/p",{"method":"post","data":{"a":"1","b":"2"},"postType":"form"}]""")
        assertEquals("POST", seen[0].method)
        assertEquals("a=1&b=2", bodyOf(seen[0]))
        h.handle("req", """["https://s/p",{"method":"POST","data":{"a":1}}]""")
        assertEquals("{\"a\":1}", bodyOf(seen[1]))
        assertTrue(seen[1].body!!.contentType().toString().startsWith("application/json"))
        h.handle("req", """["https://s/p",{"method":"POST","body":"k=v","headers":{"Content-Type":"text/plain"}}]""")
        assertEquals("k=v", bodyOf(seen[2]))
    }

    @Test
    fun reqBuffer2GivesBase64AndBuffer1GivesBytes() {
        val h = host { resp(it, "AB") }
        assertEquals(Base64.getEncoder().encodeToString("AB".toByteArray()), obj(h.handle("req", """["https://s/i",{"buffer":2}]"""))["content"]!!.jsonPrimitive.content)
        assertEquals("[65,66]", obj(h.handle("req", """["https://s/i",{"buffer":1}]"""))["content"].toString())
    }

    @Test
    fun reqNetworkErrorGivesEmptyContentNotException() {
        val r = obj(host { throw IOException("down") }.handle("req", """["https://s/x",{}]"""))
        assertEquals("0", r["code"]!!.jsonPrimitive.content)
        assertEquals("", r["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun localStorageSurvivesNewHost() {
        host { resp(it, "") }.handle("local.set", """["rule","k","v1"]""")
        val again = host { resp(it, "") }
        assertEquals("\"v1\"", again.handle("local.get", """["rule","k"]"""))
        again.handle("local.delete", """["rule","k"]""")
        assertEquals("\"\"", host { resp(it, "") }.handle("local.get", """["rule","k"]"""))
    }

    @Test
    fun cryptoAndUrlHelpers() {
        val h = host { resp(it, "") }
        assertEquals("\"900150983cd24fb0d6963f7d28e17f72\"", h.handle("md5X", """["abc"]"""))
        val enc = Json.parseToJsonElement(h.handle("aesX", """["AES/CBC/PKCS7Padding",true,"hello",false,"1234567890123456","abcdefghijklmnop",true]""")).jsonPrimitive.content
        assertEquals("\"hello\"", h.handle("aesX", """["AES/CBC/PKCS7Padding",false,"$enc",true,"1234567890123456","abcdefghijklmnop",false]"""))
        assertEquals("\"https://a.com/x/y.html\"", h.handle("joinUrl", """["https://a.com/x/z.html","y.html"]"""))
        assertEquals("[\"<b>1</b>\"]", h.handle("pdfa", """["<div><b>1</b></div>","div&&b"]"""))
    }

    @Test
    fun rsaRoundTrip() {
        val kp = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.genKeyPair()
        val pub = Base64.getEncoder().encodeToString(kp.public.encoded)
        val pri = Base64.getEncoder().encodeToString(kp.private.encoded)
        val long = "x".repeat(300)
        val enc = CatHost.rsa("RSA/PKCS1", true, true, long, false, pub, true)
        assertEquals(long, CatHost.rsa("RSA/PKCS1", false, false, enc, true, pri, false))
    }
}
