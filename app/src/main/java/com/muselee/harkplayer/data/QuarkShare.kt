package com.muselee.harkplayer.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class QuarkLink(val pwdId: String, val passcode: String)

data class QuarkFile(val fid: String, val fidToken: String, val name: String, val size: Long, val isDir: Boolean) {
    val isVideo: Boolean get() = !isDir && VIDEO_EXT.any { name.lowercase().endsWith(it) }

    companion object {
        private val VIDEO_EXT = listOf(".mkv", ".mp4", ".m2ts", ".mts", ".ts", ".iso", ".mov", ".avi", ".wmv", ".flv",
            ".webm", ".rmvb", ".m4v", ".vob")
    }
}

/**
 * Anonymous (guest) access to Quark share links: token -> folder listing -> per-file direct link.
 * The h5 rich_text/preview endpoint returns a Range-capable direct link without an account.
 */
object QuarkShare {
    private const val API = "https://drive-h.quark.cn/1/clouddrive"
    const val REFERER = "https://pan.quark.cn/"
    const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    private val json = Json { isLenient = true; ignoreUnknownKeys = true }
    private val linkRegex = Regex("""pan\.quark\.cn/s/([A-Za-z0-9]+)""")
    private val pwdRegex = Regex("""(?:pwd=|提取码[:：]?\s*)([A-Za-z0-9]{4})""")

    /** Accepts a bare link or a whole pasted share message ("链接：https://pan.quark.cn/s/xxx 提取码：abcd"). */
    fun parseLink(text: String): QuarkLink? {
        val id = linkRegex.find(text)?.groupValues?.get(1) ?: return null
        return QuarkLink(id, pwdRegex.find(text)?.groupValues?.get(1).orEmpty())
    }

    private fun data(body: String): JsonObject {
        val root = json.parseToJsonElement(body).jsonObject
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 0) {
            val msg = root["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
            throw SubscriptionException(when (code) {
                41008 -> "这个分享需要提取码"
                41007 -> "提取码不对"
                41006, 41004, 41012 -> "分享已失效或被取消"
                else -> "夸克返回错误 $code $msg"
            })
        }
        return root["data"]!!.jsonObject
    }

    fun parseToken(body: String): String = data(body)["stoken"]!!.jsonPrimitive.content

    fun parseList(body: String): List<QuarkFile> = data(body)["list"]?.jsonArray.orEmpty().map { e ->
        val o = e.jsonObject
        fun s(k: String) = o[k]?.jsonPrimitive?.contentOrNull.orEmpty()
        QuarkFile(
            fid = s("fid"), fidToken = s("share_fid_token"), name = s("file_name"),
            size = o["size"]?.jsonPrimitive?.longOrNull ?: 0,
            isDir = o["dir"]?.jsonPrimitive?.booleanOrNull ?: (o["file_type"]?.jsonPrimitive?.intOrNull == 0),
        )
    }.sortedWith(compareByDescending<QuarkFile> { it.isDir }.thenBy { it.name })

    fun parsePreview(body: String): String =
        data(body)["download_url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw SubscriptionException("没拿到播放地址")

    private fun params() = mapOf("pr" to "ucpro", "fr" to "h5")

    private fun request(url: String, query: Map<String, String>, body: JsonObject? = null): String {
        val httpUrl = url.toHttpUrl().newBuilder().apply { (params() + query).forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        val req = Request.Builder().url(httpUrl)
            .header("User-Agent", USER_AGENT).header("Referer", REFERER).header("Origin", "https://pan.quark.cn")
            .apply { if (body != null) post(body.toString().toRequestBody("application/json".toMediaType())) }
            .build()
        return Http.client.newCall(req).execute().use { it.body.string() }
    }

    class Session(val link: QuarkLink, val stoken: String)

    suspend fun open(link: QuarkLink): Session = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("pwd_id", link.pwdId); put("passcode", link.passcode) }
        Session(link, parseToken(request("$API/share/sharepage/token", emptyMap(), body)))
    }

    suspend fun list(session: Session, dirFid: String = "0"): List<QuarkFile> = withContext(Dispatchers.IO) {
        val all = mutableListOf<QuarkFile>()
        var page = 1
        while (true) {
            val items = parseList(request("$API/share/sharepage/detail", mapOf(
                "pwd_id" to session.link.pwdId, "stoken" to session.stoken, "pdir_fid" to dirFid,
                "_page" to page.toString(), "_size" to "100", "_fetch_total" to "1",
            )))
            all += items
            if (items.size < 100 || page >= 20) break
            page++
        }
        all.sortedWith(compareByDescending<QuarkFile> { it.isDir }.thenBy { it.name })
    }

    private fun query(session: Session, file: QuarkFile) =
        mapOf("pwd_id" to session.link.pwdId, "stoken" to session.stoken, "fid" to file.fid, "fid_token" to file.fidToken)

    /** rich_text/preview: the ORIGINAL file, Range-capable, no account needed. */
    suspend fun originalUrl(session: Session, file: QuarkFile): String = withContext(Dispatchers.IO) {
        parsePreview(request("$API/share/sharepage/rich_text/preview", query(session, file)))
    }

    /** video/preview: transcoded stream, the last resort. */
    suspend fun transcodedUrl(session: Session, file: QuarkFile): String = withContext(Dispatchers.IO) {
        pickVideoPreview(request("$API/share/sharepage/video/preview",
            query(session, file) + mapOf("resolution" to "low,normal,high,super,2k,4k", "supports" to "fmp4,m3u8,dolby_vision")))
    }

    /** Collects every http url in the response; prefers an original-file link, then an m3u8. */
    fun pickVideoPreview(body: String): String {
        val urls = mutableListOf<String>()
        fun walk(e: kotlinx.serialization.json.JsonElement) {
            when (e) {
                is kotlinx.serialization.json.JsonPrimitive -> e.contentOrNull?.takeIf { e.isString && it.startsWith("http") }?.let(urls::add)
                is kotlinx.serialization.json.JsonArray -> e.forEach(::walk)
                is JsonObject -> e.values.forEach(::walk)
            }
        }
        walk(data(body))
        return urls.firstOrNull { ("drive.quark.cn" in it || "dl-c-" in it) && ".m3u8" !in it.lowercase() }
            ?: urls.firstOrNull { ".m3u8" in it.lowercase() }
            ?: throw SubscriptionException("没拿到播放地址")
    }

    fun formatSize(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
        else -> "${bytes / 1024} KB"
    }
}
