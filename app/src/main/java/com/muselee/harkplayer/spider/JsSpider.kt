package com.muselee.harkplayer.spider

import com.whl.quickjs.android.QuickJSLoader
import com.whl.quickjs.wrapper.JSCallFunction
import com.whl.quickjs.wrapper.QuickJSContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** The few things [JsSpider] needs from a JS engine; QuickJS on the device, a fake in unit tests. */
interface JsEngine {
    fun define(name: String, fn: (Array<out Any?>) -> Any?)
    fun eval(code: String, file: String): Any?
    fun evalModule(code: String, file: String)
    fun close()
}

class QuickJsEngine(modules: JsModules) : JsEngine {
    private val ctx: QuickJSContext

    init {
        synchronized(QuickJsEngine::class.java) { if (!loaded) { QuickJSLoader.init(); loaded = true } }
        ctx = QuickJSContext.create()
        ctx.setMemoryLimit(192 shl 20)
        ctx.setMaxStackSize(2 shl 20)
        ctx.setModuleLoader(object : QuickJSContext.DefaultModuleLoader() {
            override fun getModuleStringCode(moduleName: String?): String? = moduleName?.let(modules::load)
            override fun moduleNormalizeName(baseModuleName: String?, moduleName: String?): String =
                modules.normalize(baseModuleName.orEmpty(), moduleName.orEmpty())
        })
    }

    override fun define(name: String, fn: (Array<out Any?>) -> Any?) { ctx.globalObject.setProperty(name, JSCallFunction { args -> fn(args) }) }
    override fun eval(code: String, file: String): Any? = ctx.evaluate(code, file)
    override fun evalModule(code: String, file: String) { ctx.evaluateModule(code, file) }
    override fun close() = ctx.destroy()

    companion object { @Volatile private var loaded = false }
}

/**
 * A type-3 JS spider (drpy2 / classic catvod JS: a module whose default export, `__jsEvalReturn()` or
 * `__JS_SPIDER__` has init/home/homeVod/category/detail/play/search/proxy). Runs in its own engine on its own
 * thread (QuickJS is single-threaded); host globals come from [host]. A call that times out leaves the engine
 * unusable ([dead]) and the caller makes a fresh instance.
 */
