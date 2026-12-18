package com.muselee.harkplayer.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.w3c.dom.Element
import java.io.StringReader
import java.net.URLEncoder
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/** Builds request URLs for the standard 苹果CMS (MacCMS) collection API. */
object MacCmsApi {
    private fun join(api: String, query: String) = if (api.contains("?")) "$api&$query" else "$api?$query"
    fun classUrl(api: String) = join(api, "ac=list")
    fun listUrl(api: String, typeId: String?, page: Int) =
        join(api, "ac=detail&pg=$page" + (typeId?.let { "&t=$it" } ?: ""))
    fun searchUrl(api: String, keyword: String) = join(api, "ac=detail&wd=" + URLEncoder.encode(keyword, "UTF-8"))
    fun detailUrl(api: String, id: String) = join(api, "ac=detail&ids=$id")
}

object MacCmsParser {

    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    fun parse(body: String, xml: Boolean): VodPage = if (xml) parseXml(body) else parseJson(body)

    fun parseJson(body: String): VodPage {
        val root = try {
            json.parseToJsonElement(body.trim()) as JsonObject
        } catch (e: Exception) {
            throw SubscriptionException("接口返回的不是 JSON", e)
        }
        val categories = (root["class"] as? JsonArray).orEmpty().mapNotNull {
            val o = it as? JsonObject ?: return@mapNotNull null
            val id = o.str("type_id") ?: return@mapNotNull null
            Category(id, o.str("type_name") ?: id)
        }
        val videos = (root["list"] as? JsonArray).orEmpty().mapNotNull {
            val o = it as? JsonObject ?: return@mapNotNull null
            Vod(
                id = o.str("vod_id") ?: return@mapNotNull null,
                name = o.str("vod_name") ?: "",
                pic = o.str("vod_pic") ?: "",
                remarks = o.str("vod_remarks") ?: "",
                content = o.str("vod_content") ?: "",
                sources = parsePlay(o.str("vod_play_from") ?: "", o.str("vod_play_url") ?: ""),
                year = o.str("vod_year") ?: "",
                area = o.str("vod_area") ?: "",
                director = o.str("vod_director") ?: "",
                actor = o.str("vod_actor") ?: "",
                typeName = o.str("type_name") ?: "",
            )
        }
        val pageCount = root.str("pagecount")?.toIntOrNull() ?: 1
        return VodPage(categories, videos, pageCount, Filters.parseTvbox(root["filters"]))
    }

    fun parseXml(body: String): VodPage {
        val doc = try {
            DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(InputSource(StringReader(body.trim())))
        } catch (e: Exception) {
            throw SubscriptionException("接口返回的不是 XML", e)
        }
        val categories = doc.getElementsByTagName("ty").elements().map {
            Category(it.getAttribute("id"), it.textContent.trim())
        }
        val list = doc.getElementsByTagName("list").elements().firstOrNull()
        val pageCount = list?.getAttribute("pagecount")?.toIntOrNull() ?: 1
        val videos = doc.getElementsByTagName("video").elements().map { v ->
            val sources = v.getElementsByTagName("dd").elements().flatMap { dd ->
                parsePlay(dd.getAttribute("flag"), dd.textContent.trim())
            }
            Vod(
                id = v.child("id"),
                name = v.child("name"),
                pic = v.child("pic"),
                remarks = v.child("note"),
                content = v.child("des"),
                sources = sources,
                year = v.child("year"),
                area = v.child("area"),
                director = v.child("director"),
                actor = v.child("actor"),
                typeName = v.child("type"),
            )
        }
        return VodPage(categories, videos, pageCount)
    }

    /** "线路A$$$线路B" + "第1集$url#第2集$url$$$..." -> one PlaySource per line. */
    fun parsePlay(from: String, urls: String): List<PlaySource> {
        if (urls.isBlank()) return emptyList()
        val names = from.split("$$$")
        return urls.split("$$$").mapIndexedNotNull { i, group ->
            val episodes = group.split("#").filter { it.isNotBlank() }.mapIndexed { n, item ->
                val parts = item.split("$")
                if (parts.size >= 2) Episode(parts[0].ifBlank { "第${n + 1}集" }, parts[1].trim())
                else Episode("第${n + 1}集", parts[0].trim())
            }.filter { it.url.isNotEmpty() }
            if (episodes.isEmpty()) null
            else PlaySource(names.getOrNull(i)?.takeIf { it.isNotBlank() } ?: "线路${i + 1}", episodes)
        }
    }

    private fun org.w3c.dom.NodeList.elements(): List<Element> =
        (0 until length).mapNotNull { item(it) as? Element }

    private fun Element.child(tag: String): String =
        getElementsByTagName(tag).elements().firstOrNull()?.textContent?.trim() ?: ""

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonArray?.orEmpty() = this ?: emptyList()
}
