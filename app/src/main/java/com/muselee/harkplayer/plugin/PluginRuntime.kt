package com.muselee.harkplayer.plugin

import com.whl.quickjs.android.QuickJSLoader
import com.whl.quickjs.wrapper.JSCallFunction
import com.whl.quickjs.wrapper.QuickJSContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * One loaded plugin: a QuickJS context on its own thread (QuickJS is single-threaded), with the idj1 `host`
 * object installed and the entry module's `export default` captured. Calls are serialized and time-limited;
 * a call that times out leaves the context unusable ([dead]) and the caller makes a fresh instance.
 */
class PluginRuntime(val bundle: PluginBundle, val host: PluginHost) {
    // 4 MB thread stack: QuickJS is given a 1 MB JS stack and needs native headroom beyond it.
    private val thread = Executors.newSingleThreadExecutor { r -> Thread(null, r, "plugin-${bundle.manifest.id}", 4L shl 20).apply { isDaemon = true } }
    private var ctx: QuickJSContext? = null
    @Volatile var dead = false; private set

    init {
        run(15) {
            synchronized(PluginRuntime::class.java) { if (!loaded) { QuickJSLoader.init(); loaded = true } }
            val c = QuickJSContext.create()
            ctx = c
            c.setMemoryLimit(64 shl 20)
            c.setMaxStackSize(1 shl 20)
            c.globalObject.setProperty("__hostRaw", JSCallFunction { args ->
                val op = args.getOrNull(0)?.toString().orEmpty()
                try { host.handle(op, args.getOrNull(1)?.toString() ?: "null") }
                catch (e: PluginException) { ERR + JsonObject(mapOf("code" to JsonPrimitive(e.code), "message" to JsonPrimitive(e.message))) }
                catch (e: Exception) { ERR + JsonObject(mapOf("code" to JsonPrimitive("E_INTERNAL"), "message" to JsonPrimitive(e.toString()))) }
            })
            c.evaluate(PRELUDE, "prelude.js")
            c.evaluate(moduleToScript(bundle.source), bundle.manifest.entry)
            if (c.evaluate("typeof globalThis.__plugin", "check.js") != "object")
                throw PluginException("E_INSTALL", "入口文件没有 export default 一个对象")
        }
    }

    fun has(fn: String): Boolean = run(5) { ctx!!.evaluate("typeof (globalThis.__plugin||{})[${quote(fn)}] === 'function'", "has.js") == true }

    /** Calls `default[fn](arg)` and returns its result as JSON (null for undefined). */
    fun call(fn: String, arg: JsonObject, timeoutSec: Long = 30): JsonElement = run(timeoutSec, fn) {
        val c = ctx!!
        host.beginCall()
        try {
            c.evaluate("__idjCall(${quote(fn)}, ${quote(arg.toString())})", "call.js")
            val state = c.evaluate("globalThis.__idjState", "state.js")?.toString()
            val result = c.evaluate("globalThis.__idjResult", "result.js")?.toString().orEmpty()
            when (state) {
                "ok" -> PluginFormat.json.parseToJsonElement(result.ifEmpty { "null" })
                "error" -> PluginFormat.json.parseToJsonElement(result).jsonObject.let { e ->
                    throw PluginException((e["code"] as? JsonPrimitive)?.contentOrNull ?: "E_INTERNAL", (e["message"] as? JsonPrimitive)?.contentOrNull.orEmpty())
                }
                // Only a promise waiting on something the host never settles (there are no timers) ends here.
                else -> throw PluginException("E_INTERNAL", "插件 $fn 没有返回结果（Promise 未完成）")
            }
        } finally { host.endCall() }
    }

    fun close() {
        dead = true
        runCatching { thread.submit { ctx?.destroy(); ctx = null }.get(2, TimeUnit.SECONDS) }
        thread.shutdownNow()
    }

