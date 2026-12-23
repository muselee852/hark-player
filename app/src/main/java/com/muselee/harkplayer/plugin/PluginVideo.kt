package com.muselee.harkplayer.plugin

import com.muselee.harkplayer.data.Category
import com.muselee.harkplayer.data.Episode
import com.muselee.harkplayer.data.PlaySource
import com.muselee.harkplayer.data.Vod
import com.muselee.harkplayer.data.VodPage
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** One playable stream from play() (idj1 §4). [unsupported]: declared stream features this app ignores. */
data class PluginStream(val name: String, val url: String, val format: String, val headers: Map<String, String>,
                        val expiresAt: Long?, val unsupported: List<String>,
                        /** Whole file size in bytes when the plugin knows it (PikPak does): the app then skips its own size check. */
                        val size: Long = -1,
                        /** CENC content key, 32 hex chars (红果短剧): the file is encrypted and only mpv (decryption_key) plays it. */
                        val key: String = "")

/** Maps idj1 video / shortdrama / live results onto the app's models. Pure: no I/O. */
object PluginVideo {
    /** home `{categories, items}` / category & search `{items, page, hasMore}`. */
    fun page(o: JsonObject, pluginId: String, page: Int): VodPage {
        val cats = objs(o["categories"]).mapNotNull { c ->
            val id = c.s("id"); val name = c.s("name")
            if (id.isEmpty() || name.isEmpty()) null else Category(id, name)
        }
        val more = (o["hasMore"] as? JsonPrimitive)?.contentOrNull == "true"
        val next = buildMap { o.s("nextOffset").takeIf { it.isNotEmpty() }?.let { put("offset", it) }; o.s("sessionId").takeIf { it.isNotEmpty() }?.let { put("sessionId", it) } }
        return VodPage(cats, items(o["items"], pluginId), if (more) page + 1 else page, next = next)
    }

    /** category() argument: `{id, page, filters}` plus the offset / sessionId the previous page returned. */
    fun categoryArgs(categoryId: String, page: Int, extend: Map<String, String>, next: Map<String, String>): Map<String, JsonElement> = buildMap {
        put("id", JsonPrimitive(categoryId))
        put("page", JsonPrimitive(page))
        put("filters", JsonObject(extend.mapValues { JsonPrimitive(it.value) }))
        next["offset"]?.let { o -> put("offset", o.toLongOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(o)) }
        next["sessionId"]?.let { put("sessionId", JsonPrimitive(it)) }
    }

    fun detail(o: JsonObject, pluginId: String, id: String, type: String, page: Int = 1): Vod {
        val sources = objs(o["lines"]).mapIndexedNotNull { li, line -> source(line.s("name").ifEmpty { "线路${li + 1}" }, line["episodes"]) }
            .ifEmpty { listOfNotNull(source("播放", o["episodes"])) }.toMutableList()
        val text = StringBuilder(o.s("desc"))
        val images = mutableListOf<String>()
        val blockVideos = mutableListOf<Episode>()
        objs(o["blocks"]).take(80).forEach { b ->
            when (b.s("type")) {
                "text" -> text.append(if (text.isEmpty()) "" else "\n\n").append(b.s("text").take(12_000))
                "image" -> url(b.s("url"))?.let { images += it }
                "video" -> url(b.s("url"))?.let { u ->
                    blockVideos += Episode(b.s("caption").ifEmpty { "视频${blockVideos.size + 1}" }, u, headers(b["headers"]), format = format(b.s("format"), u))
                }
            }
        }
        if (blockVideos.isNotEmpty()) sources += PlaySource("视频", blockVideos)
        val listMode = o.s("mode") == "list"
        val children = if (listMode) items(o["items"], pluginId).take(2000) else emptyList()
        // A live channel may have no detail episodes: the item itself is what play() takes.
        if (type == "live" && sources.isEmpty() && children.isEmpty()) sources += PlaySource("直播", listOf(Episode(o.s("title").ifEmpty { "播放" }, "", playId = id)))
        val more = listMode && (o["hasMore"] as? JsonPrimitive)?.contentOrNull == "true"
        return Vod(
            id = id, name = o.s("title"), pic = cover(o), content = text.toString(),
            sources = sources, pluginId = pluginId, picHeaders = headers(o["coverHeaders"]), children = children,
            nextPage = if (more) (o["nextPage"] as? JsonPrimitive)?.intOrNull ?: (page + 1) else null,
            nextCursor = if (more) o.s("nextCursor").ifEmpty { o.s("cursor") }.ifEmpty { null } else null,
            images = images, currentEpisodeId = o.s("currentEpisodeId"),
        )
    }

