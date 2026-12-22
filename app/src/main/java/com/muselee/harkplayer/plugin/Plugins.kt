package com.muselee.harkplayer.plugin

import com.muselee.harkplayer.data.Http
import com.muselee.harkplayer.data.Site
import com.muselee.harkplayer.data.SubscriptionConfig
import com.muselee.harkplayer.data.Vod
import com.muselee.harkplayer.data.VodPage
import com.muselee.harkplayer.log.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Installed idj1 JS plugins: install/update from subscriptions or single bundles, per-plugin settings, cookie jar
 * and storage under files/plugins/<id>/, and the video calls (home/category/search/detail/play) the UI uses.
 */
object Plugins {
    private const val TAG = "Plugin"
    private var root: File? = null
    private val bundles = ConcurrentHashMap<String, PluginBundle>()
    private val hosts = ConcurrentHashMap<String, PluginHost>()
    private val runtimes = ConcurrentHashMap<String, PluginRuntime>()

    fun init(filesDir: File) { root = File(filesDir, "plugins") }

    private fun dirOf(id: String) = File(root ?: throw IllegalStateException("Plugins.init not called"), id.replace(Regex("[^A-Za-z0-9._-]"), "_"))

    // ---- install ----

    /**
     * idj1 subscription `{name, plugins:[...], cms:[...]}`: installs every listed plugin (keeping the installed copy
     * when a download fails), and maps `cms` entries to MacCMS sites.
     */
    suspend fun loadSubscription(o: JsonObject, url: String, fetch: suspend (String) -> String): SubscriptionConfig {
        val sub = PluginFormat.parseSubscription(o, url)
        val sites = mutableListOf<Site>()
        for (e in sub.plugins) {
            // Already installed: use that copy with no download (startup and playback no longer wait on, or share the
            // network with, re-downloading every plugin). New versions come from 一键更新插件.
            val have = installed(e.id) ?: sourceId(e.manifest)?.let(::installed)
            if (have != null) { sites += site(have); continue }
            val b = runCatching { installFrom(e.manifest, fetch) }.getOrElse { err ->
                AppLog.w(TAG, "插件 ${e.name} 安装/更新失败：${err.message}")
                // The subscription's `id` may differ from the bundle's manifest id: also look the copy up by its url.
                (installed(e.id) ?: sourceId(e.manifest)?.let(::installed))?.also { AppLog.i(TAG, "插件 ${e.name} 使用已安装的 v${it.manifest.version}") }
            } ?: continue
            sites += site(b)
        }
        sub.cms.forEach { sites += Site("cms:${it.api}", it.name, 1, it.api, true) }
        AppLog.i(TAG, "订阅「${sub.name}」：${sites.size} 个片源")
        return SubscriptionConfig(sites, emptyList())
    }

    /**
     * 一键更新插件: one task per plugin a subscription / bundle url lists. [raw] is the url's already fetched text.
     * [installFrom] writes the new copy only after it downloaded and parsed, so a failed plugin keeps its old copy.
     */
    fun updateTasks(url: String, raw: String, fetch: suspend (String) -> String): List<com.muselee.harkplayer.data.UpdateTask> {
        val o = runCatching { PluginFormat.json.parseToJsonElement(raw.trim().removePrefix("\uFEFF")) as? JsonObject }.getOrNull() ?: return emptyList()
        return when (PluginFormat.detect(o)) {
            PluginFormat.Kind.SUBSCRIPTION -> PluginFormat.parseSubscription(o, url).plugins
                .map { e ->
                    com.muselee.harkplayer.data.UpdateTask(e.name, "plugin:${e.id}", e.manifest) {
                        // Same version as the installed copy: nothing to download (user 12-19: 一键更新太慢).
                        if (e.version != null && manifest(e.id)?.version == e.version) return@UpdateTask
                        installFrom(e.manifest, fetch)
                    }
                }
            PluginFormat.Kind.BUNDLE, PluginFormat.Kind.MANIFEST ->
                listOf(com.muselee.harkplayer.data.UpdateTask(url.substringAfterLast('/').take(40), "url:$url") { installFrom(url) { if (it == url) raw else fetch(it) } })
            else -> emptyList()
        }
    }

    /** A bundle (`.idjplugin` / `.pandaplugin`) or a bare manifest.json whose entry script sits next to it. */
    suspend fun installFrom(url: String, fetch: suspend (String) -> String): PluginBundle =
        installFromUrl(url, fetch).also { rememberSource(url, it.manifest.id) }

    // url → manifest id of every plugin installed from a url (files/plugins/sources.tsv), so a failed re-download
    // finds the installed copy even when the subscription names the plugin by another id.
    private fun sourcesFile() = File(root ?: throw IllegalStateException("Plugins.init not called"), "sources.tsv")