    private fun <T> run(timeoutSec: Long, step: String? = null, f: () -> T): T {
        if (dead) throw PluginException("E_INTERNAL", "插件已停用")
        // The clock starts when the call really runs, not while it waits behind another call on the plugin's
        // single thread (that wait wrongly "timed out" and restarted the plugin).
        val started = java.util.concurrent.atomic.AtomicLong(0)
        val future = thread.submit(Callable { started.set(System.nanoTime()); f() })
        val queuedSince = System.nanoTime()
        return try {
            var result: T? = null
            var done = false
            while (!done) {
                try { result = future.get(250, TimeUnit.MILLISECONDS); done = true }
                catch (t: TimeoutException) {
                    val s = started.get()
                    val ranMs = if (s == 0L) 0 else (System.nanoTime() - s) / 1_000_000
                    val queuedMs = (System.nanoTime() - queuedSince) / 1_000_000
                    if (ranMs >= timeoutSec * 1000 || (s == 0L && queuedMs >= 120_000)) throw t
                }
            }
            @Suppress("UNCHECKED_CAST") (result as T)
        } catch (e: TimeoutException) {
            // QuickJS cannot be interrupted from outside; abandon this context and its thread.
            dead = true
            future.cancel(true); thread.shutdown()
            val stuck = host.inFlight()
            host.log("✕ ${step ?: "加载"} 超过 ${timeoutSec}s" + (stuck?.let { "，卡在 $it" } ?: ""))
            throw PluginException("E_TIMEOUT", "插件${step?.let { " $it" }.orEmpty()} 执行超过 ${timeoutSec}s" + (stuck?.let { "，卡在 $it" } ?: ""))
        } catch (e: ExecutionException) {
            val c = e.cause
            throw c as? PluginException ?: PluginException("E_INTERNAL", c?.message ?: c.toString())
        }
    }

