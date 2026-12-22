package com.muselee.harkplayer.data

import kotlinx.serialization.Serializable

/**
 * One VOD site: type 0 (XML) / 1 (JSON) MacCMS APIs from a TVBox-style subscription, type 3 spiders (a catvod /
 * drpy JS file, or `csp_Name` in the spider [jar]), or [PLUGIN] (an idj1 JS plugin, [api] = plugin id).
 * [ext]: the spider's init argument (text, or a JSON object as text).
 */
@Serializable
data class Site(
    val key: String,
    val name: String,
    val type: Int,
    val api: String,
    val searchable: Boolean,
    val ext: String = "",
    val jar: String = "",
    /** Which subscription it came from (host of the url), for the 插件 page. */
    val from: String = "",
) {
    val isJsSpider: Boolean get() = type == 3 && api.substringBefore('?').endsWith(".js")
    val isJarSpider: Boolean get() = type == 3 && api.startsWith("csp_") && jar.isNotBlank()
    val isSpider: Boolean get() = isJsSpider || isJarSpider
    val supported: Boolean get() = type == PLUGIN || isSpider || ((type == 0 || type == 1) && api.startsWith("http"))

    /** Why an unsupported site cannot be used (for the log). */
    val unsupportedReason: String get() = when {
        supported -> ""
        api.substringBefore('?').endsWith(".py") -> "Python 爬虫本 App 不支持"
        type == 3 && api.startsWith("csp_") -> "没有 spider jar"
        else -> "type $type 本 App 不支持"
    }

    companion object { const val PLUGIN = 100 }
}

/** A `parses` entry: type 0 = web page sniffed in a WebView, 1 = JSON api returning the real url. [flags]: play flags it is for. */
@Serializable
data class Parse(val name: String, val type: Int, val url: String, val flags: List<String> = emptyList(),
                 val headers: Map<String, String> = emptyMap())

/** One entry of a multi-repo config (`urls` / `storeHouse`): the user picks which sub-config to load. */
@Serializable
data class SubChoice(val name: String, val url: String, val parent: String = "")

@Serializable
data class LiveSource(val name: String, val url: String)

@Serializable
data class SubscriptionConfig(
    val sites: List<Site>,
    val lives: List<LiveSource>,
    val parses: List<Parse> = emptyList(),
    /** Set when the url was a multi-repo list instead of a config. */
    val choices: List<SubChoice> = emptyList(),
    /** Urls of the choices that were followed to get [sites]. */
    val chosen: List<String> = emptyList(),
)

@Serializable
data class Category(val id: String, val name: String)

/**
 * [playId]: a plugin episode id, resolved to a stream by the plugin's play() when tapped ([url] is then empty).
 * [format]: container a plugin declared for a direct video (mp4 / mkv / hls ...).
 */
@Serializable
data class Episode(val name: String, val url: String, val headers: Map<String, String> = emptyMap(), val playId: String? = null,
                   val format: String = "")

@Serializable
data class PlaySource(val name: String, val episodes: List<Episode>)

@Serializable
data class Vod(
    val id: String,
    val name: String,
    val pic: String = "",
    val remarks: String = "",
    val content: String = "",
    val sources: List<PlaySource> = emptyList(),
    /** Set for items from a JS plugin. */
    val pluginId: String? = null,
    val picHeaders: Map<String, String> = emptyMap(),
    /** Plugin list-mode detail: sub-items, and the next page to ask for when there are more. */
    val children: List<Vod> = emptyList(),
    val nextPage: Int? = null,
    val nextCursor: String? = null,
    val images: List<String> = emptyList(),
    val year: String = "",
    val area: String = "",
    val director: String = "",
    val actor: String = "",
    val typeName: String = "",
    /** Key of the [Site] this item came from (set when a detail page opens it). */
    val siteKey: String = "",
    /** Plugin detail's `currentEpisodeId`: the episode that was tapped (a file opened in a folder brings its siblings). */
    val currentEpisodeId: String = "",
)

/**
 * [filters]: category id → its filter rows (TVBox `filters`; a plugin's filterPanel under [Filters.PANEL_ID]).
 * [next]: extra paging values a plugin returned (offset / sessionId) to send with the next page.
 */
data class VodPage(val categories: List<Category>, val videos: List<Vod>, val pageCount: Int,
                   val filters: Map<String, List<Filter>> = emptyMap(), val next: Map<String, String> = emptyMap())

/** One filter row: [key] is sent to the spider with the chosen [FilterValue.value]; [multi]: several values may be picked. */
@Serializable
data class Filter(val key: String, val name: String, val values: List<FilterValue>, val multi: Boolean = false)

@Serializable
data class FilterValue(val name: String, val value: String)

data class Channel(val name: String, val urls: List<String>, val logo: String = "")

data class ChannelGroup(val name: String, val channels: List<Channel>)

class SubscriptionException(message: String, cause: Throwable? = null) : Exception(message, cause)