    private fun sources(): Map<String, String> = runCatching {
        sourcesFile().readLines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
    }.getOrDefault(emptyMap())

    fun sourceId(url: String): String? = sources()[url]

    @Synchronized private fun rememberSource(url: String, id: String) {
        val all = sources()
        if (all[url] == id) return
        runCatching { sourcesFile().apply { parentFile?.mkdirs() }.writeText((all + (url to id)).entries.joinToString("\n") { "${it.key}\t${it.value}" }) }
    }

    private suspend fun installFromUrl(url: String, fetch: suspend (String) -> String): PluginBundle {
        val text = fetch(url)
        val o = runCatching { PluginFormat.json.parseToJsonElement(text.trim().removePrefix("\uFEFF")) as JsonObject }
            .getOrElse { throw PluginException("E_INSTALL", "插件地址返回的不是 JSON") }
        return when (PluginFormat.detect(o)) {
            PluginFormat.Kind.BUNDLE -> install(text)
            PluginFormat.Kind.MANIFEST -> {
                val entry = (o["entry"] as? JsonPrimitive)?.content ?: throw PluginException("E_INSTALL", "manifest 缺少 entry")
                install(PluginFormat.bundleText(o, fetch(PluginFormat.resolve(url, entry))))
            }
            else -> throw PluginException("E_INSTALL", "不是 idj1 插件包")
        }
    }

    fun install(text: String): PluginBundle {
        val b = PluginFormat.parseBundle(text)
        val m = b.manifest
        if (m.integrity.isEmpty()) AppLog.w(TAG, "${m.name}：没有 integrity 校验值，按未签名插件安装")
        if (m.cloudflare) AppLog.w(TAG, "${m.name}：声明了 Cloudflare 过验证，本 App 不支持，遇到验证时请求会失败")
        m.settings.filter { it.type !in setOf("text", "secret", "select") }.forEach { AppLog.w(TAG, "${m.name}：设置 ${it.key} 的类型 ${it.type} 未知，按文本输入处理") }
        if (m.capabilities.any { it !in SUPPORTED }) AppLog.i(TAG, "${m.name}：这些能力本 App 不使用：${m.capabilities.filter { it !in SUPPORTED }}")
        val dir = dirOf(m.id).apply { mkdirs() }
        if (bundles[m.id]?.raw != text) { drop(m.id); File(dir, "bundle.json").writeText(text) }
        bundles[m.id] = b
        AppLog.i(TAG, "已安装 ${m.name} v${m.version}（${m.type}）")
        return b
    }

    fun installed(id: String): PluginBundle? = bundles[id] ?: runCatching {
        PluginFormat.parseBundle(File(dirOf(id), "bundle.json").readText()).also { bundles[id] = it }
    }.getOrNull()

    fun site(b: PluginBundle) = Site("plugin:${b.manifest.id}", b.manifest.name, Site.PLUGIN, b.manifest.id,
        "search" in b.manifest.capabilities)

    fun manifest(id: String) = installed(id)?.manifest

    // ---- settings (files/plugins/<id>/settings.json) ----

    fun settings(id: String): Map<String, String> = runCatching {
        (PluginFormat.json.parseToJsonElement(File(dirOf(id), "settings.json").readText()) as JsonObject)
            .mapValues { (it.value as? JsonPrimitive)?.content.orEmpty() }
    }.getOrDefault(emptyMap())

    fun setSetting(id: String, key: String, value: String) {
        val all = settings(id) + (key to value)
        File(dirOf(id).apply { mkdirs() }, "settings.json").writeText(JsonObject(all.mapValues { JsonPrimitive(it.value) }).toString())
        // host.settings is read when the script loads.
        runtimes.remove(id)?.close()
    }

    // ---- runtime ----

    fun host(id: String): PluginHost = hosts.getOrPut(id) {
        val b = installed(id) ?: throw PluginException("E_INTERNAL", "插件 $id 未安装")
        PluginHost(b.manifest, dirOf(id), {
            val (user, pass) = com.muselee.harkplayer.data.PikPak.pluginLogin
            AppAccounts.withPikPak(b.manifest.settings.map { it.key }.toSet(), settings(id), user, pass)
        }, { AppLog.i("$TAG:${b.manifest.name}", it) }, Http.client)
    }

    private fun drop(id: String) { runtimes.remove(id)?.close(); hosts.remove(id) }

    private fun runtime(id: String): PluginRuntime {
        runtimes[id]?.takeIf { !it.dead }?.let { return it }
        val b = installed(id) ?: throw PluginException("E_INTERNAL", "插件 $id 未安装")
        return synchronized(this) {
            runtimes[id]?.takeIf { !it.dead } ?: PluginRuntime(b, host(id)).also { runtimes[id] = it }
        }
    }

