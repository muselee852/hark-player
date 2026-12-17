package com.muselee.harkplayer.spider

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.nio.charset.Charset
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Native side of the classic catvod / drpy JS globals (`req`, `local`, `pdfh`/`pdfa`/`pd`, `joinUrl`, `md5X`, `aesX`,
 * `rsaX`): one op name + JSON args in, JSON text out. Unlike idj1 plugins these spiders get the open network,
 * as in every TVBox app. [dir]: where `local` storage lives.
 */
class CatHost(
    private val client: OkHttpClient,
    private val dir: File,
    val log: (String) -> Unit,
    private val proxyUrl: () -> String = { "http://127.0.0.1:9978/proxy" },
) {
    private val json = Json { isLenient = true; ignoreUnknownKeys = true }
    private val stores = HashMap<String, MutableMap<String, String>>()

    fun handle(op: String, argsJson: String): String {
        val a = runCatching { json.parseToJsonElement(argsJson) as? JsonArray }.getOrNull() ?: JsonArray(emptyList())
        fun s(i: Int) = (a.getOrNull(i) as? JsonPrimitive)?.contentOrNull.orEmpty()
        fun b(i: Int) = (a.getOrNull(i) as? JsonPrimitive)?.let { it.booleanOrNull ?: (it.intOrNull?.let { n -> n != 0 }) } ?: false
        return when (op) {
            "req" -> req(s(0), a.getOrNull(1) as? JsonObject ?: JsonObject(emptyMap())).toString()
            "local.get" -> q(store(s(0))[s(1)].orEmpty())
            "local.set" -> { storeSet(s(0), s(1), s(2)); "null" }
            "local.delete" -> { storeSet(s(0), s(1), null); "null" }
            "joinUrl" -> q(HtmlRule.join(s(0), s(1)))
            "pdfh" -> q(HtmlRule.pdfh(s(0), s(1)))
            "pd" -> q(HtmlRule.pdfh(s(0), s(1), s(2)))
            "pdfa" -> JsonArray(HtmlRule.pdfa(s(0), s(1)).map { JsonPrimitive(it) }).toString()
            "md5X" -> q(md5(s(0)))
            "aesX" -> q(aes(s(0), b(1), s(2), b(3), s(4), s(5), b(6)))
            "rsaX" -> q(rsa(s(0), b(1), b(2), s(3), b(4), s(5), b(6)))
            "getProxy" -> q(proxyUrl() + "?do=js")
            "log" -> { log(s(0).take(800)); "null" }
            else -> throw IllegalArgumentException("宿主不支持 $op")
        }
    }

    /**
     * `req(url, {method, headers, data, body, postType: json|form|form-data, timeout, redirect, buffer})` →
     * `{code, headers, content}`; buffer 1 = byte array, 2 = base64, else text. Network errors give code 0 and
     * empty content (spiders test `content`), and are logged.
     */
    fun req(url: String, o: JsonObject): JsonObject {
        fun str(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        fun num(k: String) = (o[k] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toInt() ?: it.booleanOrNull?.let { b -> if (b) 1 else 0 } }
        val method = (str("method") ?: "GET").uppercase()
        val headers = (o["headers"] as? JsonObject).orEmpty().mapValues { (it.value as? JsonPrimitive)?.contentOrNull ?: it.value.toString() }
        val contentType = headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
        val data = o["data"]?.takeIf { it !is JsonNull }
        val body = when {
            data != null -> when (str("postType") ?: "json") {
                "form" -> FormBody.Builder().apply { (data as? JsonObject).orEmpty().forEach { (k, v) -> add(k, text(v)) } }.build()
                "form-data" -> MultipartBody.Builder().setType(MultipartBody.FORM)
                    .apply { (data as? JsonObject).orEmpty().forEach { (k, v) -> addFormDataPart(k, text(v)) } }.build()
                else -> data.toString().toRequestBody((contentType ?: "application/json").toMediaTypeOrNull())
            }
            str("body") != null -> str("body")!!.toRequestBody((contentType ?: "application/x-www-form-urlencoded").toMediaTypeOrNull())
            method in setOf("POST", "PUT", "PATCH") -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        val timeout = (num("timeout") ?: 15_000).toLong().coerceIn(1_000, 120_000)
        val follow = num("redirect") != 0
        val c = client.newBuilder().callTimeout(timeout, TimeUnit.MILLISECONDS).followRedirects(follow).followSslRedirects(follow).build()
        return try {
            val rb = Request.Builder().url(url)
            if (headers.keys.none { it.equals("User-Agent", true) }) rb.header("User-Agent", UA)
            headers.forEach { (k, v) -> runCatching { rb.header(k, v) } }
            rb.method(method, body)
            c.newCall(rb.build()).execute().use { r ->
                val bytes = r.body.bytes()
                val content: JsonElement = when (num("buffer")) {
                    1 -> JsonArray(bytes.map { JsonPrimitive(it.toInt() and 0xff) })
                    2 -> JsonPrimitive(Base64.getEncoder().encodeToString(bytes))
                    else -> JsonPrimitive(String(bytes, charsetOf(r.header("Content-Type"))))
                }
                val hdrs = r.headers.toMultimap().mapValues { (_, v) -> if (v.size == 1) JsonPrimitive(v[0]) else JsonArray(v.map(::JsonPrimitive)) }
                log("${r.code} $method ${r.request.url.host}${r.request.url.encodedPath} ${bytes.size}B")
                JsonObject(mapOf("code" to JsonPrimitive(r.code), "headers" to JsonObject(hdrs), "content" to content))
            }
        } catch (e: Exception) {
            log("✕ $method ${url.take(120)}：${e.message}")
            JsonObject(mapOf("code" to JsonPrimitive(0), "headers" to JsonObject(emptyMap()), "content" to JsonPrimitive("")))
        }
    }

    // ---- local storage: one small json file per rule ----

    private fun fileOf(rule: String) = File(dir, "local_" + md5(rule).take(16) + ".json")

    private fun store(rule: String): MutableMap<String, String> = synchronized(stores) {
        stores.getOrPut(rule) {
            runCatching { (json.parseToJsonElement(fileOf(rule).readText()) as JsonObject).mapValues { text(it.value) }.toMutableMap() }
                .getOrElse { LinkedHashMap() }
        }
    }

    private fun storeSet(rule: String, key: String, value: String?) = synchronized(stores) {
        val m = store(rule)
        if (value == null) m.remove(key) else m[key] = value
        dir.mkdirs()
        fileOf(rule).writeText(JsonObject(m.mapValues { JsonPrimitive(it.value) }).toString())
    }

    companion object {
        const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"

        private fun q(s: String) = JsonPrimitive(s).toString()
        private fun text(e: JsonElement) = (e as? JsonPrimitive)?.contentOrNull ?: e.toString()

        fun md5(s: String): String = md5Bytes(s.toByteArray())
        fun md5Bytes(b: ByteArray): String = MessageDigest.getInstance("MD5").digest(b).joinToString("") { "%02x".format(it) }

        fun charsetOf(contentType: String?): Charset {
            val name = contentType?.substringAfter("charset=", "")?.substringBefore(';')?.trim()?.trim('"').orEmpty()
            if (name.equals("gbk", true) || name.equals("gb2312", true)) return Charset.forName("GB18030")
            return runCatching { Charset.forName(name) }.getOrDefault(Charsets.UTF_8)
        }

        /** `aesX("AES/CBC/PKCS7Padding", encrypt, input, inBase64, key, iv, outBase64)`; key / iv are utf-8 text. */
        fun aes(mode: String, encrypt: Boolean, input: String, inBase64: Boolean, key: String, iv: String, outBase64: Boolean): String {
            val transform = mode.ifBlank { "AES/CBC/PKCS5Padding" }.replace("PKCS7Padding", "PKCS5Padding", ignoreCase = true)
            val cipher = Cipher.getInstance(transform)
            val k = SecretKeySpec(key.toByteArray(), "AES")
            val op = if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE
            if (transform.contains("ECB", true) || iv.isEmpty()) cipher.init(op, k) else cipher.init(op, k, IvParameterSpec(iv.toByteArray()))
            val out = cipher.doFinal(if (inBase64) Base64.getMimeDecoder().decode(input) else input.toByteArray())
            return if (outBase64) Base64.getEncoder().encodeToString(out) else String(out, Charsets.UTF_8)
        }

        /** `rsaX(mode, isPublicKey, encrypt, input, inBase64, keyPemOrBase64, outBase64)`, long data done in blocks. */
        fun rsa(mode: String, pub: Boolean, encrypt: Boolean, input: String, inBase64: Boolean, key: String, outBase64: Boolean): String {
            val der = Base64.getMimeDecoder().decode(key.lines().filterNot { it.startsWith("-----") }.joinToString(""))
            val kf = KeyFactory.getInstance("RSA")
            val k = if (pub) kf.generatePublic(X509EncodedKeySpec(der)) else kf.generatePrivate(PKCS8EncodedKeySpec(der))
            val oaep = mode.contains("OAEP", true)
            val cipher = Cipher.getInstance(if (oaep) "RSA/ECB/OAEPWithSHA-1AndMGF1Padding" else "RSA/ECB/PKCS1Padding")
            cipher.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, k)
            val bytes = (k as java.security.interfaces.RSAKey).modulus.bitLength() / 8
            val block = if (encrypt) bytes - (if (oaep) 42 else 11) else bytes
            val data = if (inBase64) Base64.getMimeDecoder().decode(input) else input.toByteArray()
            val out = java.io.ByteArrayOutputStream()
            var i = 0
            while (i < data.size) { out.write(cipher.doFinal(data, i, minOf(block, data.size - i))); i += block }
            return if (outBase64) Base64.getEncoder().encodeToString(out.toByteArray()) else String(out.toByteArray(), Charsets.UTF_8)
        }
    }
}
