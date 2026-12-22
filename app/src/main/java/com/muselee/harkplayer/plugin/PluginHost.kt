package com.muselee.harkplayer.plugin

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.nio.charset.Charset
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Native side of the idj1 `host.*` API for one plugin. The JS prelude calls [handle] with an op name and JSON
 * arguments and gets JSON text back; failures are [PluginException]s that become `Error`s with `.code` in JS.
 *
 * Network rules (idj1 §5): only `permissions.http` hosts, http/https on the default port, no IP literals, no hosts
 * resolving to private addresses, every redirect hop re-checked, ≤ [MAX_REQUESTS_PER_CALL] requests per call,
 * bodies ≤ 20 MB, the plugin's own cookie jar (+ declared cookieShare). Secret settings reach JS only as handles
 * that are swapped for the real value on the wire.
 */
class PluginHost(
    val manifest: PluginManifest,
    private val dir: File,
    private val settings: () -> Map<String, String>,
    val log: (String) -> Unit,
    client: OkHttpClient,
    private val isPrivate: (String) -> Boolean = ::resolvesToPrivate,
) {
    /** The request in flight ("GET host/path, 12s"), so a call timeout can say where it got stuck. */
    @Volatile private var inFlight: Pair<String, Long>? = null
    fun inFlight(): String? = inFlight?.let { (what, t) -> "$what（已 ${(System.currentTimeMillis() - t) / 1000}s）" }
    private val publicHosts = HashMap<String, Long>()
    private val baseClient = client.newBuilder().followRedirects(false).followSslRedirects(false).cookieJar(okhttp3.CookieJar.NO_COOKIES).build()
    private val directClient by lazy { baseClient.newBuilder().proxy(Proxy.NO_PROXY).build() }
    private var requests = 0
    private val nodes = HashMap<Int, Element>()
    private val cookiesFile = File(dir, "cookies.txt")
    private val cookies: MutableList<Cookie> = loadCookies()
    private val storageFile = File(dir, "storage.json")
    private val kv: MutableMap<String, JsonElement> by lazy {
        runCatching { (PluginFormat.json.parseToJsonElement(storageFile.readText()) as JsonObject).toMutableMap() }.getOrElse { LinkedHashMap() }
    }

    fun beginCall() { requests = 0 }
    fun endCall() = synchronized(nodes) { nodes.clear() }

    fun handle(op: String, argsJson: String): String {
        val a = runCatching { PluginFormat.json.parseToJsonElement(argsJson) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
        fun s(k: String) = a.text(k)
        return when (op) {
            "host.version" -> obj("app" to JsonPrimitive("hark-player"), "spec" to JsonPrimitive("idj1")).toString()
            "host.has" -> JsonPrimitive(s("cap") in CAPS).toString()
            "http.request" -> httpRequest(a).toString()
            "http.allowed" -> JsonPrimitive(runCatching { check(s("url")) }.isSuccess).toString()
            "cookie.get" -> { needLogin(); val url = check(secrets(s("url")))
                val found = jarFor(url)
                if (s("name").isNotEmpty()) q(found.firstOrNull { it.name == s("name") }?.value)
                else JsonObject(found.associate { it.name to JsonPrimitive(it.value) }).toString() }
            "cookie.set" -> { needLogin(); val url = check(secrets(s("url")))
                val c = Cookie.Builder().name(s("name")).value(secrets(s("value"))).domain(url.host).path("/")
                    .expiresAt(System.currentTimeMillis() + COOKIE_TTL).build()
                saveCookies(listOf(c)); "null" }
            "html.parse" -> keep(Jsoup.parse(s("text"), s("base"))).toString()
            "html.select" -> { val n = node(a)
                val found = try { if (a.flag("first")) listOfNotNull(n.selectFirst(s("q"))) else n.select(s("q")).toList() }
                    catch (e: Exception) { throw PluginException("E_PARSE", "CSS 选择器不合法：${s("q")}") }
                JsonArray(found.map { JsonPrimitive(keep(it)) }).toString() }
            "html.text" -> q(node(a).text())
            "html.html" -> q(node(a).html())
            "html.outer" -> q(node(a).outerHtml())
            "html.attr" -> { val n = node(a); val k = s("k"); q(if (k.startsWith("abs:")) n.absUrl(k.removePrefix("abs:")) else n.attr(k)) }
            "url.resolve" -> q(runCatching { URI(s("base")).resolve(s("rel").replace(" ", "%20")).toString() }.getOrDefault(s("rel")))
            "crypto.hash" -> q(encode(hash(s("alg"), decode(s("data"), a.text("in", "utf8"))), a.text("out", "hex")))
            "crypto.hmac" -> q(encode(hmac(s("alg"), decode(s("key"), a.text("keyEncoding", "utf8")), decode(s("data"), a.text("in", "utf8"))), a.text("out", "hex")))
            "crypto.aes" -> q(aes(a))
            "crypto.rsa" -> rsa(a)
            "crypto.random" -> q(ByteArray((a.num("n") ?: 16).coerceIn(1, 1024)).also { SecureRandom().nextBytes(it) }.let { encode(it, "hex") })
            "codec.convert" -> q(encode(decode(s("data"), a.text("from", "utf8")), a.text("to", "hex")))
            "codec.gunzip" -> q(String(GZIPInputStream(decode(s("data"), "base64").inputStream()).readBytes(), Charsets.UTF_8))
            "codec.unpack" -> q(unpackPacker(s("js")))
            "m3u8.parse" -> m3u8(s("text"), s("base")).toString()
            "storage.get" -> { needStorage(); synchronized(kv) { (kv[s("k")] ?: JsonNull).toString() } }
            "storage.set", "storage.remove" -> { needStorage(); storageSet(s("k"), if (op == "storage.remove") null else a["v"]); "null" }
            "settings.all" -> settingsForJs().toString()
            "log" -> { log(s("m").take(500)); "null" }
            else -> throw PluginException("E_UNSUPPORTED", "宿主不支持 $op")
        }
    }

    // ---- network ----

    /**
     * Throws E_PERMISSION unless [u] may be fetched by this plugin. The private-address DNS check is bounded by
     * [dnsTimeoutMs] (E_TIMEOUT): a blocking lookup behind a slow VPN/DNS must not eat the whole call budget.
     */
    fun check(u: String, dnsTimeoutMs: Long = DNS_TIMEOUT_MS): HttpUrl {
        val url = u.toHttpUrlOrNull() ?: throw PluginException("E_PERMISSION", "地址无效：${u.take(80)}")
        val host = url.host
        when {
            url.username.isNotEmpty() || url.password.isNotEmpty() -> throw PluginException("E_PERMISSION", "地址不能带账号密码")
            url.port != HttpUrl.defaultPort(url.scheme) -> throw PluginException("E_PERMISSION", "不允许非标准端口：$host:${url.port}")
            DomainRule.parse(host) == null -> throw PluginException("E_PERMISSION", "不允许直接访问 IP：$host")
            !manifest.http.allows(host) -> throw PluginException("E_PERMISSION", "域名未在 permissions.http 声明：$host")
            isPrivateBounded(host, dnsTimeoutMs) -> throw PluginException("E_PERMISSION", "$host 解析到本机/内网地址，已拦截")
        }
        return url
    }

    private fun isPrivateBounded(host: String, timeoutMs: Long): Boolean {
        synchronized(publicHosts) { publicHosts[host]?.let { if (System.currentTimeMillis() - it < DNS_CACHE_MS) return false } }
        val started = System.currentTimeMillis()
        val f = DNS_POOL.submit(java.util.concurrent.Callable { isPrivate(host) })
        val private = try { f.get(timeoutMs, TimeUnit.MILLISECONDS) }
        catch (e: java.util.concurrent.TimeoutException) {
            f.cancel(true)
            log("✕ 解析域名 $host 超过 ${timeoutMs}ms（VPN/DNS 太慢？）")
            throw PluginException("E_TIMEOUT", "解析域名 $host 超过 ${timeoutMs / 1000}s（VPN/DNS 太慢？）")
        }
        val ms = System.currentTimeMillis() - started
        if (ms > 1000) log("解析域名 $host 用了 ${ms}ms")
        if (!private) synchronized(publicHosts) { publicHosts[host] = System.currentTimeMillis() }
        return private
    }

    private fun httpRequest(a: JsonObject): JsonObject {
        if (++requests > MAX_REQUESTS_PER_CALL) throw PluginException("E_RATE_LIMIT", "单次调用最多 $MAX_REQUESTS_PER_CALL 个请求")
        val timeoutMs = (a.num("timeout") ?: MAX_TIMEOUT_MS).toLong().coerceIn(1_000, MAX_TIMEOUT_MS.toLong())
        var url = secrets(a.text("url")).let { raw ->
            raw.toHttpUrlOrNull()?.let { inFlight = "解析 ${it.host}" to System.currentTimeMillis() }
            try { check(raw, timeoutMs) } finally { inFlight = null }
        }
        var method = a.text("method", "GET").uppercase()
        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = DEFAULT_UA
        (a["headers"] as? JsonObject)?.forEach { (k, v) ->
            if (k.lowercase() !in FORBIDDEN_HEADERS) headers[k] = secrets((v as? JsonPrimitive)?.contentOrNull.orEmpty())
        }
        var contentType = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
        var body: ByteArray? = (a["body"]?.takeIf { it !is JsonNull } ?: a["data"]?.takeIf { it !is JsonNull })?.let { b ->
            val str = (b as? JsonPrimitive)?.takeIf { it.isString }?.content
            when (a.text("bodyType", if (str != null) "text" else "json")) {
                "json" -> { if (contentType == null) contentType = "application/json"; secrets(b.toString()).toByteArray() }
                "form" -> { if (contentType == null) contentType = "application/x-www-form-urlencoded"
                    (b as? JsonObject).orEmpty().entries.joinToString("&") { (k, v) -> urlEnc(k) + "=" + urlEnc(secrets((v as? JsonPrimitive)?.contentOrNull ?: v.toString())) }.toByteArray() }
                "base64" -> decode(str.orEmpty(), "base64")
                else -> secrets(str ?: b.toString()).toByteArray()
            }
        }
        val direct = (a["direct"] as? JsonPrimitive)?.booleanOrNull ?: manifest.direct
        val client = (if (direct) directClient else baseClient).newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build()
        val follow = a.text("redirect", "follow") != "manual"
        var hops = 0
        while (true) {
            val started = System.currentTimeMillis()
            val what = "$method ${url.host}${url.encodedPath}"
            log("→ $what")
            inFlight = what to started
            val rb = Request.Builder().url(url)
            headers.forEach { (k, v) -> if (!k.equals("Cookie", true)) rb.header(k, v) }
            cookieHeader(url, headers.entries.firstOrNull { it.key.equals("Cookie", true) }?.value)?.let { rb.header("Cookie", it) }
            val needsBody = method in setOf("POST", "PUT", "PATCH", "DELETE")
            rb.method(method, if (body != null || needsBody) (body ?: ByteArray(0)).toRequestBody(contentType?.toMediaTypeOrNull()) else null)
            val (code, hdrs, bytes) = try {
                // A broken connection setup (TLS handshake / connect) is tried once more at once
                // instead of failing the whole open with raw error text (log 12-22).
                val call = { client.newCall(rb.build()).execute() }
                val resp = try { call() } catch (e: IOException) {
                    // Only failures before the request went out (a POST must never be sent twice).
                    if (e is InterruptedIOException || !(e is javax.net.ssl.SSLHandshakeException || e is java.net.ConnectException)) throw e
                    log("↻ $what 连接没建好，马上重试一次：${e.message}")
                    call()
                }
                resp.use { r ->
                    saveCookies(Cookie.parseAll(url, r.headers))
                    val data = readCapped(r.body.byteStream(), MAX_BODY + 1)
                    if (data.size > MAX_BODY) throw PluginException("E_NETWORK", "响应超过 20MB")
                    Triple(r.code, r.headers.toMultimap().mapKeys { it.key.lowercase() }.mapValues { it.value.joinToString(", ") }, data)
                }
            } catch (e: InterruptedIOException) {
                log("✕ $what 超时 ${System.currentTimeMillis() - started}ms（上限 ${timeoutMs}ms）")
                throw PluginException("E_TIMEOUT", "$what 超过 ${timeoutMs / 1000}s 没有响应")
            } catch (e: IOException) {
                log("✕ $what ${System.currentTimeMillis() - started}ms：${e.message}")
                throw PluginException("E_NETWORK", "${url.host}：${e.message}")
            } finally { inFlight = null }
            log("$code $what ${bytes.size}B ${System.currentTimeMillis() - started}ms")
            val location = hdrs["location"]
            if (follow && code in 300..399 && location != null && hops < 10) {
                val next = url.resolve(location) ?: throw PluginException("E_NETWORK", "跳转地址无效")
                url = try { check(next.toString(), timeoutMs) } catch (e: PluginException) { log("✕ 跳转被拦截：${next.host}"); throw e }
                hops++
                if (code == 303 || ((code == 301 || code == 302) && method == "POST")) { method = "GET"; body = null }
                continue
            }
            val text = String(bytes, charsetOf(hdrs["content-type"]))
            if (a.text("cloudflare") != "off" && (code == 403 || code == 503) &&
                (hdrs.containsKey("cf-mitigated") || (hdrs["server"].orEmpty().contains("cloudflare", true) && text.contains("Just a moment")))) {
                log("✕ ${url.host} 触发 Cloudflare 验证；本 App 不支持后台过验证")
                throw PluginException("E_CF_REQUIRED", "${url.host} 需要 Cloudflare 验证，本 App 暂不支持")
            }
            val out: JsonElement = when (a.text("responseType", "text")) {
                "base64" -> JsonPrimitive(encode(bytes, "base64"))
                "json" -> runCatching { PluginFormat.json.parseToJsonElement(text) }.getOrDefault(JsonNull)
                else -> JsonPrimitive(text)
            }
            return obj("status" to JsonPrimitive(code), "ok" to JsonPrimitive(code in 200..299), "url" to JsonPrimitive(url.toString()),
                "headers" to JsonObject(hdrs.mapValues { JsonPrimitive(it.value) }), "body" to out)
        }
    }

    // ---- cookies: plugin-private jar, persisted only for plugins with permissions.login ----

    private fun jarFor(url: HttpUrl): List<Cookie> = synchronized(cookies) {
        val now = System.currentTimeMillis()
        val own = cookies.filter { it.expiresAt > now && it.matches(url) }
        val names = own.map { it.name }.toMutableSet()
        val shared = manifest.cookieShare.filter { r -> url.isHttps && r.to.any { DomainRule.parse(it)?.matches(url.host) == true } }
            .flatMap { r -> cookies.filter { c -> c.expiresAt > now && c.name in r.names && DomainRule.parse(r.from)?.matches(c.domain) == true } }
            .filter { names.add(it.name) }
        own + shared
    }

    private fun cookieHeader(url: HttpUrl, explicit: String?): String? {
        val jar = jarFor(url).joinToString("; ") { "${it.name}=${it.value}" }
        return listOf(explicit.orEmpty(), jar).filter { it.isNotBlank() }.joinToString("; ").ifEmpty { null }
    }

    private fun saveCookies(incoming: List<Cookie>) {
        if (incoming.isEmpty()) return
        synchronized(cookies) {
            incoming.forEach { c -> cookies.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }; cookies += c }
            if (manifest.login) runCatching { dir.mkdirs(); cookiesFile.writeText(cookies.joinToString("\n") { cookieLine(it) }) }
        }
    }

    /** Cookies from the login WebView (`name=v; name2=v2` for [url]) go into this plugin's jar. */
    fun importCookies(url: String, header: String) {
        val u = url.toHttpUrlOrNull() ?: return
        saveCookies(header.split(';').mapNotNull { p ->
            val i = p.indexOf('='); if (i <= 0) return@mapNotNull null
            runCatching { Cookie.Builder().name(p.substring(0, i).trim()).value(p.substring(i + 1).trim()).hostOnlyDomain(u.host).path("/")
                .expiresAt(System.currentTimeMillis() + COOKIE_TTL).build() }.getOrNull()
        })
    }

    fun clearCookies() = synchronized(cookies) { cookies.clear(); cookiesFile.delete() }

    fun hasCookies() = synchronized(cookies) { cookies.any { it.expiresAt > System.currentTimeMillis() } }

    private fun cookieLine(c: Cookie) = listOf(c.name, c.value, c.domain, c.path, c.expiresAt, c.hostOnly, c.secure).joinToString("\t")

    private fun loadCookies(): MutableList<Cookie> = runCatching {
        cookiesFile.readLines().mapNotNull { l ->
            val p = l.split('\t'); if (p.size < 7) return@mapNotNull null
            val b = Cookie.Builder().name(p[0]).value(p[1]).path(p[3]).expiresAt(p[4].toLong())
            if (p[5].toBoolean()) b.hostOnlyDomain(p[2]) else b.domain(p[2])
            if (p[6].toBoolean()) b.secure()
            runCatching { b.build() }.getOrNull()
        }.toMutableList()
    }.getOrElse { mutableListOf() }

    // ---- settings / storage ----

    private fun settingsForJs(): JsonObject {
        val values = settings()
        return JsonObject(manifest.settings.associate { st ->
            val v = values[st.key] ?: st.default
            st.key to JsonPrimitive(if (st.type == "secret" && v.isNotEmpty()) "$SECRET${st.key}@@" else v)
        })
    }

    private fun secrets(s: String): String {
        if (!s.contains(SECRET)) return s
        var r = s
        val values = settings()
        manifest.settings.filter { it.type == "secret" }.forEach { r = r.replace("$SECRET${it.key}@@", values[it.key].orEmpty()) }
        return r
    }

    private fun storageSet(k: String, v: JsonElement?) = synchronized(kv) {
        val prev = kv[k]
        if (v == null || v is JsonNull) kv.remove(k) else kv[k] = v
        val text = JsonObject(kv).toString()
        if (text.toByteArray().size > STORAGE_LIMIT) {
            if (prev == null) kv.remove(k) else kv[k] = prev
            throw PluginException("E_STORAGE_FULL", "插件存储超过 1MB")
        }
        dir.mkdirs(); storageFile.writeText(text)
    }

    private fun needStorage() { if (!manifest.storage) throw PluginException("E_PERMISSION", "manifest 没有声明 permissions.storage") }
    private fun needLogin() { if (!manifest.login) throw PluginException("E_PERMISSION", "manifest 没有声明 permissions.login") }

    // ---- html nodes live for one call ----

    private fun keep(e: Element): Int = synchronized(nodes) {
        if (nodes.size >= MAX_NODES) throw PluginException("E_INTERNAL", "HTML 节点过多")
        val id = nodes.size + 1; nodes[id] = e; id
    }
    private fun node(a: JsonObject) = synchronized(nodes) { nodes[a.num("id") ?: 0] } ?: throw PluginException("E_INTERNAL", "HTML 节点已失效")

    // ---- crypto ----

    private fun aes(a: JsonObject): String {
        val encrypt = a.text("op") == "encrypt"
        val keyEnc = a.text("keyEncoding", "utf8")
        val key = decode(a.text("key"), keyEnc)
        if (key.size !in setOf(16, 24, 32)) throw PluginException("E_INTERNAL", "AES key 必须是 16/24/32 字节")
        val iv = a.text("iv").takeIf { it.isNotEmpty() }?.let { decode(it, a.text("ivEncoding", keyEnc)) }
        val data = decode(a.text("data"), a.text("in", if (encrypt) "utf8" else "base64"))
        val pad = if (a.text("padding", "pkcs7") == "none") "NoPadding" else "PKCS5Padding"
        val mode = Cipher.ENCRYPT_MODE.takeIf { encrypt } ?: Cipher.DECRYPT_MODE
        val k = SecretKeySpec(key, "AES")
        val out = try {
            when (a.text("mode", "cbc").lowercase()) {
                "ecb" -> Cipher.getInstance("AES/ECB/$pad").apply { init(mode, k) }
                "cbc" -> Cipher.getInstance("AES/CBC/$pad").apply { init(mode, k, IvParameterSpec(iv ?: ByteArray(16))) }
                "ctr" -> Cipher.getInstance("AES/CTR/NoPadding").apply { init(mode, k, IvParameterSpec(iv ?: ByteArray(16))) }
                "gcm" -> Cipher.getInstance("AES/GCM/NoPadding").apply {
                    init(mode, k, GCMParameterSpec(128, iv ?: throw PluginException("E_INTERNAL", "GCM 需要 iv")))
                    a.text("aad").takeIf { it.isNotEmpty() }?.let { updateAAD(decode(it, a.text("aadEncoding", keyEnc))) }
                }
                else -> throw PluginException("E_UNSUPPORTED", "不支持的 AES 模式 ${a.text("mode")}")
            }.doFinal(data)
        } catch (e: PluginException) { throw e } catch (e: Exception) { throw PluginException("E_INTERNAL", "AES 失败：${e.message}") }
        return encode(out, a.text("out", if (encrypt) "base64" else "utf8"))
    }

    private fun rsa(a: JsonObject): String {
        val pem = a.text("publicKeyPem").lines().filterNot { it.startsWith("-----") }.joinToString("")
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(decode(pem, "base64")))
        val data = decode(a.text("data"), a.text("in", "utf8"))
        if (a.text("op") == "verify") {
            val alg = when (a.text("hash", "sha256")) { "sha1" -> "SHA1withRSA"; "sha512" -> "SHA512withRSA"; else -> "SHA256withRSA" }
            return JsonPrimitive(java.security.Signature.getInstance(alg).run { initVerify(key); update(data); verify(decode(a.text("signature"), "base64")) }).toString()
        }
        val c = Cipher.getInstance(if (a.text("padding") == "oaep") "RSA/ECB/OAEPWithSHA-1AndMGF1Padding" else "RSA/ECB/PKCS1Padding")
        c.init(Cipher.ENCRYPT_MODE, key)
        return q(encode(c.doFinal(data), a.text("out", "base64")))
    }

    companion object {
        const val MAX_REQUESTS_PER_CALL = 60
        /** Per-request cap (and default) so one slow request cannot use up the 30 s call budget. */
        const val MAX_TIMEOUT_MS = 15_000
        private const val DNS_TIMEOUT_MS = 5_000L
        private const val DNS_CACHE_MS = 5 * 60_000L
        private val DNS_POOL = java.util.concurrent.Executors.newCachedThreadPool { r -> Thread(r, "plugin-dns").apply { isDaemon = true } }
        const val MAX_BODY = 20 shl 20
        const val STORAGE_LIMIT = 1 shl 20
        private const val MAX_NODES = 200_000
        private const val SECRET = "@@secret:"
        private const val COOKIE_TTL = 30L * 24 * 3600_000
        const val DEFAULT_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
        private val FORBIDDEN_HEADERS = setOf("host", "content-length", "connection", "transfer-encoding", "te", "upgrade",
            "keep-alive", "proxy-authorization", "proxy-connection", "cookie2")
        private val CAPS = setOf("http", "http.direct", "cookie", "cookieShare", "html", "url", "crypto.hash", "crypto.hmac",
            "crypto.aes", "crypto.rsa", "codec", "m3u8", "storage", "settings", "log")

        fun resolvesToPrivate(host: String): Boolean = try { isPrivateSet(InetAddress.getAllByName(host).toList()) }
        catch (_: Exception) { false } // unresolvable: the request itself fails with E_NETWORK

        /**
         * True when any address is local/private. A unique-local IPv6 (fc00::/7) next to a public address is
         * ignored: VPN apps in fake-IP mode (Clash, sing-box) answer 198.18.x.x plus an fc00:: companion.
         */
        fun isPrivateSet(addrs: List<InetAddress>): Boolean {
            fun ula(a: InetAddress) = a is Inet6Address && (a.address[0].toInt() and 0xfe) == 0xfc
            fun local(a: InetAddress) = a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress || a.isAnyLocalAddress ||
                a.isMulticastAddress || ula(a) || (a.address.size == 4 && a.address[0].toInt() == 100 && (a.address[1].toInt() and 0xc0) == 64)
            val hasPublic = addrs.any { !local(it) }
            return addrs.any { local(it) && !(hasPublic && ula(it)) }
        }

        private fun obj(vararg p: Pair<String, JsonElement>) = JsonObject(mapOf(*p))
        private fun q(s: String?) = (s?.let { JsonPrimitive(it) } ?: JsonNull).toString()
        private fun urlEnc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

        private fun readCapped(s: InputStream, cap: Int): ByteArray {
            val out = ByteArrayOutputStream(); val buf = ByteArray(64 shl 10)
            while (out.size() < cap) { val n = s.read(buf, 0, minOf(buf.size, cap - out.size())); if (n < 0) break; out.write(buf, 0, n) }
            return out.toByteArray()
        }

        private fun charsetOf(contentType: String?): Charset {
            val name = contentType?.substringAfter("charset=", "")?.substringBefore(';')?.trim()?.trim('"').orEmpty()
            return runCatching { if (name.equals("gb2312", true) || name.equals("gbk", true)) Charset.forName("GB18030") else Charset.forName(name) }
                .getOrDefault(Charsets.UTF_8)
        }

        fun decode(s: String, enc: String): ByteArray = when (enc.lowercase()) {
            "utf8", "utf-8", "text" -> s.toByteArray(Charsets.UTF_8)
            "latin1" -> s.toByteArray(Charsets.ISO_8859_1)
            "hex" -> runCatching { ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }
                .getOrElse { throw PluginException("E_INTERNAL", "hex 不合法") }
            "base64" -> runCatching {
                val t = s.trim().replace('-', '+').replace('_', '/').replace("\n", "")
                Base64.getDecoder().decode(t + "=".repeat((4 - t.length % 4) % 4))
            }.getOrElse { throw PluginException("E_INTERNAL", "base64 不合法") }
            else -> throw PluginException("E_UNSUPPORTED", "不支持的编码 $enc")
        }

        fun encode(d: ByteArray, enc: String): String = when (enc.lowercase()) {
            "utf8", "utf-8", "text" -> String(d, Charsets.UTF_8)
            "latin1" -> String(d, Charsets.ISO_8859_1)
            "hex" -> d.joinToString("") { "%02x".format(it) }
            "base64" -> Base64.getEncoder().encodeToString(d)
            else -> throw PluginException("E_UNSUPPORTED", "不支持的编码 $enc")
        }

        fun hash(alg: String, d: ByteArray): ByteArray = MessageDigest.getInstance(when (alg.lowercase()) {
            "md5" -> "MD5"; "sha1" -> "SHA-1"; "sha256" -> "SHA-256"; "sha384" -> "SHA-384"; "sha512" -> "SHA-512"
            else -> throw PluginException("E_UNSUPPORTED", "不支持的哈希 $alg")
        }).digest(d)

        fun hmac(alg: String, key: ByteArray, d: ByteArray): ByteArray {
            val name = when (alg.lowercase()) { "md5" -> "HmacMD5"; "sha1" -> "HmacSHA1"; "sha256" -> "HmacSHA256"; "sha512" -> "HmacSHA512"
                else -> throw PluginException("E_UNSUPPORTED", "不支持的 HMAC $alg") }
            return Mac.getInstance(name).apply { init(SecretKeySpec(key, name)) }.doFinal(d)
        }

        /** Playlist → {variants:[{url,bandwidth,resolution,name}], segments:[{url,duration}], key?}, urls made absolute. */
        fun m3u8(text: String, base: String): JsonObject {
            fun abs(u: String) = if (base.isEmpty()) u else runCatching { URI(base).resolve(u.replace(" ", "%20")).toString() }.getOrDefault(u)
            fun attrs(s: String) = Regex("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)").findAll(s).associate { it.groupValues[1] to it.groupValues[2].trim('"') }
            val variants = mutableListOf<JsonElement>(); val segments = mutableListOf<JsonElement>()
            var key: JsonObject? = null; var inf: Map<String, String>? = null; var dur = 0.0
            text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
                when {
                    line.startsWith("#EXT-X-STREAM-INF:") -> inf = attrs(line.substringAfter(':'))
                    line.startsWith("#EXTINF:") -> dur = line.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: 0.0
                    line.startsWith("#EXT-X-KEY:") -> attrs(line.substringAfter(':')).let { k ->
                        key = obj("method" to JsonPrimitive(k["METHOD"].orEmpty()), "uri" to JsonPrimitive(k["URI"]?.let(::abs).orEmpty()), "iv" to JsonPrimitive(k["IV"].orEmpty())) }
                    line.startsWith("#") -> Unit
                    inf != null -> { val v = inf!!; inf = null
                        variants += obj("url" to JsonPrimitive(abs(line)), "bandwidth" to JsonPrimitive(v["BANDWIDTH"]?.toIntOrNull() ?: 0),
                            "resolution" to JsonPrimitive(v["RESOLUTION"].orEmpty()), "name" to JsonPrimitive(v["NAME"].orEmpty())) }
                    else -> { segments += obj("url" to JsonPrimitive(abs(line)), "duration" to JsonPrimitive(dur)); dur = 0.0 }
                }
            }
            val m = mutableMapOf<String, JsonElement>("variants" to JsonArray(variants), "segments" to JsonArray(segments))
            key?.let { m["key"] = it }
            return JsonObject(m)
        }

        /** Dean Edwards `eval(function(p,a,c,k,e,d)…)` packer, undone by string substitution (never executed). */
        fun unpackPacker(js: String): String? {
            val m = Regex("""\}\('(.*)',\s*(\d+),\s*(\d+),\s*'(.*?)'\.split\('\|'\)""", RegexOption.DOT_MATCHES_ALL).find(js) ?: return null
            val radix = m.groupValues[2].toInt(); val count = m.groupValues[3].toInt()
            if (radix !in 2..62 || count > 200_000) return null
            val words = m.groupValues[4].split("|")
            val digits = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
            fun word(n: Int): String { var x = n; val sb = StringBuilder(); do { sb.insert(0, digits[x % radix]); x /= radix } while (x > 0); return sb.toString() }
            val dict = (0 until count).associate { i -> word(i) to words.getOrNull(i).orEmpty().ifEmpty { word(i) } }
            return Regex("\\b\\w+\\b").replace(m.groupValues[1]) { dict[it.value] ?: it.value }.replace("\\'", "'")
        }
    }
}

private fun JsonObject.text(k: String, default: String = ""): String = (this[k] as? JsonPrimitive)?.contentOrNull ?: default
private fun JsonObject.num(k: String): Int? = (this[k] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toInt() }
private fun JsonObject.flag(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