    suspend fun has(id: String, fn: String): Boolean = withContext(Dispatchers.IO) { runCatching { runtime(id).has(fn) }.getOrDefault(false) }

    suspend fun call(id: String, fn: String, arg: Map<String, JsonElement> = emptyMap()): JsonObject = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        try {
            val r = runtime(id).call(fn, JsonObject(arg))
            AppLog.d(TAG, "$id.$fn 用时 ${System.currentTimeMillis() - started}ms")
            r as? JsonObject ?: JsonObject(emptyMap())
        } catch (e: PluginException) {
            AppLog.w(TAG, "$id.$fn 失败：${e.code} ${e.message}")
            throw e
        }
    }

    // ---- video ----

    suspend fun home(id: String): VodPage = PluginVideo.page(call(id, "home", refreshArg(id)), id, 1)

    // 一键更新插件: the next home / category call of every plugin passes `refresh: true`, so plugins that keep their
    // own list cache (e.g. a remote list re-read only every 30 min) fetch the updated content now.
    @Volatile private var refreshGen = 0
    private val sentGen = ConcurrentHashMap<String, Int>()

    /** After 一键更新插件: restart every plugin (drops in-memory caches) and ask each for fresh content once. */
    fun reset() {
        runtimes.keys.toList().forEach(::drop)
        refreshGen++
    }

    private fun refreshArg(id: String): Map<String, JsonElement> {
        val gen = refreshGen
        return if (gen > 0 && sentGen.put(id, gen) != gen) mapOf("refresh" to JsonPrimitive(true)) else emptyMap()
    }

    /** Home plus, when the plugin has a filterPanel, a 筛选 category carrying its rows. A failing panel only loses 筛选. */
    suspend fun homeWithFilters(id: String): VodPage {
        val home = home(id)
        if (!has(id, "filterPanel")) return home
        val rows = runCatching { com.muselee.harkplayer.data.Filters.parsePanel(call(id, "filterPanel")) }
            .onFailure { AppLog.w(TAG, "$id.filterPanel 失败：${it.message}") }.getOrDefault(emptyList())
        if (rows.isEmpty()) return home
        return home.copy(categories = home.categories + com.muselee.harkplayer.data.Category(com.muselee.harkplayer.data.Filters.PANEL_ID, "筛选"),
            filters = mapOf(com.muselee.harkplayer.data.Filters.PANEL_ID to rows))
    }

    suspend fun category(id: String, categoryId: String, page: Int, extend: Map<String, String> = emptyMap(),
                         next: Map<String, String> = emptyMap()): VodPage =
        PluginVideo.page(call(id, "category", PluginVideo.categoryArgs(categoryId, page, extend, next) + refreshArg(id)), id, page)

    suspend fun search(id: String, keyword: String, page: Int): VodPage =
        PluginVideo.page(call(id, "search", mapOf("keyword" to JsonPrimitive(keyword), "page" to JsonPrimitive(page))), id, page)

    suspend fun detail(id: String, vodId: String, page: Int = 1, cursor: String? = null): Vod {
        val arg = mutableMapOf<String, JsonElement>("id" to JsonPrimitive(vodId), "page" to JsonPrimitive(page))
        cursor?.let { arg["cursor"] = JsonPrimitive(it) }
        val type = manifest(id)?.type ?: "video"
        val o = try { call(id, "detail", arg) } catch (e: PluginException) {
            // A live plugin may not implement detail: the item plays directly.
            if (type == "live" && e.code == "E_UNSUPPORTED") JsonObject(emptyMap()) else throw e
        }
        return PluginVideo.detail(o, id, vodId, type, page)
    }

    /** [background]: the app is getting it ready ahead, nobody waits (a plugin may do slow tidy-up then, not now). */
    suspend fun play(id: String, line: String, episodeId: String, vodId: String, background: Boolean = false): List<PluginStream> {
        val o = call(id, "play", buildMap {
            put("line", JsonPrimitive(line)); put("episodeId", JsonPrimitive(episodeId)); put("id", JsonPrimitive(vodId))
            if (background) put("background", JsonPrimitive(true))
        })
        listOf("subtitles", "danmaku", "skip").filter { o[it] != null }.takeIf { it.isNotEmpty() }
            ?.let { AppLog.i(TAG, "$id.play 返回了 $it，本 App 暂不支持，已忽略") }
        return PluginVideo.streams(o).ifEmpty { throw PluginException("E_PARSE", "插件没有返回可播放的地址") }
    }

    private val SUPPORTED = setOf("filterPanel", "home", "category", "search", "detail", "play", "authQrStart", "authQrPoll", "accountProfile", "accountLogout")
}
