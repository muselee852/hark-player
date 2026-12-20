package com.muselee.harkplayer.data

import android.content.Context
import android.content.SharedPreferences
import com.muselee.harkplayer.log.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

data class PikLink(val shareId: String, val parentId: String, val passCode: String)
data class PikFile(val id: String, val name: String, val size: Long, val isDir: Boolean, val hash: String = "") {
    val isVideo: Boolean get() = !isDir && QuarkFile("", "", name, 0, false).isVideo
}

/** A "以引用保存" entry: only the share reference is kept locally; nothing stays in the user's drive. */
@Serializable
data class PikReference(val shareId: String, val passCode: String, val fileId: String, val name: String, val size: Long, val savedAt: Long)

class PikPakException(val code: Int, message: String) : IOException(message)

/**
 * One PikPak account shared by every entry (shares, references, magnets).
 * Anonymous share links play only part of large originals, so with an account a video is restored (秒存)
 * into the drive just to get the full link, and permanently deleted again when playback/download ends.
 * Protocol follows the open-source alist / OpenList pikpak drivers (web client signing).
 */
object PikPak {
    private const val CLIENT_ID = "YUMx5nI8ZU8Ap8pm"
    private const val CLIENT_VERSION = "2.0.0"
    private const val PACKAGE = "mypikpak.com"
    private const val API = "https://api-drive.mypikpak.com"
    private const val USER = "https://user.mypikpak.com"
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private val ALGORITHMS = listOf(
        "C9qPpZLN8ucRTaTiUMWYS9cQvWOE",
        "+r6CQVxjzJV6LCV",
        "F",
        "pFJRC",
        "9WXYIDGrwTCz2OiVlgZa90qpECPD6olt",
        "/750aCr4lm/Sly/c",
        "RB+DT/gZCrbV",
        "",
        "CyLsf7hdkIRxRm215hl",
        "7xHvLi2tOYP0Y92b",
        "ZGTXXxu8E/MIWaEDB+Sm/",
        "1UI3",
        "E7fP5Pfijd+7K+t6Tg/NhuLq0eEUVChpJSkrKxpO",
        "ihtqpG6FMt65+Xk+tWUH2",
        "NhXXU9rg4XXdzo7u5o"
    )
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    private lateinit var prefs: SharedPreferences
    @Volatile private var captchaToken = ""
    @Volatile private var accessToken = ""

    fun init(context: Context) {
        prefs = context.getSharedPreferences("pikpak", Context.MODE_PRIVATE)
        if (prefs.getString("device_id", null) == null) prefs.edit().putString("device_id", UUID.randomUUID().toString().replace("-", "")).apply()
        accessToken = prefs.getString("access_token", "").orEmpty()
    }

    private val deviceId get() = prefs.getString("device_id", "")!!
    private val refreshToken get() = prefs.getString("refresh_token", "").orEmpty()
    val loggedIn: Boolean get() = ::prefs.isInitialized && refreshToken.isNotEmpty()
    val username: String get() = prefs.getString("username", "").orEmpty()

    // ---------- links ----------
    private val linkRegex = Regex("""mypikpak\.(?:com|net)/s/([A-Za-z0-9_-]+)(?:/([A-Za-z0-9_-]+))?""")
    private val pwdRegex = Regex("""(?:pwd=|提取码[:：]?\s*|密码[:：]?\s*)([A-Za-z0-9]{4,8})""")

    fun parseLink(text: String): PikLink? {
        val m = linkRegex.find(text) ?: return null
        return PikLink(m.groupValues[1], m.groupValues[2], pwdRegex.find(text)?.groupValues?.get(1).orEmpty())
    }

    fun isMagnet(text: String) = text.trim().startsWith("magnet:?", ignoreCase = true)

    // ---------- signing ----------
    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    fun captchaSign(deviceId: String, ts: String): String {
        var s = CLIENT_ID + CLIENT_VERSION + PACKAGE + deviceId + ts
        for (a in ALGORITHMS) s = md5(s + a)
        return "1.$s"
    }

