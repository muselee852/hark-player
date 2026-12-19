package com.muselee.harkplayer.spider

import android.content.Context
import com.github.catvod.crawler.Spider
import com.muselee.harkplayer.data.Http
import com.muselee.harkplayer.data.Parse
import com.muselee.harkplayer.data.Site
import com.muselee.harkplayer.data.Vod
import com.muselee.harkplayer.data.VodPage
import com.muselee.harkplayer.log.AppLog
import dalvik.system.DexClassLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * TVBox type-3 spiders for the 影视 tab: JS spiders in QuickJS, `csp_*` classes from the config's dex jar.
 * One instance per site, made on first use (≤ [MAX_LIVE] kept); a site whose spider fails only fails itself.
 */
object Spiders {
    private const val TAG = "Spider"
    private const val MAX_LIVE = 6
    private lateinit var app: Context
    private val live = LinkedHashMap<String, SpiderApi>(16, 0.75f, true)
    private val locks = ConcurrentHashMap<String, Any>()
    private val dex = ConcurrentHashMap<String, Pair<DexClassLoader, Method?>>()
    private val pool = Executors.newCachedThreadPool { r -> Thread(null, r, "spider-call", 4L shl 20).apply { isDaemon = true } }
    @Volatile private var recentJs: SpiderApi? = null
    @Volatile private var recentJar: SpiderApi? = null
    private val bySiteKey = ConcurrentHashMap<String, SpiderApi>()
    @Volatile private var warnedJar = false

    fun init(context: Context) {
        app = context.applicationContext
        SpiderProxy.handler = ::proxy
        SpiderProxy.log = { AppLog.i(TAG, it) }
    }

    private fun dir(name: String) = File(app.filesDir, "spider/$name").apply { mkdirs() }

    // ---- video calls ----

    suspend fun home(site: Site): VodPage = call(site, "home") { s ->
        // filter = true: the spider also returns each category's 筛选 rows.
        val home = SpiderResult.page(s.home(true), 1)
        if (home.videos.isNotEmpty()) home
        else home.copy(videos = runCatching { SpiderResult.page(s.homeVod(), 1).videos }.getOrElse { emptyList() })
    }.copy(pageCount = 1)

    suspend fun category(site: Site, tid: String, page: Int, extend: Map<String, String> = emptyMap()): VodPage =
        call(site, "category") { SpiderResult.page(it.category(tid, page.toString(), extend.isNotEmpty(), extend), page) }

    suspend fun search(site: Site, key: String): VodPage = call(site, "search") { SpiderResult.page(it.search(key, false, "1"), 1) }

    suspend fun detail(site: Site, id: String): Vod? = call(site, "detail") { SpiderResult.detail(it.detail(listOf(id))) }

    /** playerContent → a url to play or a page to sniff (解析 done here). */
    suspend fun play(site: Site, flag: String, id: String, parses: List<Parse>): PlayTarget = call(site, "play") { s ->
        when (val t = PlayResolver.decide(s.player(flag, id, PlayResolver.vipFlags(parses)), flag, parses, SpiderProxy.base())) {
            is PlayTarget.Parsed -> resolveParsed(t)
            else -> t
        }
    }

    private fun resolveParsed(p: PlayTarget.Parsed): PlayTarget {
        for (parse in p.parses.filter { it.type == 1 }) {
            val body = runCatching { fetchText(parse.url + p.target, parse.headers) }.getOrNull()
            PlayResolver.parseApiResult(body.orEmpty())?.let { (url, h) ->
                AppLog.i(TAG, "解析「${parse.name}」成功"); return PlayTarget.Direct(url, p.headers + h)
            }
            AppLog.w(TAG, "解析「${parse.name}」没有返回可播放地址")
        }
        p.parses.filter { it.type !in 0..1 }.takeIf { it.isNotEmpty() }?.let { AppLog.i(TAG, "解析 ${it.map { x -> x.name }} 的类型 ${it.map { x -> x.type }.distinct()}（jar 内置解析）不支持，已跳过") }
        val web = p.parses.firstOrNull { it.type == 0 }
        if (web != null) { AppLog.i(TAG, "用网页解析「${web.name}」嗅探"); return PlayTarget.Sniff(web.url + p.target, web.headers + p.headers) }
        AppLog.i(TAG, "没有可用的解析，直接嗅探播放页")
        return PlayTarget.Sniff(p.target, p.headers)
    }

