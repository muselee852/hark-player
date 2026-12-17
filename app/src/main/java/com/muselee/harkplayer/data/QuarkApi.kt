package com.muselee.harkplayer.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

class QuarkApiException(val code: Int, message: String) : Exception(message)

/** One transcoded stream tier (web file/v2/play or TV method=streaming). */
data class QuarkStream(val resolution: String, val url: String, val width: Int, val height: Int, val bitrateKbps: Double, val size: Long)

/** Pure response parsing for the logged-in Quark APIs (unit tested). */
object QuarkApi {
    val json = Json { isLenient = true; ignoreUnknownKeys = true }

    /** Error codes seen in the web API. */
    const val TOO_LARGE = 23018      // file/download: non-client download size limit
    const val TRANSCODING = 21002    // file/v2/play: still transcoding, retry in a few seconds
    const val NOT_LOGGED_IN = 31001

    private val RES_RANK = listOf("low", "normal", "high", "super", "2k", "4k")

    /** Web API envelope {status, code, message, data}; throws [QuarkApiException] when code != 0. */
    fun data(body: String): JsonElement? {
        val root = json.parseToJsonElement(body).jsonObject
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: 0
        if (code != 0) throw QuarkApiException(code, root["message"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "错误 $code" })
        return root["data"]
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()

    fun parseDownloadUrl(body: String): String =
        (data(body) as? JsonArray)?.firstOrNull()?.jsonObject?.str("download_url")?.takeIf { it.isNotBlank() }
            ?: throw QuarkApiException(-1, "没拿到下载地址")

    fun parseTaskId(body: String): String = (data(body) as JsonObject).str("task_id")

    /** /task: null while running, else the first saved top-level fid. */
    fun parseTask(body: String): String? {
        val d = data(body) as JsonObject
        if (d["status"]?.jsonPrimitive?.intOrNull != 2) return null
        return d["save_as"]?.jsonObject?.get("save_as_top_fids")?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull
            ?: throw QuarkApiException(-1, "转存完成但没返回文件")
    }

    /** file/info/path_list → fid of the first existing path, or null. */
    fun parsePathFid(body: String): String? =
        (data(body) as? JsonArray)?.firstOrNull()?.jsonObject?.str("fid")?.takeIf { it.isNotBlank() }

    fun parseMkdir(body: String): String = (data(body) as JsonObject).str("fid")

    /** file/sort listing of the user's own drive. */
    fun parseOwnList(body: String): List<QuarkFile> = (data(body) as? JsonObject)?.get("list")?.jsonArray.orEmpty().map { e ->
        val o = e.jsonObject
        QuarkFile(
            fid = o.str("fid"), fidToken = "", name = o.str("file_name"),
            size = o["size"]?.jsonPrimitive?.longOrNull ?: 0,
            isDir = o["dir"]?.jsonPrimitive?.booleanOrNull ?: (o["file_type"]?.jsonPrimitive?.intOrNull == 0),
        )
    }

    /** Recycle bin records whose fid is in [fids]. */
    fun parseRecycleRecords(body: String, fids: Collection<String>): List<String> =
        (data(body) as? JsonObject)?.get("list")?.jsonArray.orEmpty().mapNotNull { e ->
            val o = e.jsonObject
            o.str("record_id").takeIf { o.str("fid") in fids && it.isNotBlank() }
        }

    /**
     * Collects stream tiers from web v2/play (`video_list[].video_info`) or TV streaming (`video_info[]`),
     * keeps the accessible ones with a url, best (highest resolution) first.
     */
    fun parseStreams(data: JsonObject): List<QuarkStream> {
        val items = (data["video_list"] ?: data["video_info"])?.jsonArray.orEmpty()
        return items.mapNotNull { e ->
            val item = e.jsonObject
            val info = item["video_info"] as? JsonObject ?: item
            val accessible = (item["accessable"] ?: info["accessable"])?.jsonPrimitive?.let {
                it.booleanOrNull ?: it.intOrNull?.let { n -> n != 0 }
            } ?: true
            val url = info.str("url")
            if (!accessible || !url.startsWith("http")) return@mapNotNull null
            QuarkStream(
                resolution = item.str("resolution").ifBlank { info.str("resolution") },
                url = url,
                width = info["width"]?.jsonPrimitive?.intOrNull ?: 0,
                height = info["height"]?.jsonPrimitive?.intOrNull ?: 0,
                bitrateKbps = info["bitrate"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                size = info["size"]?.jsonPrimitive?.longOrNull ?: 0,
            )
        }.sortedWith(compareByDescending<QuarkStream> { maxOf(it.width, it.height).toLong() * minOf(it.width, it.height) }
            .thenByDescending { RES_RANK.indexOf(it.resolution.lowercase()) })
    }

    // ---------- web QR login (uop.quark.cn CAS) ----------
    sealed interface QrState {
        data object Waiting : QrState
        data object Expired : QrState
        data class Ticket(val ticket: String) : QrState
        data class Failed(val status: Int) : QrState
    }

    private fun members(body: String): Pair<Int, JsonObject?> {
        val o = json.parseToJsonElement(body).jsonObject
        val status = o["status"]?.jsonPrimitive?.intOrNull ?: -1
        return status to (o["data"] as? JsonObject)?.get("members") as? JsonObject
    }

    fun parseQrToken(body: String): String {
        val (status, m) = members(body)
        return m?.str("token")?.takeIf { status == 2000000 && it.isNotBlank() } ?: throw QuarkApiException(status, "获取二维码失败（$status）")
    }

    fun parseQrState(body: String): QrState {
        val (status, m) = members(body)
        return when (status) {
            2000000 -> m?.str("service_ticket")?.takeIf { it.isNotBlank() }?.let { QrState.Ticket(it) } ?: QrState.Failed(status)
            50004001 -> QrState.Waiting
            50004002 -> QrState.Expired
            else -> QrState.Failed(status)
        }
    }

    /** Content of the QR code the Quark app scans for web login. */
    fun qrContent(token: String): String =
        "https://su.quark.cn/4_eMHBJ?token=" + java.net.URLEncoder.encode(token, "UTF-8") +
            "&client_id=532&ssb=weblogin&uc_param_str=&uc_biz_str=" +
            java.net.URLEncoder.encode("S:custom|OPT:SAREA@0|OPT:IMMERSIVE@1|OPT:BACK_BTN_STYLE@0", "UTF-8")
}
