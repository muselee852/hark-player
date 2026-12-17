package com.muselee.harkplayer.data

import com.muselee.harkplayer.log.AppLog
import com.muselee.harkplayer.plugin.PluginFormat
import com.muselee.harkplayer.plugin.Plugins
import kotlinx.serialization.json.JsonObject

class Repository(private val fetch: suspend (String) -> String = Http::get) {

    /** Several subscription urls (one per line / space separated); one failing does not stop the others. */
    suspend fun loadSubscriptions(text: String): Pair<SubscriptionConfig, List<String>> {
        val configs = mutableListOf<SubscriptionConfig>()
        val failed = mutableListOf<String>()
        var first: Exception? = null
        text.split(Regex("\\s+")).filter { it.isNotBlank() }.distinct().forEach { url ->
            try { configs += loadSubscription(url) } catch (e: Exception) {
                if (e is kotlin.coroutines.cancellation.CancellationException) throw e
                AppLog.w("Sub", "订阅加载失败 ${url.take(80)}：${e.message}")
                failed += url; if (first == null) first = e
            }
        }
        if (configs.isEmpty()) throw first ?: SubscriptionException("没有订阅地址")
        return SubscriptionConfig(configs.flatMap { it.sites }.distinctBy { it.key }, configs.flatMap { it.lives }) to failed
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

    suspend fun categories(site: Site): VodPage =
        if (site.type == Site.PLUGIN) Plugins.home(site.api)
        else MacCmsParser.parse(fetch(MacCmsApi.classUrl(site.api)), xml = site.type == 0)

    /** For plugins, [typeId] null is the plugin's home page (one page). */
    suspend fun list(site: Site, typeId: String?, page: Int): VodPage = when {
        site.type != Site.PLUGIN -> MacCmsParser.parse(fetch(MacCmsApi.listUrl(site.api, typeId, page)), xml = site.type == 0)
        typeId == null -> if (page == 1) Plugins.home(site.api) else VodPage(emptyList(), emptyList(), 1)
        else -> Plugins.category(site.api, typeId, page)
    }

    suspend fun search(site: Site, keyword: String): VodPage =
        if (site.type == Site.PLUGIN) Plugins.search(site.api, keyword, 1)
        else MacCmsParser.parse(fetch(MacCmsApi.searchUrl(site.api, keyword)), xml = site.type == 0)

    suspend fun detail(site: Site, id: String, page: Int = 1, cursor: String? = null): Vod? =
        if (site.type == Site.PLUGIN) Plugins.detail(site.api, id, page, cursor)
        else MacCmsParser.parse(fetch(MacCmsApi.detailUrl(site.api, id)), xml = site.type == 0).videos.firstOrNull()

    suspend fun live(source: LiveSource): List<ChannelGroup> = LiveParser.parse(fetch(source.url))
}
