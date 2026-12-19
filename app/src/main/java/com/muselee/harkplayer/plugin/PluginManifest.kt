package com.muselee.harkplayer.plugin

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.net.URI
import java.security.MessageDigest
import java.util.Base64

/** Error with an idj1 error code (E_PARSE, E_PERMISSION, ...), thrown by the host or by a plugin via host.error. */
class PluginException(val code: String, message: String) : Exception(message) {
    override fun toString() = "$code：$message"
}

/** `a.com` (that host) or `*.a.com` (a.com and every subdomain). `*`, IPs and ports are rejected (idj1 §2). */
data class DomainRule(val suffix: String, val wildcard: Boolean) {
    fun matches(host: String): Boolean {
        val h = host.lowercase().trimEnd('.')
        return h == suffix || (wildcard && h.endsWith(".$suffix"))
    }

    companion object {
        private val NAME = Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$")
        fun parse(raw: String): DomainRule? {
            val s = raw.trim().lowercase()
            val wild = s.startsWith("*.")
            val d = if (wild) s.drop(2) else s
            // A name with no letter is an IP literal.
            if (!NAME.matches(d) || d.none { it.isLetter() }) return null
            return DomainRule(d, wild)
        }
    }
}

class DomainPolicy(val rules: List<DomainRule>) {
    fun allows(host: String) = rules.any { it.matches(host) }
}

data class PluginSetting(val key: String, val name: String, val type: String, val default: String, val options: List<String>)

data class CookieShare(val from: String, val to: List<String>, val names: List<String>)