    private suspend fun <T> call(site: Site, fn: String, f: (SpiderApi) -> T): T = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        try {
            // Loading / starting the spider (jar download, init) had no time limit, so a stuck one spun forever
            // (user 12-19 recording: some sources never stopped loading). Now it fails after 40 s with a message.
            val s = timed(40) { instance(site) }
            if (site.isJsSpider) recentJs = s else recentJar = s
            timed(if (fn == "play") 45 else 35) { f(s) }.also { AppLog.d(TAG, "${site.name}.$fn 用时 ${System.currentTimeMillis() - started}ms") }
        } catch (e: Throwable) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            val msg = e.message ?: e.toString()
            AppLog.w(TAG, "${site.name}.$fn 失败：$msg", e.takeIf { it !is SpiderException })
            throw e as? SpiderException ?: SpiderException(msg, e)
        }
    }

    private fun <T> timed(sec: Long, f: () -> T): T {
        val fut = pool.submit(Callable(f))
        return try { fut.get(sec, TimeUnit.SECONDS) } catch (e: TimeoutException) {
            fut.cancel(true); throw SpiderException("爬虫执行超过 ${sec}s")
        } catch (e: ExecutionException) {
            var c: Throwable = e.cause ?: e
            if (c is InvocationTargetException) c = c.targetException ?: c
            throw c as? SpiderException ?: SpiderException(describe(c), c)
        }
    }

    private fun describe(t: Throwable) = when (t) {
        is NoSuchMethodError, is NoSuchFieldError, is NoClassDefFoundError, is AbstractMethodError ->
            "jar 用到了本 App 没有提供的接口（${t.message}），这个片源不能用"
        else -> t.message ?: t.toString()
    }

    // ---- instances ----

    private fun instance(site: Site): SpiderApi {
        val key = "${site.key}|${site.api}|${site.ext.hashCode()}|${site.jar}"
        synchronized(live) { live[key]?.takeIf { !it.dead }?.let { return it } }
        return synchronized(locks.getOrPut(key) { Any() }) {
            synchronized(live) { live[key]?.takeIf { !it.dead } } ?: create(site).also { s ->
                synchronized(live) {
                    live.remove(key)?.destroy()
                    live[key] = s
                    while (live.size > MAX_LIVE) { val old = live.keys.first(); live.remove(old)?.let { o -> runCatching { o.destroy() } } }
                }
                bySiteKey[site.key] = s
            }
        }
    }

    private fun create(site: Site): SpiderApi {
        val started = System.currentTimeMillis()
        val log: (String) -> Unit = { AppLog.i("$TAG:${site.name}", it) }
        val s = if (site.isJsSpider) {
            val host = CatHost(Http.client, dir("local"), log, SpiderProxy::base)
            val modules = JsModules(site.api, dir("js"), { fetchText(it, emptyMap()) }, log)
            timed(JsSpider.INIT_TIMEOUT + 5) { JsSpider(site.api, site.ext, host) { QuickJsEngine(modules) } }
        } else {
            val (loader, proxy) = loadJar(site.jar)
            timed(40) {
                val spider = loader.loadClass(JarSpec.className(site.api)).getDeclaredConstructor().newInstance() as Spider
                spider.siteKey = site.key
                spider.init(app, site.ext)
                JarSpider(spider, proxy)
            }
        }
        AppLog.i(TAG, "${site.name}：${if (site.isJsSpider) "JS" else "jar"} 爬虫已加载（${System.currentTimeMillis() - started}ms）")
        return s
    }

    private fun loadJar(spec: String): Pair<DexClassLoader, Method?> = synchronized(locks.getOrPut("jar|$spec") { Any() }) {
        dex[spec]?.let { return it }
        if (!warnedJar) { warnedJar = true; AppLog.w(TAG, "jar 爬虫是在 App 里直接运行的安卓代码，只使用你信任的订阅") }
        val file = JarSpec.file(spec, dir("jar"), ::fetchBytes) { AppLog.i(TAG, it) }
        if (!JarSpec.hasDex(file)) throw SpiderException("spider jar 里没有 classes.dex（不是安卓 dex jar），无法加载")
        file.setReadOnly()
        val opt = File(app.codeCacheDir, "spider").apply { mkdirs() }
        val loader = DexClassLoader(file.absolutePath, opt.absolutePath, null, Spiders::class.java.classLoader)
        try {
            loader.loadClass("com.github.catvod.spider.Init").getMethod("init", Context::class.java).invoke(null, app)
        } catch (_: ClassNotFoundException) {
        } catch (e: InvocationTargetException) {
            AppLog.w(TAG, "jar 的 Init.init 出错：${e.targetException?.message}")
        }
        val proxy = runCatching { loader.loadClass("com.github.catvod.spider.Proxy").getMethod("proxy", Map::class.java) }.getOrNull()
        AppLog.i(TAG, "spider jar 已加载（${file.length() / 1024}KB）")
        (loader to proxy).also { dex[spec] = it }
    }

    // ---- 一键更新插件 ----

    /** One task per distinct spider jar and per JS spider file of [sites]. */
    fun updateTasks(sites: List<Site>): List<com.muselee.harkplayer.data.UpdateTask> =
        sites.filter { it.isJarSpider }.map { it.jar }.distinct().map { spec ->
            com.muselee.harkplayer.data.UpdateTask("jar ${JarSpec.parse(spec).url.substringAfterLast('/').take(40)}", "jar:$spec") {
                withContext(Dispatchers.IO) { JarSpec.refresh(spec, dir("jar"), ::fetchBytes) }
            }
        } + sites.filter { it.isJsSpider }.distinctBy { it.api }.map { site ->
            com.muselee.harkplayer.data.UpdateTask(site.name, site.key) {
                withContext(Dispatchers.IO) { JsModules(site.api, dir("js"), { fetchText(it, emptyMap()) }) { }.refresh(site.api) }
            }
        }

    /** Drops every loaded spider and jar so the next call uses the updated files. */
    fun reset() {
        synchronized(live) { live.values.forEach { runCatching { it.destroy() } }; live.clear() }
        bySiteKey.clear(); dex.clear(); recentJs = null; recentJar = null
    }

    // ---- local proxy ----

    private fun proxy(params: Map<String, String>): ProxyResponse? {
        val target = params["siteKey"]?.let { bySiteKey[it] } ?: if (params["do"] == "js") recentJs else recentJar
        target?.proxy(params)?.let { return it }
        if (params["do"] != "js") dex.values.forEach { (_, m) -> m?.let { runCatching { ProxyResponse.fromArray(it.invoke(null, params) as? Array<*>) }.getOrNull()?.let { r -> return r } } }
        AppLog.w(TAG, "本地代理请求没有爬虫处理：do=${params["do"]}")
        return null
    }

    // ---- network ----

    private fun request(url: String, headers: Map<String, String>) = Request.Builder().url(url).header("User-Agent", Http.USER_AGENT)
        .apply { headers.forEach { (k, v) -> runCatching { header(k, v) } } }.build()

    private fun fetchBytes(url: String): ByteArray = Http.client.newCall(request(url, emptyMap())).execute().use { r ->
        if (!r.isSuccessful) throw SpiderException("HTTP ${r.code}")
        r.body.bytes()
    }

    private fun fetchText(url: String, headers: Map<String, String>): String = Http.client.newCall(request(url, headers)).execute().use { r ->
        if (!r.isSuccessful) throw SpiderException("HTTP ${r.code}")
        String(r.body.bytes(), CatHost.charsetOf(r.header("Content-Type")))
    }
}
