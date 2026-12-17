package com.muselee.harkplayer.spider

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files

/** JsSpider ↔ engine bridging, with a fake engine standing in for QuickJS (which needs the device's native lib). */
class JsSpiderTest {
    /** Answers `__catCall(fn, argsJson)` with (state, result) from [answer]; records everything else. */
    class FakeEngine(private val answer: (String, JsonArray) -> Pair<String, String>) : JsEngine {
        val fns = HashMap<String, (Array<out Any?>) -> Any?>()
        val scripts = mutableListOf<String>()
        val modules = mutableListOf<String>()
        val calls = mutableListOf<Pair<String, JsonArray>>()
        private var state = ""; private var result = ""
        var closed = false

        override fun define(name: String, fn: (Array<out Any?>) -> Any?) { fns[name] = fn }
        override fun eval(code: String, file: String): Any? = when {
            code.startsWith("__catCall(") -> {
                val a = Json.parseToJsonElement("[" + code.removePrefix("__catCall(").removeSuffix(")") + "]").jsonArray
                val fn = a[0].jsonPrimitive.content
                val args = Json.parseToJsonElement(a[1].jsonPrimitive.content).jsonArray
                calls += fn to args
                answer(fn, args).let { state = it.first; result = it.second }
                null
            }
            code == "globalThis.__catState" -> state
            code == "globalThis.__catResult" -> result
            code.startsWith("typeof globalThis.__catSpider") -> "object"
            else -> { scripts += code; null }
        }
        override fun evalModule(code: String, file: String) { modules += code }
        override fun close() { closed = true }
    }

    private val host = CatHost(OkHttpClient(), Files.createTempDirectory("js").toFile(), {})

    private fun spider(ext: String = "https://h/rule.js", answer: (String, JsonArray) -> Pair<String, String>): Pair<JsSpider, FakeEngine> {
        var e: FakeEngine? = null
        val s = JsSpider("https://h/lib/drpy2.min.js", ext, host) { FakeEngine(answer).also { e = it } }
        return s to e!!
    }

    @Test
    fun initInstallsPreludeImportsApiAndPassesExt() {
        val (_, e) = spider { _, _ -> "ok" to "" }
        assertTrue(e.scripts.single().contains("globalThis.req"))
        listOf("pdfh", "pdfa", "local", "joinUrl", "md5X", "aesX", "getProxy").forEach { assertTrue(it, e.scripts.single().contains("globalThis.$it")) }
        assertTrue(e.modules.single().contains("import * as m from \"https://h/lib/drpy2.min.js\""))
        assertEquals("init" to JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("https://h/rule.js"))), e.calls.single())
    }

    @Test
    fun objectExtIsPassedAsObject() {
        val (_, e) = spider(ext = """{"k":"v"}""") { _, _ -> "ok" to "" }
        assertEquals("""[{"k":"v"}]""", e.calls.single().second.toString())
    }

    @Test
    fun callsUseDrpyNamesAndArguments() {
        val (s, e) = spider { fn, _ -> "ok" to if (fn == "category") """{"list":[]}""" else "" }
        assertEquals("""{"list":[]}""", s.category("1", "2", false, mapOf("area" to "美国")))
        s.detail(listOf("/v/1"))
        s.search("繁花", false, "1")
        s.player("线路", "/play/1", listOf("qq"))
        assertEquals(listOf(
            "category" to """["1","2",false,{"area":"美国"}]""",
            "detail" to """["/v/1"]""",
            "search" to """["繁花",false,"1"]""",
            "play" to """["线路","/play/1",["qq"]]"""), e.calls.drop(1).map { it.first to it.second.toString() })
    }

    @Test
    fun missingFunctionIsEmptyAndErrorThrows() {
        val (s, _) = spider { fn, _ -> when (fn) { "homeVod" -> "missing" to ""; "home" -> "error" to "boom"; else -> "ok" to "" } }
        assertEquals("", s.homeVod())
        try { s.home(false); fail() } catch (e: SpiderException) { assertTrue(e.message!!.contains("boom")) }
    }

    @Test
    fun hostFunctionIsReachableThroughCatRaw() {
        val (_, e) = spider { _, _ -> "ok" to "" }
        assertEquals("\"900150983cd24fb0d6963f7d28e17f72\"", e.fns.getValue("__catRaw")(arrayOf("md5X", """["abc"]""")))
    }

    @Test
    fun proxyResultBecomesResponse() {
        val (s, _) = spider { fn, _ -> "ok" to if (fn == "proxy") """[200,"application/vnd.apple.mpegurl","#EXTM3U",{"X-A":"1"}]""" else "" }
        val r = s.proxy(mapOf("do" to "js", "url" to "u"))!!
        assertEquals(200, r.code)
        assertEquals("application/vnd.apple.mpegurl", r.mime)
        assertEquals("#EXTM3U", r.body.readBytes().decodeToString())
        assertEquals(mapOf("X-A" to "1"), r.headers)
    }

    @Test
    fun failedInitDestroysEngine() {
        var e: FakeEngine? = null
        try {
            JsSpider("https://h/a.js", "", host) { FakeEngine { _, _ -> "error" to "bad rule" }.also { e = it } }
            fail()
        } catch (ex: SpiderException) { assertTrue(ex.message!!.contains("bad rule")) }
        Thread.sleep(100)
        assertTrue(e!!.closed)
    }
}
