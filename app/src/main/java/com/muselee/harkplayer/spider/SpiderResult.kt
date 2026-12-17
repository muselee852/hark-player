package com.muselee.harkplayer.spider

import com.muselee.harkplayer.data.MacCmsParser
import com.muselee.harkplayer.data.Parse
import com.muselee.harkplayer.data.Vod
import com.muselee.harkplayer.data.VodPage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** catvod JSON results → app models. Same `class` / `list` / `vod_*` fields as the MacCMS JSON api. Pure. */
object SpiderResult {
    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    fun page(text: String, page: Int): VodPage {
        if (text.isBlank()) return VodPage(emptyList(), emptyList(), page)
        val root = obj(text)
        val parsed = MacCmsParser.parseJson(text)
        // Many spiders leave pagecount out; then keep paging while pages bring items.
        val count = (root["pagecount"] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
            ?: if (parsed.videos.isEmpty()) page else page + 1
        return parsed.copy(pageCount = count)
    }

    fun detail(text: String): Vod? = if (text.isBlank()) null else { obj(text); MacCmsParser.parseJson(text).videos.firstOrNull() }

    private fun obj(text: String): JsonObject = runCatching { json.parseToJsonElement(text.trim()) as JsonObject }
        .getOrElse { throw SpiderException("爬虫返回的不是 JSON：${text.take(80)}") }
}

/** Where a playerContent() result leads. */
sealed interface PlayTarget {
    val headers: Map<String, String>
    /** Play this url. */
    data class Direct(val url: String, override val headers: Map<String, String>) : PlayTarget
    /** Open this web page and sniff the video it loads. */
    data class Sniff(val url: String, override val headers: Map<String, String>) : PlayTarget
    /** Needs a 解析: try the JSON [parses] on [target], else sniff the first web parse (or [target] itself). */
    data class Parsed(val target: String, val parses: List<Parse>, override val headers: Map<String, String>) : PlayTarget
}

object PlayResolver {
    private val json = Json { isLenient = true; ignoreUnknownKeys = true }
    private val MEDIA = Regex("""\.(m3u8|mp4|mkv|flv|avi|mov|ts|webm|m4v)(\?|#|$)""", RegexOption.IGNORE_CASE)

    fun looksLikeMedia(url: String) = MEDIA.containsMatchIn(url) || url.startsWith("http://127.0.0.1")

    /** The parse flags: spiders are told which play lines are VIP sites that need a 解析. */
    fun vipFlags(parses: List<Parse>) = parses.flatMap { it.flags }.distinct()

    /**
     * `{parse, jx, url, header, playUrl}`: parse 0 → direct (playUrl is a prefix); parse 1 / jx 1 → needs a parse:
     * playUrl `json:` = a JSON parse, other playUrl = web parse, none = the config's parses for this [flag].
     * `proxy://` urls go to the local spider proxy at [proxyBase].
     */
    fun decide(text: String, flag: String, parses: List<Parse>, proxyBase: String): PlayTarget {
        val o = runCatching { json.parseToJsonElement(text.trim()) as JsonObject }.getOrNull()
            ?: throw SpiderException("播放接口返回的不是 JSON：${text.take(80)}")
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        fun i(k: String) = (o[k] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() } ?: 0
        val headers = headersOf(o["header"] ?: o["headers"])
        var url = s("url")
        if (url.isBlank()) throw SpiderException("播放接口没有返回地址")
        if (url.startsWith("proxy://")) url = proxyBase + "?" + url.removePrefix("proxy://")
        val playUrl = s("playUrl")
        val needsParse = i("parse") == 1 || i("jx") == 1
        return when {
            !needsParse -> PlayTarget.Direct(playUrl + url, headers)
            looksLikeMedia(url) -> PlayTarget.Direct(url, headers)
            playUrl.startsWith("json:") -> PlayTarget.Parsed(url, listOf(Parse("playUrl", 1, playUrl.removePrefix("json:"))), headers)
            playUrl.isNotEmpty() -> PlayTarget.Sniff(playUrl + url, headers)
            else -> PlayTarget.Parsed(url, parses.filter { it.flags.isEmpty() || flag in it.flags }.ifEmpty { parses }, headers)
        }
    }

    /** A JSON parse api answer → (url, headers), or null when it has no usable url. */
    fun parseApiResult(text: String): Pair<String, Map<String, String>>? {
        val o = runCatching { json.parseToJsonElement(text.trim()) as JsonObject }.getOrNull() ?: return null
        val data = o["data"] as? JsonObject
        val url = listOfNotNull(o, data).firstNotNullOfOrNull { (it["url"] as? JsonPrimitive)?.contentOrNull?.takeIf { u -> u.startsWith("http") } }
            ?: return null
        return url to headersOf(o["header"] ?: o["headers"] ?: data?.get("header"))
    }

    /** `header` is an object, or an object as JSON text. */
    fun headersOf(e: kotlinx.serialization.json.JsonElement?): Map<String, String> {
        val o = when (e) {
            is JsonObject -> e
            is JsonPrimitive -> e.contentOrNull?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            else -> null
        } ?: return emptyMap()
        return o.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
    }
}