    companion object {
        @Volatile private var loaded = false
        private const val ERR = "\u0001"

        private fun quote(s: String) = JsonPrimitive(s).toString()

        /**
         * Plugins are single-file ES modules (`export default {...}`), imports are not allowed (idj1 §1).
         * The module becomes a strict-mode script that stores the default export in `globalThis.__plugin`.
         */
        fun moduleToScript(source: String): String {
            if (Regex("^\\s*import[\\s{*'\"]", RegexOption.MULTILINE).containsMatchIn(source))
                throw PluginException("E_INSTALL", "插件不能使用 import")
            val default = Regex("^(\\s*)export\\s+default\\s+", RegexOption.MULTILINE)
            if (!default.containsMatchIn(source)) throw PluginException("E_INSTALL", "入口文件必须 export default 一个对象")
            val body = default.replaceFirst(source, "$1globalThis.__plugin = ")
                .replace(Regex("^(\\s*)export\\s+(?=(async\\s+)?(function|const|let|var|class)\\b)", RegexOption.MULTILINE), "$1")
            return "(function(){'use strict';\n$body\n})();"
        }

        /** JS side of host.*: thin wrappers over `__hostRaw(op, argsJson)`, then the global is removed. */
        val PRELUDE = """
(function (raw) {
  'use strict';
  const call = (op, a) => {
    const r = raw(op, JSON.stringify(a === undefined ? null : a));
    if (typeof r === 'string' && r.charCodeAt(0) === 1) { const e = JSON.parse(r.slice(1)); const err = new Error(e.message); err.code = e.code; throw err; }
    return r === undefined || r === null || r === '' ? undefined : JSON.parse(r);
  };
  const merge = (o, extra) => Object.assign({}, o || {}, extra);
  const node = (id) => Object.freeze({
    text: () => call('html.text', { id }), html: () => call('html.html', { id }), outerHtml: () => call('html.outer', { id }),
    attr: (k) => call('html.attr', { id, k: String(k) }),
    select: (q) => call('html.select', { id, q: String(q) }).map(node),
    selectFirst: (q) => { const r = call('html.select', { id, q: String(q), first: true }); return r.length ? node(r[0]) : null; }
  });
  const host = {
    version: call('host.version'),
    has: (cap) => call('host.has', { cap: String(cap) }),
    http: {
      request: async (o) => call('http.request', o || {}),
      get: async (url, o) => call('http.request', merge(o, { url: String(url) })),
      post: async (url, body, o) => call('http.request', merge(o, { url: String(url), method: 'POST', body })),
      allowed: (url) => call('http.allowed', { url: String(url) })
    },
    cookie: {
      get: (url, name) => call('cookie.get', { url: String(url), name: name == null ? '' : String(name) }),
      set: (url, name, value) => { call('cookie.set', { url: String(url), name: String(name), value: value == null ? '' : String(value) }); }
    },
    html: { parse: (text, base) => node(call('html.parse', { text: text == null ? '' : String(text), base: base ? String(base) : '' })) },
    url: {
      resolve: (base, rel) => call('url.resolve', { base: String(base), rel: String(rel) }),
      encodeForm: (o) => Object.keys(o || {}).map(k => encodeURIComponent(k) + '=' + encodeURIComponent(o[k] == null ? '' : String(o[k]))).join('&')
    },
    crypto: {
      md5: (s, o) => call('crypto.hash', merge(o, { alg: 'md5', data: String(s) })),
      sha1: (s, o) => call('crypto.hash', merge(o, { alg: 'sha1', data: String(s) })),
      sha256: (s, o) => call('crypto.hash', merge(o, { alg: 'sha256', data: String(s) })),
      sha512: (s, o) => call('crypto.hash', merge(o, { alg: 'sha512', data: String(s) })),
      hmac: (alg, key, data, o) => call('crypto.hmac', merge(o, { alg: String(alg), key: String(key), data: String(data) })),
      aes: (o) => call('crypto.aes', o || {}),
      rsa: (o) => call('crypto.rsa', o || {}),
      randomHex: (n) => call('crypto.random', { n: n | 0 })
    },
    codec: {
      base64Encode: (s, o) => call('codec.convert', { data: String(s), from: (o && o.from) || 'utf8', to: 'base64' }),
      base64Decode: (s, o) => call('codec.convert', { data: String(s), from: 'base64', to: (o && o.to) || 'utf8' }),
      hexEncode: (s, o) => call('codec.convert', { data: String(s), from: (o && o.from) || 'utf8', to: 'hex' }),
      convert: (s, from, to) => call('codec.convert', { data: String(s), from: String(from), to: String(to) }),
      gunzip: (b64) => call('codec.gunzip', { data: String(b64) }),
      unpackPacker: (js) => call('codec.unpack', { js: String(js) })
    },
    m3u8: { parse: (text, base) => call('m3u8.parse', { text: String(text), base: base ? String(base) : '' }) },
    storage: {
      get: (k) => { const v = call('storage.get', { k: String(k) }); return v === undefined ? null : v; },
      set: (k, v) => { call('storage.set', { k: String(k), v: v === undefined ? null : v }); },
      remove: (k) => { call('storage.remove', { k: String(k) }); }
    },
    settings: Object.freeze(call('settings.all') || {}),
    error: (code, message) => { const e = new Error(String(message == null ? code : message)); e.code = String(code); return e; },
    log: (...a) => { call('log', { m: a.map(x => typeof x === 'string' ? x : JSON.stringify(x)).join(' ') }); }
  };
  Object.defineProperty(globalThis, 'host', { value: Object.freeze(host), writable: false, configurable: false });
  globalThis.console = Object.freeze({ log: host.log, info: host.log, warn: host.log, error: host.log, debug: host.log });
  globalThis.__idjCall = function (fn, argJson) {
    globalThis.__idjState = 'pending'; globalThis.__idjResult = '';
    const done = (st, v) => { globalThis.__idjState = st; globalThis.__idjResult = v; };
    const p = globalThis.__plugin;
    if (!p || typeof p[fn] !== 'function') { done('error', JSON.stringify({ code: 'E_UNSUPPORTED', message: '插件没有实现 ' + fn })); return; }
    Promise.resolve().then(() => p[fn](JSON.parse(argJson))).then(
      (v) => done('ok', JSON.stringify(v === undefined ? null : v)),
      (e) => done('error', JSON.stringify({ code: (e && e.code) || 'E_INTERNAL', message: String((e && e.message) || e) })));
  };
  delete globalThis.__hostRaw;
  try { delete globalThis.eval; } catch (e) {}
})(globalThis.__hostRaw);
"""
    }
}