class JsSpider(
    private val api: String,
    private val ext: String,
    private val host: CatHost,
    engineFactory: () -> JsEngine,
) : SpiderApi {
    private val thread = Executors.newSingleThreadExecutor { r -> Thread(null, r, "jsspider", 8L shl 20).apply { isDaemon = true } }
    private var engine: JsEngine? = null
    @Volatile override var dead = false; private set

    init {
        try { start(engineFactory) } catch (e: Throwable) { destroy(); throw e }
    }

    private fun start(engineFactory: () -> JsEngine) {
        run(INIT_TIMEOUT) {
            val e = engineFactory()
            engine = e
            e.define("__catRaw") { args -> host.handle(args.getOrNull(0)?.toString().orEmpty(), args.getOrNull(1)?.toString() ?: "[]") }
            e.eval(PRELUDE, "catvod-prelude.js")
            e.evalModule(loaderScript(api), "catvod-loader.js")
            if (e.eval("typeof globalThis.__catSpider", "check.js") != "object") throw SpiderException("JS 爬虫没有导出 init/home 等函数")
        }
        val extArg: JsonElement = runCatching { json.parseToJsonElement(ext) as? JsonObject }.getOrNull() ?: JsonPrimitive(ext)
        call("init", listOf(extArg), INIT_TIMEOUT)
    }

    override fun home(filter: Boolean) = call("home", listOf(JsonPrimitive(filter)))
    override fun homeVod() = call("homeVod", emptyList())
    override fun category(tid: String, pg: String, filter: Boolean, extend: Map<String, String>) =
        call("category", listOf(JsonPrimitive(tid), JsonPrimitive(pg), JsonPrimitive(filter), JsonObject(extend.mapValues { JsonPrimitive(it.value) })))
    override fun detail(ids: List<String>) = call("detail", listOf(JsonPrimitive(ids.firstOrNull().orEmpty())))
    override fun search(key: String, quick: Boolean, pg: String) = call("search", listOf(JsonPrimitive(key), JsonPrimitive(quick), JsonPrimitive(pg)))
    override fun player(flag: String, id: String, vipFlags: List<String>) =
        call("play", listOf(JsonPrimitive(flag), JsonPrimitive(id), JsonArray(vipFlags.map(::JsonPrimitive))))

    /** `proxy(params)` → [code, mime, body(, headers, base64Flag)]. */
    override fun proxy(params: Map<String, String>): ProxyResponse? {
        val text = call("proxy", listOf(JsonObject(params.mapValues { JsonPrimitive(it.value) })))
        if (text.isBlank()) return null
        return ProxyResponse.fromJson(text)
    }

    override fun destroy() {
        dead = true
        runCatching { thread.submit { engine?.close(); engine = null }.get(2, TimeUnit.SECONDS) }
        thread.shutdownNow()
    }

    /** Calls `spider[fn](...args)`; strings come back as they are, objects as JSON. A missing function gives "". */
    internal fun call(fn: String, args: List<JsonElement>, timeoutSec: Long = CALL_TIMEOUT): String = run(timeoutSec) {
        val e = engine!!
        e.eval("__catCall(${quote(fn)}, ${quote(JsonArray(args).toString())})", "call.js")
        val state = e.eval("globalThis.__catState", "state.js")?.toString()
        val result = e.eval("globalThis.__catResult", "result.js")?.toString().orEmpty()
        when (state) {
            "ok" -> result
            "missing" -> { host.log("JS 爬虫没有 $fn()，按空结果处理"); "" }
            "error" -> throw SpiderException("$fn 出错：${result.take(300)}")
            else -> throw SpiderException("$fn 没有返回结果（Promise 未完成）")
        }
    }

    private fun <T> run(timeoutSec: Long, f: () -> T): T {
        if (dead) throw SpiderException("爬虫已停用")
        val future = thread.submit(Callable(f))
        return try {
            future.get(timeoutSec, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            // QuickJS cannot be interrupted from outside; abandon this engine and its thread.
            dead = true
            future.cancel(true); thread.shutdown()
            throw SpiderException("JS 爬虫执行超过 ${timeoutSec}s")
        } catch (e: ExecutionException) {
            val c = e.cause
            throw c as? SpiderException ?: SpiderException(c?.message ?: c.toString(), c)
        }
    }

    companion object {
        const val INIT_TIMEOUT = 60L
        const val CALL_TIMEOUT = 30L
        private val json = Json { isLenient = true }
        private fun quote(s: String) = JsonPrimitive(s).toString()

        fun loaderScript(api: String) = """
import * as m from ${quote(api)};
const s = typeof m.__jsEvalReturn === 'function' ? m.__jsEvalReturn() : (m.default || globalThis.__JS_SPIDER__ || m);
globalThis.__catSpider = s;
"""

        /** Classic catvod / drpy host globals as thin wrappers over `__catRaw(op, argsJson)`. */
        val PRELUDE = """
(function (raw) {
  const call = (op, ...a) => { const r = raw(op, JSON.stringify(a)); return r === undefined || r === null || r === '' ? undefined : JSON.parse(r); };
  const str = (v) => v === undefined || v === null ? '' : (typeof v === 'string' ? v : String(v));
  globalThis.req = (url, o) => call('req', str(url), o || {});
  globalThis.http = globalThis.req;
  globalThis.local = {
    get: (r, k) => call('local.get', str(r), str(k)),
    set: (r, k, v) => { call('local.set', str(r), str(k), str(v)); },
    delete: (r, k) => { call('local.delete', str(r), str(k)); }
  };
  globalThis.pdfh = (h, r) => call('pdfh', str(h), str(r));
  globalThis.pdfa = (h, r) => call('pdfa', str(h), str(r));
  globalThis.pd = (h, r, b) => call('pd', str(h), str(r), str(b));
  globalThis.joinUrl = (b, r) => call('joinUrl', str(b), str(r));
  globalThis.md5X = (s) => call('md5X', str(s));
  globalThis.aesX = (...a) => call('aesX', ...a);
  globalThis.rsaX = (...a) => call('rsaX', ...a);
  globalThis.s2t = (s) => s;
  globalThis.t2s = (s) => s;
  globalThis.getProxy = (l) => call('getProxy', !!l);
  globalThis.js2Proxy = (dynamic, siteType, siteKey, url, headers) => call('getProxy', true) + '&from=catvod&siteType=' + siteType +
    '&siteKey=' + encodeURIComponent(str(siteKey)) + '&header=' + encodeURIComponent(JSON.stringify(headers || {})) + '&url=' + encodeURIComponent(str(url));
  const log = (...a) => { call('log', a.map(x => typeof x === 'string' ? x : JSON.stringify(x)).join(' ')); };
  globalThis.console = { log: log, info: log, warn: log, error: log, debug: log };
  globalThis.__catCall = function (fn, argJson) {
    globalThis.__catState = 'pending'; globalThis.__catResult = '';
    const done = (st, v) => { globalThis.__catState = st; globalThis.__catResult = v; };
    const s = globalThis.__catSpider;
    if (!s || typeof s[fn] !== 'function') { done('missing', ''); return; }
    Promise.resolve().then(() => s[fn].apply(s, JSON.parse(argJson))).then(
      (v) => done('ok', v === undefined || v === null ? '' : (typeof v === 'string' ? v : JSON.stringify(v))),
      (e) => done('error', String((e && e.message) || e) + ((e && e.stack) ? ' @ ' + String(e.stack).slice(0, 200) : '')));
  };
  delete globalThis.__catRaw;
})(globalThis.__catRaw);
"""
    }
}
