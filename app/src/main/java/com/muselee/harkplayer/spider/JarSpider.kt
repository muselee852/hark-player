package com.muselee.harkplayer.spider

import com.github.catvod.crawler.Spider
import java.io.File
import java.lang.reflect.Method
import java.util.zip.ZipFile

/** A `csp_Name` site: one instance of `com.github.catvod.spider.Name` from the jar, behind [SpiderApi]. */
class JarSpider(private val spider: Spider, private val proxyMethod: Method?) : SpiderApi {
    override fun home(filter: Boolean): String = spider.homeContent(filter).orEmpty()
    override fun homeVod(): String = spider.homeVideoContent().orEmpty()
    override fun category(tid: String, pg: String, filter: Boolean, extend: Map<String, String>): String =
        spider.categoryContent(tid, pg, filter, HashMap(extend)).orEmpty()
    override fun detail(ids: List<String>): String = spider.detailContent(ids).orEmpty()
    override fun search(key: String, quick: Boolean, pg: String): String = spider.searchContent(key, quick, pg).orEmpty()
    override fun player(flag: String, id: String, vipFlags: List<String>): String = spider.playerContent(flag, id, vipFlags).orEmpty()

    /** Box-style jars answer in the spider's proxyLocal(); the rest in the jar's static `Proxy.proxy(Map)`. */
    override fun proxy(params: Map<String, String>): ProxyResponse? =
        ProxyResponse.fromArray(spider.proxyLocal(params)) ?: proxyMethod?.let { ProxyResponse.fromArray(it.invoke(null, params) as? Array<*>) }

    override fun destroy() { runCatching { spider.destroy() } }
}

/**
 * The `spider` jar of a config: `url`, `url;md5;hash` (reuse the cached file while its md5 matches) or
 * `img+url` (the jar is base64 after a `xxxxxxxx**` marker appended to an image). Pure parts live here so they can
 * be tested; loading the dex is in [Spiders].
 */
object JarSpec {
    data class Spec(val url: String, val md5: String, val img: Boolean)

    fun parse(spec: String): Spec {
        val img = spec.startsWith("img+")
        val body = spec.removePrefix("img+").trim()
        return Spec(body.substringBefore(";md5;").trim(), body.substringAfter(";md5;", "").trim(), img)
    }

    private val MARKER = Regex("[A-Za-z0]{8}\\*\\*")

    /** The jar hidden in an image: base64 after the first `[A-Za-z0]{8}**` marker. */
    fun extractFromImage(bytes: ByteArray): ByteArray {
        val text = String(bytes, Charsets.ISO_8859_1)
        val m = MARKER.find(text) ?: throw SpiderException("图片里没有找到 jar 数据（缺少 ** 标记）")
        val b64 = text.substring(m.range.last + 1).filter { it.isLetterOrDigit() || it == '+' || it == '/' || it == '=' }
        return runCatching { java.util.Base64.getDecoder().decode(b64) }.getOrElse { throw SpiderException("图片里的 jar 不是有效的 base64") }
    }

    /** Android can only load jars that carry classes.dex; a plain JVM jar (.class files) cannot be loaded. */
    fun hasDex(file: File): Boolean = runCatching { ZipFile(file).use { z -> z.getEntry("classes.dex") != null } }.getOrDefault(false)

    fun md5(file: File): String = java.security.MessageDigest.getInstance("MD5").let { d ->
        file.inputStream().use { s -> val buf = ByteArray(64 shl 10); while (true) { val n = s.read(buf); if (n < 0) break; d.update(buf, 0, n) } }
        d.digest().joinToString("") { "%02x".format(it) }
    }

    /** `csp_Name` → `com.github.catvod.spider.Name`. */
    fun className(api: String) = "com.github.catvod.spider." + api.removePrefix("csp_")

    /**
     * Returns the local jar file for [spec], downloading it unless a cached copy matches the md5 (an md5 that is
     * itself a url is fetched first). When the download fails an older cached copy is used.
     */
    fun file(spec: String, dir: File, fetchBytes: (String) -> ByteArray, log: (String) -> Unit): File {
        val s = parse(spec)
        if (!s.url.startsWith("http")) throw SpiderException("spider jar 地址不支持：${s.url.take(60)}（只支持 http/https）")
        val f = File(dir, CatHost.md5(s.url) + ".jar")
        val md5 = s.md5.let { if (it.startsWith("http")) runCatching { String(fetchBytes(it)).trim() }.getOrDefault("") else it }
        if (md5.isNotEmpty() && f.isFile && md5(f).equals(md5, true)) return f
        val bytes = try {
            fetchBytes(s.url).let { if (s.img) extractFromImage(it) else it }
        } catch (e: Exception) {
            if (f.isFile) { log("jar 下载失败（${e.message}），使用上次下载的 jar"); return f }
            throw SpiderException("jar 下载失败：${e.message}", e)
        }
        if (md5.isNotEmpty() && !CatHost.md5Bytes(bytes).equals(md5, true)) log("jar 的 md5 与配置不一致，仍然使用")
        dir.mkdirs()
        // Android refuses to load a writable dex file, so the cached jar is replaced, not rewritten.
        f.delete()
        f.writeBytes(bytes)
        return f
    }

    /** 一键更新插件: always re-downloads the jar; the cached copy is replaced only by a good (dex) jar. */
    fun refresh(spec: String, dir: File, fetchBytes: (String) -> ByteArray) {
        val s = parse(spec)
        if (!s.url.startsWith("http")) throw SpiderException("spider jar 地址不支持：${s.url.take(60)}")
        com.muselee.harkplayer.data.PluginUpdate.replaceIfOk(File(dir, CatHost.md5(s.url) + ".jar"),
            { fetchBytes(s.url).let { if (s.img) extractFromImage(it) else it } }, ::hasDex)
    }
}
