package com.muselee.harkplayer.data

/** One VOD site from a TVBox-style subscription. Only type 0 (XML) and 1 (JSON) MacCMS APIs are supported. */
data class Site(
    val key: String,
    val name: String,
    val type: Int,
    val api: String,
    val searchable: Boolean,
) {
    val supported: Boolean get() = (type == 0 || type == 1) && api.startsWith("http")
}

data class LiveSource(val name: String, val url: String)

data class SubscriptionConfig(val sites: List<Site>, val lives: List<LiveSource>)

data class Category(val id: String, val name: String)

data class Episode(val name: String, val url: String)

data class PlaySource(val name: String, val episodes: List<Episode>)

data class Vod(
    val id: String,
    val name: String,
    val pic: String = "",
    val remarks: String = "",
    val content: String = "",
    val sources: List<PlaySource> = emptyList(),
)

data class VodPage(val categories: List<Category>, val videos: List<Vod>, val pageCount: Int)

data class Channel(val name: String, val urls: List<String>, val logo: String = "")

data class ChannelGroup(val name: String, val channels: List<Channel>)

class SubscriptionException(message: String, cause: Throwable? = null) : Exception(message, cause)