data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val type: String,
    val adult: Boolean,
    val entry: String,
    val capabilities: List<String>,
    val http: DomainPolicy,
    val media: DomainPolicy,
    val storage: Boolean,
    val login: Boolean,
    val cloudflare: Boolean,
    val direct: Boolean,
    val cookieShare: List<CookieShare>,
    val loginUrl: String?,
    val settings: List<PluginSetting>,
    val integrity: Map<String, String>,
) {
    companion object {
        /** Types this app can browse and play; comic / novel / music are not supported. */
        val VIDEO_TYPES = setOf("video", "shortdrama", "live")

        fun parse(o: JsonObject): PluginManifest {
            fun req(k: String) = o.str(k) ?: throw PluginException("E_INSTALL", "manifest 缺少 $k")
            o.str("compat")?.let { if (it != "idj1") throw PluginException("E_INSTALL", "不支持的 compat：$it（只支持 idj1）") }
            val id = req("id")
            val type = req("type")
            if (type !in VIDEO_TYPES) throw PluginException("E_UNSUPPORTED", "插件类型 $type 暂不支持（只支持 video / shortdrama / live）")
            val perms = o["permissions"] as? JsonObject ?: JsonObject(emptyMap())
            fun rules(k: String): List<DomainRule> = (perms[k] as? JsonArray).strings().map {
                DomainRule.parse(it) ?: throw PluginException("E_INSTALL", "permissions.$k 里的域名不合法：$it")
            }
            val http = rules("http")
            if (http.isEmpty()) throw PluginException("E_INSTALL", "manifest 缺少 permissions.http")
            val media = rules("media").ifEmpty { http }
            val login = perms.bool("login")
            val share = (perms["cookieShare"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { r ->
                CookieShare(r.str("from").orEmpty(), (r["to"] as? JsonArray).strings(), (r["names"] as? JsonArray).strings())
            }
            val httpPolicy = DomainPolicy(http)
            share.forEach { r ->
                if (!login || (listOf(r.from) + r.to).any { d -> !httpPolicy.allows(d.removePrefix("*.")) })
                    throw PluginException("E_INSTALL", "cookieShare 的域名必须在 permissions.http 里，且需要 permissions.login")
            }
            val loginUrl = o.str("loginUrl")?.takeIf { u ->
                runCatching { URI(u) }.getOrNull()?.let { it.scheme == "https" && it.host != null && httpPolicy.allows(it.host) } == true
            }
            val settings = (o["settings"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { s ->
                val key = s.str("key") ?: return@mapNotNull null
                PluginSetting(key, s.str("name") ?: key, s.str("type") ?: "text", s.str("default").orEmpty(),
                    (s["options"] as? JsonArray).orEmpty().mapNotNull { e ->
                        // options may be plain strings or {value,name} objects
                        (e as? JsonPrimitive)?.contentOrNull ?: (e as? JsonObject)?.let { it.str("value") ?: it.str("id") ?: it.str("name") }
                    })
            }
            val integrity = ((o["integrity"] as? JsonObject)?.get("files") as? JsonObject).orEmpty()
                .mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }
            return PluginManifest(
                id = id, name = o.str("name") ?: id, version = o.str("version") ?: "0", type = type,
                adult = o.bool("adult"), entry = req("entry"),
                capabilities = (o["capabilities"] as? JsonArray).strings(),
                http = httpPolicy, media = DomainPolicy(media + http),
                storage = perms.bool("storage"), login = login, cloudflare = perms.bool("cloudflare"),
                direct = perms.str("proxy") == "direct", cookieShare = share, loginUrl = loginUrl,
                settings = settings, integrity = integrity,
            )
        }
    }
}

/** A plugin ready to run: manifest + entry script (single-file `.idjplugin` / `.pandaplugin` bundle). */
data class PluginBundle(val manifest: PluginManifest, val source: String, val raw: String)

/** One plugin listed in a subscription; [manifest] is absolute. */
data class PluginEntry(val id: String, val name: String, val manifest: String, val type: String?, val adult: Boolean, val version: String? = null)

/** MacCMS collection site listed in a subscription's `cms` array. */
data class CmsEntry(val name: String, val api: String, val adult: Boolean)

data class PluginSubscription(val name: String, val plugins: List<PluginEntry>, val cms: List<CmsEntry>)

object PluginFormat {
    val json = Json { isLenient = true; ignoreUnknownKeys = true }

    enum class Kind { SUBSCRIPTION, BUNDLE, MANIFEST, OTHER }

    fun detect(o: JsonObject): Kind = when {
        o["plugins"] is JsonArray -> Kind.SUBSCRIPTION
        o["manifest"] is JsonObject && o["files"] is JsonObject -> Kind.BUNDLE
        o["entry"] != null && o["permissions"] != null && o["id"] != null -> Kind.MANIFEST
        else -> Kind.OTHER
    }

    fun parseSubscription(o: JsonObject, baseUrl: String): PluginSubscription {
        val plugins = (o["plugins"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { e ->
            val m = e.str("manifest") ?: return@mapNotNull null
            PluginEntry(e.str("id") ?: m, e.str("name") ?: e.str("id") ?: m, resolve(baseUrl, m), e.str("type"), e.bool("adult"), e.str("version"))
        }
        val cms = (o["cms"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { e ->
            val api = e.str("api") ?: return@mapNotNull null
            CmsEntry(e.str("name") ?: api, resolve(baseUrl, api), e.bool("adult"))
        }
        return PluginSubscription(o.str("name") ?: "", plugins, cms)
    }

    /** Bundle text `{"manifest":{...},"files":{"main.js":"..."}}` → verified bundle. */
    fun parseBundle(text: String): PluginBundle {
        val o = runCatching { json.parseToJsonElement(text) as JsonObject }.getOrElse { throw PluginException("E_INSTALL", "插件包不是 JSON 对象") }
        val m = PluginManifest.parse(o["manifest"] as? JsonObject ?: throw PluginException("E_INSTALL", "插件包缺少 manifest"))
        val files = o["files"] as? JsonObject ?: throw PluginException("E_INSTALL", "插件包缺少 files")
        val src = (files[m.entry] as? JsonPrimitive)?.contentOrNull ?: throw PluginException("E_INSTALL", "插件包里没有入口文件 ${m.entry}")
        verifyIntegrity(m, m.entry, src)
        return PluginBundle(m, src, text)
    }

    /** A bare manifest.json + its entry script fetched next to it → bundle text. */
    fun bundleText(manifest: JsonObject, source: String): String =
        JsonObject(mapOf("manifest" to manifest, "files" to JsonObject(mapOf(manifest.str("entry").orEmpty() to JsonPrimitive(source))))).toString()

    /** `integrity.files[name] = "sha256-<base64>"` must match the file; no entry = unsigned (allowed, logged by the caller). */
    fun verifyIntegrity(m: PluginManifest, name: String, content: String) {
        val want = m.integrity[name] ?: return
        if (!want.startsWith("sha256-")) throw PluginException("E_INSTALL", "不支持的完整性算法：${want.substringBefore('-')}")
        val got = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(content.toByteArray(Charsets.UTF_8)))
        if (got != want.removePrefix("sha256-")) throw PluginException("E_INSTALL", "插件 ${m.id} 的 $name 完整性校验失败（文件被改动）")
    }

    fun resolve(base: String, url: String): String =
        if (url.startsWith("http://") || url.startsWith("https://")) url else runCatching { URI(base).resolve(url).toString() }.getOrDefault(url)
}

internal fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject.bool(k: String): Boolean = (this[k] as? JsonPrimitive)?.let { it.booleanOrNull ?: (it.contentOrNull == "true") } ?: false
internal fun JsonArray?.strings(): List<String> = orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
internal fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
internal fun JsonObject?.orEmpty(): Map<String, JsonElement> = this ?: emptyMap()
