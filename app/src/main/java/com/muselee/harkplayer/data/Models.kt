package com.muselee.harkplayer.data

/**
 * One VOD site: type 0 (XML) / 1 (JSON) MacCMS APIs from a TVBox-style subscription, or [PLUGIN] (an idj1 JS
 * plugin, [api] = plugin id).
 */
data class Site(
    val key: String,
    val name: String,
    val type: Int,
    val api: String,
    val searchable: Boolean,
) {
    val supported: Boolean get() = type == PLUGIN || ((type == 0 || type == 1) && api.startsWith("http"))

    companion object { const val PLUGIN = 100 }
}

data class LiveSource(val name: String, val url: String)

data class SubscriptionConfig(val sites: List<Site>, val lives: List<LiveSource>)

data class Category(val id: String, val name: String)

/**
 * [playId]: a plugin episode id, resolved to a stream by the plugin's play() when tapped ([url] is then empty).
 * [format]: container a plugin declared for a direct video (mp4 / mkv / hls ...).
 */
data class Episode(val name: String, val url: String, val headers: Map<String, String> = emptyMap(), val playId: String? = null,
                   val format: String = "")

data class PlaySource(val name: String, val episodes: List<Episode>)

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
)

data class VodPage(val categories: List<Category>, val videos: List<Vod>, val pageCount: Int)

data class Channel(val name: String, val urls: List<String>, val logo: String = "")

data class ChannelGroup(val name: String, val channels: List<Channel>)

class SubscriptionException(message: String, cause: Throwable? = null) : Exception(message, cause)