    private fun headers(b: Request.Builder) = b.header("User-Agent", UA).header("X-Client-ID", CLIENT_ID)
        .header("X-Device-ID", deviceId).header("X-Captcha-Token", captchaToken)
        .apply { if (accessToken.isNotEmpty()) header("Authorization", "Bearer $accessToken") }

    private fun call(req: Request): JsonObject = Http.client.newCall(req).execute().use { r ->
        val text = r.body.string()
        val o = runCatching { json.parseToJsonElement(text).jsonObject }.getOrElse { throw IOException("PikPak 返回异常：HTTP ${r.code}") }
        val code = o["error_code"]?.jsonPrimitive?.intOrNull ?: 0
        if (code != 0) throw PikPakException(code, o["error_description"]?.jsonPrimitive?.contentOrNull ?: o["error"]?.jsonPrimitive?.contentOrNull ?: "错误 $code")
        o
    }

    /** Returns a verification page url when PikPak wants a human check, else null. */
    private fun refreshCaptcha(action: String, meta: Map<String, String>?): String? {
        val ts = System.currentTimeMillis().toString()
        val body = buildJsonObject {
            put("action", action); put("captcha_token", captchaToken); put("client_id", CLIENT_ID); put("device_id", deviceId)
            put("redirect_uri", "xlaccsdk01://xbase.cloud/callback?state=harbor")
            putJsonObject("meta") {
                put("captcha_sign", captchaSign(deviceId, ts)); put("client_version", CLIENT_VERSION); put("package_name", PACKAGE); put("timestamp", ts)
                (meta ?: mapOf("user_id" to prefs.getString("user_id", "").orEmpty())).forEach { (k, v) -> put(k, v) }
            }
        }
        val o = call(headers(Request.Builder().url("$USER/v1/shield/captcha/init?client_id=$CLIENT_ID"))
            .post(body.toString().toRequestBody(JSON_TYPE)).build())
        o["captcha_token"]?.jsonPrimitive?.contentOrNull?.let { captchaToken = it }
        return o["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    }

    private fun api(method: String, path: String, query: Map<String, String> = emptyMap(), body: JsonObject? = null, attempt: Int = 0): JsonObject {
        val url = "$API$path".toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        if (captchaToken.isEmpty()) refreshCaptcha("$method:$path", null)
        val b = headers(Request.Builder().url(url))
        when (method) {
            "GET" -> b.get()
            else -> b.method(method, (body ?: JsonObject(emptyMap())).toString().toRequestBody(JSON_TYPE))
        }
        return try { call(b.build()) } catch (e: PikPakException) {
            if (attempt >= 2) throw e
            when (e.code) {
                9 -> { refreshCaptcha("$method:$path", null); api(method, path, query, body, attempt + 1) }
                16, 4121, 4122 -> { refreshAccess(); api(method, path, query, body, attempt + 1) }
                else -> throw e
            }
        }
    }

    // ---------- account ----------
    sealed interface LoginResult {
        data object Ok : LoginResult
        data class NeedVerify(val url: String) : LoginResult
    }

    /** [verifiedCaptcha]: the captcha_token returned by the verification page, when one was shown. */
    suspend fun login(user: String, password: String, verifiedCaptcha: String? = null): LoginResult = withContext(Dispatchers.IO) {
        accessToken = ""
        if (verifiedCaptcha != null) captchaToken = verifiedCaptcha
        else {
            captchaToken = ""
            val meta = when {
                user.contains('@') -> mapOf("email" to user)
                user.length in 11..18 && user.all { it.isDigit() || it == '+' } -> mapOf("phone_number" to user)
                else -> mapOf("username" to user)
            }
            refreshCaptcha("POST:/v1/auth/signin", meta)?.let { return@withContext LoginResult.NeedVerify(it) }
        }
        val body = buildJsonObject { put("captcha_token", captchaToken); put("client_id", CLIENT_ID); put("username", user); put("password", password) }
        val o = call(headers(Request.Builder().url("$USER/v1/auth/signin?client_id=$CLIENT_ID")).post(body.toString().toRequestBody(JSON_TYPE)).build())
        saveToken(o, user)
        prefs.edit().putString("password", password).apply()
        AppLog.i("PikPak", "登录成功：$user")
        LoginResult.Ok
    }

    private fun saveToken(o: JsonObject, user: String? = null) {
        accessToken = o["access_token"]!!.jsonPrimitive.content
        prefs.edit().putString("access_token", accessToken)
            .putString("refresh_token", o["refresh_token"]!!.jsonPrimitive.content)
            .putString("user_id", o["sub"]?.jsonPrimitive?.contentOrNull.orEmpty())
            .apply { if (user != null) putString("username", user) }.apply()
    }

    private fun refreshAccess() {
        val body = buildJsonObject { put("client_id", CLIENT_ID); put("grant_type", "refresh_token"); put("refresh_token", refreshToken) }
        try {
            saveToken(call(Request.Builder().url("$USER/v1/auth/token?client_id=$CLIENT_ID").header("User-Agent", UA)
                .post(body.toString().toRequestBody(JSON_TYPE)).build()))
        } catch (e: Exception) {
            AppLog.w("PikPak", "登录已失效，请重新登录", e)
            logout(); throw IOException("PikPak 登录已失效，请在设置里重新登录")
        }
    }

    fun logout() { accessToken = ""; prefs.edit().remove("access_token").remove("refresh_token").remove("user_id").remove("password").apply() }

    /** Username and password for plugins (user 12-16: log in once in 设置, every plugin uses the account); blank when logged out.
     *  Plugins sign in on their own: sharing our refresh_token would break one side, PikPak invalidates it on each refresh. */
    val pluginLogin: Pair<String, String> get() =
        if (loggedIn) username to prefs.getString("password", "").orEmpty() else "" to ""

    // ---------- shares ----------
    class ShareSession(val link: PikLink, val passCodeToken: String, val rootFiles: List<PikFile>)

    private fun files(o: JsonObject): List<PikFile> = o["files"]?.jsonArray.orEmpty().map { e ->
        val f = e.jsonObject
        fun s(k: String) = f[k]?.jsonPrimitive?.contentOrNull.orEmpty()
        PikFile(s("id"), s("name"), s("size").toLongOrNull() ?: 0, s("kind") == "drive#folder", s("hash"))
    }.sortedWith(compareBy<PikFile>({ !it.isDir }, { it.name }))

    suspend fun openShare(link: PikLink): ShareSession = withContext(Dispatchers.IO) {
        val o = api("GET", "/drive/v1/share", mapOf("share_id" to link.shareId, "pass_code" to link.passCode, "limit" to "100", "thumbnail_size" to "SIZE_LARGE"))
        val status = o["share_status"]?.jsonPrimitive?.contentOrNull
        if (status != null && status != "OK") throw IOException("分享不可用：${o["share_status_text"]?.jsonPrimitive?.contentOrNull ?: status}")
        ShareSession(link, o["pass_code_token"]?.jsonPrimitive?.contentOrNull.orEmpty(), files(o))
    }

    suspend fun listShare(s: ShareSession, parentId: String): List<PikFile> = withContext(Dispatchers.IO) {
        if (parentId.isEmpty()) return@withContext s.rootFiles
        val all = mutableListOf<PikFile>(); var page = ""
        do {
            val o = api("GET", "/drive/v1/share/detail", mapOf("share_id" to s.link.shareId, "parent_id" to parentId, "pass_code_token" to s.passCodeToken,
                "limit" to "100", "page_token" to page, "thumbnail_size" to "SIZE_LARGE",
                "filters" to """{"phase":{"eq":"PHASE_TYPE_COMPLETE"},"trashed":{"eq":false}}"""))
            all += files(o); page = o["next_page_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
        } while (page.isNotEmpty())
        all.sortedWith(compareBy<PikFile>({ !it.isDir }, { it.name }))
    }

    /** A playable link plus the drive file to delete afterwards (null when nothing was restored). */
    data class Play(val url: String, val tempId: String?, val partial: Boolean)

    suspend fun play(shareId: String, passCodeToken: String, fileId: String): Play = withContext(Dispatchers.IO) {
        if (loggedIn) {
            val ownId = restore(shareId, passCodeToken, fileId)
            addTemp(ownId)
            return@withContext Play(ownLink(ownId), ownId, false)
        }
        val o = api("GET", "/drive/v1/share/file_info", mapOf("share_id" to shareId, "file_id" to fileId, "pass_code_token" to passCodeToken))
        val info = o["file_info"]!!.jsonObject
        val range = info["params"]?.jsonObject?.get("anonymous_play_range")?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
        val url = info["web_content_link"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: info["medias"]?.jsonArray?.firstOrNull()?.jsonObject?.get("link")?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
            ?: throw IOException("这个文件匿名拿不到播放地址，请先登录 PikPak")
        Play(url, null, range != null && range < 1.0)
    }

    suspend fun playReference(r: PikReference): Play {
        val s = openShare(PikLink(r.shareId, "", r.passCode))
        return play(r.shareId, s.passCodeToken, r.fileId)
    }

    private fun restore(shareId: String, passCodeToken: String, fileId: String): String {
        val body = buildJsonObject {
            put("share_id", shareId); put("pass_code_token", passCodeToken)
            put("file_ids", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(fileId)) })
            putJsonObject("params") { put("trace_file_ids", fileId) }
        }
        val o = api("POST", "/drive/v1/share/restore", body = body)
        var trace = if (o["restore_status"]?.jsonPrimitive?.contentOrNull == "RESTORE_COMPLETE")
            o["params"]?.jsonObject?.get("trace_file_ids")?.jsonPrimitive?.contentOrNull else null
        if (trace == null) {
            val task = o["restore_task_id"]?.jsonPrimitive?.contentOrNull ?: throw IOException("秒存失败")
            trace = waitTask(task)["params"]?.jsonObject?.get("trace_file_ids")?.jsonPrimitive?.contentOrNull
        }
        val map = json.parseToJsonElement(trace ?: "{}").jsonObject
        return map[fileId]?.jsonPrimitive?.contentOrNull ?: throw IOException("秒存后找不到文件")
    }

    private fun waitTask(id: String): JsonObject {
        repeat(90) {
            Thread.sleep(1000)
            val t = api("GET", "/drive/v1/tasks/$id")
            when (t["phase"]?.jsonPrimitive?.contentOrNull) {
                "PHASE_TYPE_COMPLETE" -> return t
                "PHASE_TYPE_ERROR" -> throw IOException("任务失败：${t["message"]?.jsonPrimitive?.contentOrNull}")
            }
        }
        throw IOException("任务超时")
    }

    private fun ownLink(id: String): String {
        val f = api("GET", "/drive/v1/files/$id", mapOf("_magic" to "2021", "usage" to "FETCH", "thumbnail_size" to "SIZE_LARGE"))
        return f["web_content_link"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: f["medias"]?.jsonArray?.firstOrNull()?.jsonObject?.get("link")?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
            ?: throw IOException("拿不到播放地址")
    }

    // ---------- magnets (cloud download, then play, then delete) ----------
    /** Adds the magnet as a cloud task and returns the videos in it once PikPak has it (instant when cached). */
    suspend fun magnet(magnet: String, onStatus: (String) -> Unit): List<PikFile> = withContext(Dispatchers.IO) {
        if (!loggedIn) throw IOException("磁力云播需要先在设置里登录 PikPak")
        val body = buildJsonObject {
            put("kind", "drive#file"); put("name", ""); put("upload_type", "UPLOAD_TYPE_URL"); put("folder_type", "DOWNLOAD")
            putJsonObject("url") { put("url", magnet.trim()) }
        }
        val o = api("POST", "/drive/v1/files", body = body)
        val task = o["task"]?.jsonObject
        var fileId = task?.get("file_id")?.jsonPrimitive?.contentOrNull ?: o["file"]?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
        val taskId = task?.get("id")?.jsonPrimitive?.contentOrNull
        if (taskId != null && task["phase"]?.jsonPrimitive?.contentOrNull != "PHASE_TYPE_COMPLETE") {
            repeat(600) {
                val t = api("GET", "/drive/v1/tasks/$taskId")
                val phase = t["phase"]?.jsonPrimitive?.contentOrNull
                onStatus("云端解析中 ${t["progress"]?.jsonPrimitive?.contentOrNull ?: "0"}%")
                if (phase == "PHASE_TYPE_COMPLETE") { fileId = t["file_id"]?.jsonPrimitive?.contentOrNull ?: fileId; return@repeat }
                if (phase == "PHASE_TYPE_ERROR") throw IOException("云端下载失败：${t["message"]?.jsonPrimitive?.contentOrNull}")
                delay(2000)
            }
        }
        val root = fileId ?: throw IOException("云端没有返回文件")
        addTemp(root)
        val videos = mutableListOf<PikFile>()
        fun walk(id: String, depth: Int) {
            val f = api("GET", "/drive/v1/files/$id")
            if (f["kind"]?.jsonPrimitive?.contentOrNull == "drive#folder") {
                if (depth > 4) return
                var page = ""
                do {
                    val l = api("GET", "/drive/v1/files", mapOf("parent_id" to id, "limit" to "100", "page_token" to page,
                        "filters" to """{"phase":{"eq":"PHASE_TYPE_COMPLETE"},"trashed":{"eq":false}}"""))
                    files(l).forEach { c -> if (c.isDir) walk(c.id, depth + 1) else if (c.isVideo) videos += c }
                    page = l["next_page_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
                } while (page.isNotEmpty())
            } else files(buildJsonObject { put("files", buildJsonArray { add(f) }) }).filter { it.isVideo }.let { videos += it }
        }
        walk(root, 0)
        AppLog.i("PikPak", "磁力解析完成：${videos.size} 个视频")
        videos.sortedBy { it.name }
    }

    suspend fun ownFileUrl(id: String): String = withContext(Dispatchers.IO) { ownLink(id) }

    // ---------- temporary files: deleted for good after use ----------
    private fun temps(): MutableSet<String> = prefs.getStringSet("temp_ids", emptySet())!!.toMutableSet()
    @Synchronized private fun addTemp(id: String) { prefs.edit().putStringSet("temp_ids", temps() + id).apply() }

    /** Permanently deletes restored/cloud files. With [ids] null every recorded temp file is removed (startup cleanup). */
    suspend fun deleteTemp(ids: Collection<String>? = null) = withContext(Dispatchers.IO) {
        if (!loggedIn) return@withContext
        val list = (ids ?: temps()).toList()
        if (list.isEmpty()) return@withContext
        runCatching {
            api("POST", "/drive/v1/files:batchDelete", body = buildJsonObject {
                put("ids", buildJsonArray { list.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
            })
            synchronized(this@PikPak) { prefs.edit().putStringSet("temp_ids", temps() - list.toSet()).apply() }
            AppLog.i("PikPak", "已彻底删除临时文件 ${list.size} 个")
        }.onFailure { AppLog.w("PikPak", "删除临时文件失败，下次启动再试", it) }
    }

    // ---------- references ----------
    private val refList = kotlinx.serialization.builtins.ListSerializer(PikReference.serializer())
    fun references(): List<PikReference> = runCatching {
        json.decodeFromString(refList, prefs.getString("references", "[]")!!)
    }.getOrDefault(emptyList())

    fun saveReference(r: PikReference) {
        val list = references().filterNot { it.shareId == r.shareId && it.fileId == r.fileId } + r
        prefs.edit().putString("references", json.encodeToString(refList, list)).apply()
        AppLog.i("PikPak", "以引用保存：${r.name}")
    }

    fun removeReference(r: PikReference) {
        prefs.edit().putString("references", json.encodeToString(refList, references().filterNot { it.shareId == r.shareId && it.fileId == r.fileId })).apply()
    }
}
