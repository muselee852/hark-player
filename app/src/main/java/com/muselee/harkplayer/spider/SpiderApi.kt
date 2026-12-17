package com.muselee.harkplayer.spider

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.Base64

/** One TVBox type-3 spider (JS or jar). Results are the catvod JSON strings ("" when the spider has nothing). */
interface SpiderApi {
    val dead: Boolean get() = false
    fun home(filter: Boolean): String
    fun homeVod(): String
    fun category(tid: String, pg: String, filter: Boolean, extend: Map<String, String>): String
    fun detail(ids: List<String>): String
    fun search(key: String, quick: Boolean, pg: String): String
    fun player(flag: String, id: String, vipFlags: List<String>): String
    fun proxy(params: Map<String, String>): ProxyResponse?
    fun destroy()
}

class SpiderException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** What a spider's proxy() answered: status, MIME type, body, extra headers. */
class ProxyResponse(val code: Int, val mime: String, val body: InputStream, val headers: Map<String, String> = emptyMap()) {
    companion object {
        /** Jar spiders: `Object[]{code, mime, InputStream|String|byte[], Map?}`. */
        fun fromArray(a: Array<*>?): ProxyResponse? {
            if (a == null || a.size < 3) return null
            val body = when (val b = a[2]) {
                is InputStream -> b
                is ByteArray -> ByteArrayInputStream(b)
                null -> ByteArrayInputStream(ByteArray(0))
                else -> ByteArrayInputStream(b.toString().toByteArray())
            }
            @Suppress("UNCHECKED_CAST")
            val headers = (a.getOrNull(3) as? Map<Any?, Any?>)?.entries?.associate { it.key.toString() to it.value.toString() }.orEmpty()
            return ProxyResponse((a[0] as? Number)?.toInt() ?: a[0].toString().toIntOrNull() ?: 200, a[1]?.toString() ?: "application/octet-stream", body, headers)
        }

        /** JS spiders: `[code, mime, body, headers?, base64?]` as JSON; a byte-number array body is raw bytes. */
        fun fromJson(text: String): ProxyResponse? {
            val a = runCatching { Json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: return null
            if (a.size < 3) return null
            val code = (a[0] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() } ?: 200
            val mime = (a[1] as? JsonPrimitive)?.contentOrNull ?: "application/octet-stream"
            val base64 = (a.getOrNull(4) as? JsonPrimitive)?.let { it.booleanOrNull ?: (it.intOrNull == 1) } ?: false
            val bytes = when (val b = a[2]) {
                is JsonArray -> ByteArray(b.size) { ((b[it] as? JsonPrimitive)?.intOrNull ?: 0).toByte() }
                is JsonPrimitive -> b.contentOrNull.orEmpty().let { if (base64) Base64.getMimeDecoder().decode(it) else it.toByteArray() }
                else -> b.toString().toByteArray()
            }
            val headers = (a.getOrNull(3) as? JsonObject)?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull ?: it.value.toString() }.orEmpty()
            return ProxyResponse(code, mime, ByteArrayInputStream(bytes), headers)
        }
    }
}
