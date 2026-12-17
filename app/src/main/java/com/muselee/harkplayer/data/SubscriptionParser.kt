package com.muselee.harkplayer.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.net.URI
import java.util.Base64

/** Reads TVBox / 影视仓 style ".json" subscriptions: plain JSON with // comments, or base64 of it. */
object SubscriptionParser {

    private val json = Json { isLenient = true; ignoreUnknownKeys = true; allowTrailingComma = true }

    fun parse(raw: String, baseUrl: String?): SubscriptionConfig {
        val text = decode(raw.trim().removePrefix("\uFEFF"))
        val root = try {
            json.parseToJsonElement(stripComments(text)) as? JsonObject
        } catch (e: Exception) {
            throw SubscriptionException("订阅内容不是有效的 JSON", e)
        } ?: throw SubscriptionException("订阅内容不是 JSON 对象")

        val spider = root.str("spider")?.let { resolveJar(baseUrl, it) }.orEmpty()
        val sites = (root["sites"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val api = o.str("api") ?: return@mapNotNull null
            val type = o.int("type") ?: 1
            Site(
                key = o.str("key") ?: api,
                name = o.str("name") ?: o.str("key") ?: api,
                type = type,
                // `csp_Name` is a class in the jar, not a path.
                api = if (type == 3 && api.startsWith("csp_")) api else resolve(baseUrl, api),
                searchable = (o.int("searchable") ?: 1) != 0,
                ext = readExt(o["ext"], baseUrl),
                jar = o.str("jar")?.let { resolveJar(baseUrl, it) } ?: spider,
            )
        }
        val lives = (root["lives"] as? JsonArray).orEmpty().flatMap { el -> readLive(el as? JsonObject, baseUrl) }
        val parses = (root["parses"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val url = o.str("url") ?: return@mapNotNull null
            val ext = o["ext"] as? JsonObject
            Parse(o.str("name") ?: url, o.int("type") ?: 0, url,
                (ext?.get("flag") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                (ext?.get("header") as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }?.toMap().orEmpty())
        }
        // Multi-repo lists: {"urls":[{name,url}]} or {"storeHouse":[{sourceName,sourceUrl}]}.
        val choices = (root["urls"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val url = o.str("url") ?: return@mapNotNull null
            SubChoice(o.str("name") ?: url, resolve(baseUrl, url), baseUrl.orEmpty())
        } + (root["storeHouse"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val url = o.str("sourceUrl") ?: return@mapNotNull null
            SubChoice(o.str("sourceName") ?: url, resolve(baseUrl, url), baseUrl.orEmpty())
        }
        return SubscriptionConfig(sites, lives, parses, choices)
    }

    /** `ext` is text (often a url to a rule file) or an object, kept as JSON text. Relative paths resolve like `api`. */
    private fun readExt(e: JsonElement?, baseUrl: String?): String = when (e) {
        null, is kotlinx.serialization.json.JsonNull -> ""
        is JsonPrimitive -> e.contentOrNull.orEmpty().let { if (it.startsWith("./") || it.startsWith("../")) resolve(baseUrl, it) else it }
        else -> e.toString()
    }

    /** `url;md5;hash`, `img+url`: only the url part is resolved, the markers are kept. */
    private fun resolveJar(baseUrl: String?, spec: String): String {
        val img = spec.startsWith("img+")
        val body = spec.removePrefix("img+")
        val url = body.substringBefore(";md5;")
        val rest = body.substring(url.length)
        return (if (img) "img+" else "") + resolve(baseUrl, url) + rest
    }

    private fun readLive(o: JsonObject?, baseUrl: String?): List<LiveSource> {
        if (o == null) return emptyList()
        o.str("url")?.let { return listOf(LiveSource(o.str("name") ?: "直播", resolve(baseUrl, it))) }
        // Old format: {"group": ..., "channels": [{"name":..., "urls":["proxy://...&ext=<base64 url>"]}]}
        val channels = o["channels"] as? JsonArray ?: return emptyList()
        return channels.mapNotNull { ch ->
            val c = ch as? JsonObject ?: return@mapNotNull null
            val first = (c["urls"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }
                ?: return@mapNotNull null
            LiveSource(c.str("name") ?: "直播", resolve(baseUrl, unwrapProxy(first)))
        }
    }

    private fun unwrapProxy(url: String): String {
        if (!url.startsWith("proxy://")) return url
        val ext = url.substringAfter("ext=", "").substringBefore("&")
        if (ext.isEmpty()) return url
        return runCatching { String(Base64.getDecoder().decode(ext)) }.getOrDefault(url)
    }

    private fun decode(text: String): String {
        if (text.startsWith("{") || text.startsWith("//") || text.startsWith("/*")) return text
        val payload = if (text.contains("**")) text.substringAfterLast("**") else text
        val decoded = runCatching {
            String(Base64.getMimeDecoder().decode(payload.trim()), Charsets.UTF_8).trim().removePrefix("\uFEFF")
        }.getOrNull()
        return if (decoded != null && (decoded.startsWith("{") || decoded.startsWith("//"))) decoded else text
    }

    /** Removes // line comments and /* */ blocks that are outside string literals. */
    internal fun stripComments(src: String): String {
        val out = StringBuilder(src.length)
        var i = 0
        var inString = false
        while (i < src.length) {
            val c = src[i]
            if (inString) {
                out.append(c)
                if (c == '\\' && i + 1 < src.length) { out.append(src[i + 1]); i += 2; continue }
                if (c == '"') inString = false
                i++
                continue
            }
            when {
                c == '"' -> { inString = true; out.append(c); i++ }
                c == '/' && i + 1 < src.length && src[i + 1] == '/' -> {
                    while (i < src.length && src[i] != '\n') i++
                }
                c == '/' && i + 1 < src.length && src[i + 1] == '*' -> {
                    val end = src.indexOf("*/", i + 2)
                    i = if (end < 0) src.length else end + 2
                }
                else -> { out.append(c); i++ }
            }
        }
        return out.toString()
    }

    private fun resolve(base: String?, url: String): String {
        if (base == null || url.startsWith("http://") || url.startsWith("https://")) return url
        return runCatching { URI(base).resolve(url).toString() }.getOrDefault(url)
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int? {
        val p = this[key] as? JsonPrimitive ?: return null
        return p.intOrNull ?: p.contentOrNull?.toIntOrNull()
    }

    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
}