    /** play() result: `{streams:[...]}`; a bare `{url, format, headers}` is read as one stream. */
    fun streams(o: JsonObject): List<PluginStream> = (objs(o["streams"]).ifEmpty { listOf(o) }).mapNotNull { st ->
        val u = url(st.s("url")) ?: return@mapNotNull null
        PluginStream(st.s("name"), u, format(st.s("format"), u), headers(st["headers"]),
            (st["expiresAt"] as? JsonPrimitive)?.longOrNull,
            listOf("proxy", "hlsManifest", "hls", "key").filter { st[it] != null && st[it] !is kotlinx.serialization.json.JsonNull }
                .filterNot { it == "key" && contentKey(st) != null },
            st.s("size").toLongOrNull()?.takeIf { it > 0 } ?: -1,
            contentKey(st).orEmpty())
    }

    /** A plain 16-byte hex `key` (what 红果短剧 returns); any other shape stays unsupported. */
    private fun contentKey(st: JsonObject): String? = st.s("key").trim().lowercase().takeIf { Regex("[0-9a-f]{32}").matches(it) }

    /** Declared format, else guessed from the url; "m3u8" is "hls". */
    fun format(declared: String, url: String): String {
        val d = declared.lowercase().ifEmpty {
            val path = url.substringBefore('?').lowercase()
            when {
                path.endsWith(".m3u8") || url.contains(".m3u8?") -> "hls"
                else -> path.substringAfterLast('.', "").takeIf { it in setOf("mp4", "mkv", "flv", "ts", "webm", "mov", "avi", "m4v") } ?: "mp4"
            }
        }
        return if (d == "m3u8") "hls" else d
    }

    private fun source(name: String, eps: JsonElement?): PlaySource? {
        val list = objs(eps).mapIndexedNotNull { i, e -> e.s("id").takeIf { it.isNotEmpty() }?.let { Episode(e.s("name").ifEmpty { "第${i + 1}集" }, "", playId = it) } }
        return if (list.isEmpty()) null else PlaySource(name, list)
    }

    private fun items(v: JsonElement?, pluginId: String): List<Vod> = objs(v).mapNotNull { it ->
        val id = it.s("id"); val title = it.s("title")
        if (id.isEmpty() || title.isEmpty()) return@mapNotNull null
        Vod(id = id, name = title, pic = cover(it), remarks = it.s("remarks"), content = it.s("desc"),
            pluginId = pluginId, picHeaders = headers(it["coverHeaders"]))
    }.distinctBy { it.id }

    private fun headers(v: JsonElement?): Map<String, String> = (v as? JsonObject).orEmpty()
        .mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }
        .filter { (k, value) -> k.isNotBlank() && !k.equals("Host", true) && value.none { c -> c < ' ' } }

    private fun url(s: String) = s.takeIf { it.startsWith("https://") || it.startsWith("http://") }

    /** `cover`, marked for decryption when the plugin declares an aes `coverTransform` (encrypted image files). */
    private fun cover(o: JsonObject): String {
        val u = url(o.s("cover")).orEmpty()
        val t = o["coverTransform"] as? JsonObject ?: return u
        return com.muselee.harkplayer.ui.CoverImages.withAes(u, t.s("type"), t.s("mode"), t.s("key"), t.s("iv"))
    }
    private fun objs(v: JsonElement?): List<JsonObject> = (v as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
    private fun JsonObject.s(k: String): String = ((this[k] as? JsonPrimitive)?.contentOrNull ?: "").trim()
}
