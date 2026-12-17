package com.muselee.harkplayer.data

import com.muselee.harkplayer.log.AppLog
import com.muselee.harkplayer.plugin.PluginFormat
import com.muselee.harkplayer.plugin.Plugins
import com.muselee.harkplayer.spider.Spiders
import kotlinx.serialization.json.JsonObject

class Repository(private val fetch: suspend (String) -> String = Http::get) {

    /**
     * Several subscription urls (one per line / space separated); one failing does not stop the others.
     * A multi-repo url (`urls` / `storeHouse`) loads the sub-config [choice] remembers for it, else only offers its choices.
     */
    suspend fun loadSubscriptions(text: String, choice: (String) -> String? = { null }): Pair<SubscriptionConfig, List<String>> {
        val configs = mutableListOf<SubscriptionConfig>()
        val failed = mutableListOf<String>()
        var first: Exception? = null
        text.split(Regex("\\s+")).filter { it.isNotBlank() }.distinct().forEach { url ->
            try { configs += loadChosen(url, choice, 0) } catch (e: Exception) {
                if (e is kotlin.coroutines.cancellation.CancellationException) throw e
                AppLog.w("Sub", "订阅加载失败 ${url.take(80)}：${e.message}")
                failed += url; if (first == null) first = e
            }
        }
        if (configs.isEmpty()) throw first ?: SubscriptionException("没有订阅地址")
        val merged = SubscriptionConfig(configs.flatMap { it.sites }.distinctBy { it.key }, configs.flatMap { it.lives },
            configs.flatMap { it.parses }.distinctBy { it.url }, configs.flatMap { it.choices }.distinct(), configs.flatMap { it.chosen })
        merged.sites.filterNot { it.supported }.groupBy { it.unsupportedReason }.forEach { (why, list) ->
            AppLog.i("Sub", "${list.size} 个片源不可用：$why（${list.take(5).joinToString("、") { it.name }}${if (list.size > 5) " 等" else ""}）")
        }
        return merged to failed
    }

    /** Follows remembered choices through up to 3 levels of repo lists (storeHouse → urls → config). */
    private suspend fun loadChosen(url: String, choice: (String) -> String?, depth: Int): SubscriptionConfig {
        val c = loadSubscription(url)
        if (c.choices.isEmpty() || c.sites.isNotEmpty() || depth >= 3) return c
        val pick = choice(url)?.takeIf { p -> c.choices.any { it.url == p } } ?: return c
        val sub = loadChosen(pick, choice, depth + 1)
        return sub.copy(choices = c.choices + sub.choices, chosen = listOf(pick) + sub.chosen)
    }

    /** TVBox json, an idj1 plugin subscription (`plugins`), or a single plugin bundle / manifest url. */
    suspend fun loadSubscription(url: String): SubscriptionConfig {
        val raw = fetch(url)
        val obj = runCatching { PluginFormat.json.parseToJsonElement(raw.trim().removePrefix("\uFEFF")) as? JsonObject }.getOrNull()
        return when (obj?.let(PluginFormat::detect)) {
            PluginFormat.Kind.SUBSCRIPTION -> Plugins.loadSubscription(obj, url, fetch)
            PluginFormat.Kind.BUNDLE, PluginFormat.Kind.MANIFEST ->
                SubscriptionConfig(listOf(Plugins.site(Plugins.installFrom(url) { if (it == url) raw else fetch(it) })), emptyList())
            else -> SubscriptionParser.parse(raw, baseUrl = url)
        }
    }

    suspend fun categories(site: Site): VodPage = when {
        site.type == Site.PLUGIN -> Plugins.home(site.api)
        site.isSpider -> Spiders.home(site)
        else -> MacCmsParser.parse(fetch(MacCmsApi.classUrl(site.api)), xml = site.type == 0)
    }

    /** For plugins, [typeId] null is the plugin's home page (one page). */
    suspend fun list(site: Site, typeId: String?, page: Int): VodPage = when {
        site.isSpider -> if (typeId != null) Spiders.category(site, typeId, page)
            else if (page == 1) Spiders.home(site) else VodPage(emptyList(), emptyList(), 1)
        site.type != Site.PLUGIN -> MacCmsParser.parse(fetch(MacCmsApi.listUrl(site.api, typeId, page)), xml = site.type == 0)
        typeId == null -> if (page == 1) Plugins.home(site.api) else VodPage(emptyList(), emptyList(), 1)
        else -> Plugins.category(site.api, typeId, page)
    }

    suspend fun search(site: Site, keyword: String): VodPage =
        if (site.type == Site.PLUGIN) Plugins.search(site.api, keyword, 1)
        else if (site.isSpider) Spiders.search(site, keyword)
        else MacCmsParser.parse(fetch(MacCmsApi.searchUrl(site.api, keyword)), xml = site.type == 0)

    suspend fun detail(site: Site, id: String, page: Int = 1, cursor: String? = null): Vod? =
        if (site.type == Site.PLUGIN) Plugins.detail(site.api, id, page, cursor)
        else if (site.isSpider) Spiders.detail(site, id)
        else MacCmsParser.parse(fetch(MacCmsApi.detailUrl(site.api, id)), xml = site.type == 0).videos.firstOrNull()

    suspend fun live(source: LiveSource): List<ChannelGroup> = LiveParser.parse(fetch(source.url))
}
