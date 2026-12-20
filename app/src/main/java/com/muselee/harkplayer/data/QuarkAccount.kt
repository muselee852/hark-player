package com.muselee.harkplayer.data

import android.content.Context
import android.content.SharedPreferences
import com.muselee.harkplayer.download.Tuning
import com.muselee.harkplayer.log.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID

/**
 * The user's Quark (夸克网盘) web login: a cookie (__pus / __puus …) from QR login or a WebView login.
 * With it a shared video is saved (转存) into a temp folder of the user's drive, its original file link comes
 * from /file/download with the PC client UA, and the temp file is deleted again after playback/download.
 * Protocol learned from the open-source OpenList quark_uc driver, quark-auto-save and the alist QR login;
 * reimplemented here.
 */
object QuarkAccount {
    private const val API = "https://drive-pc.quark.cn/1/clouddrive"
    const val REFERER = "https://pan.quark.cn/"
    /** Quark PC client UA: /file/download refuses large files to plain browsers. */
    const val PC_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) quark-cloud-drive/3.14.2 Chrome/112.0.5615.165 Electron/24.1.3.8 Safari/537.36 Channel/pckk_other_ch"
    const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    const val TEMP_DIR = "/.hark_temp"
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) { prefs = context.getSharedPreferences("quark", Context.MODE_PRIVATE) }

    @Volatile private var cookieCache: String? = null
    var cookie: String
        get() = cookieCache ?: prefs.getString("cookie", "").orEmpty().also { cookieCache = it }
        private set(v) { cookieCache = v; prefs.edit().putString("cookie", v).apply() }

    val loggedIn: Boolean get() = ::prefs.isInitialized && QuarkCookies.hasLogin(cookie)
    val nickname: String get() = prefs.getString("nickname", "").orEmpty()

    /** Connection tuning for original links (Settings). */
    var threads: Int
        get() = prefs.getInt("threads", Tuning.QUARK_THREADS)
        set(v) = prefs.edit().putInt("threads", v).apply()
    var maxThreads: Int
        get() = prefs.getInt("max_threads", Tuning.QUARK_MAX_THREADS)
        set(v) = prefs.edit().putInt("max_threads", v).apply()
    var chunkMb: Int
        get() = prefs.getInt("chunk_mb", Tuning.QUARK_CHUNK_MB)
        set(v) = prefs.edit().putInt("chunk_mb", v).apply()
    /** Read-ahead while playing, in GB. */
    var aheadGb: Int
        get() = prefs.getInt("ahead_gb", 4)
        set(v) = prefs.edit().putInt("ahead_gb", v).apply()

    // User 12-19: "就改成16线程固定，不增不减" — always 16 connections, never raised or lowered.
    // 12-20: the 32-connection burst (0.8.38) made Quark worse: total stayed ~3 MB/s, so each in-order chunk came
    // twice as slowly. Back to the fixed 16; BurstPolicy stays unused until the total speed itself is fixed.
    fun tuning() = Tuning.of(Tuning.QUARK_MAX_THREADS, chunkMb, Tuning.QUARK_MAX_THREADS)

    /** Headers the CDN wants for original links and transcoded segments (full cookie, else 412). */
    fun linkHeaders() = mapOf("Cookie" to cookie, "User-Agent" to PC_UA, "Referer" to REFERER)

    fun logout() {
        cookie = ""
        prefs.edit().remove("nickname").remove("temp_dir").apply()
        AppLog.i("Quark", "已退出夸克账号")
    }

    // ---------- requests ----------
    private fun api(method: String, path: String, query: Map<String, String> = emptyMap(), body: JsonObject? = null,
                    ua: String = PC_UA): String {
        val url = "$API$path".toHttpUrl().newBuilder().apply {
            addQueryParameter("pr", "ucpro"); addQueryParameter("fr", "pc"); addQueryParameter("uc_param_str", "")
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        val req = Request.Builder().url(url)
            .header("Cookie", cookie).header("User-Agent", ua).header("Referer", REFERER).header("Origin", "https://pan.quark.cn")
            .header("Accept", "application/json, text/plain, */*")
            .apply { if (method == "GET") get() else method(method, (body ?: JsonObject(emptyMap())).toString().toRequestBody(JSON)) }
            .build()
        return Http.client.newCall(req).execute().use { r ->
            rollCookies(r.headers("Set-Cookie"))
            val text = r.body.string()
            if (r.code == 401) throw QuarkApiException(QuarkApi.NOT_LOGGED_IN, "夸克登录已失效，请到设置里重新登录")
            text
        }
    }

    /** Quark rolls __puus (and sometimes __pus) on responses; keep the newest so the login lasts. */
    private fun rollCookies(setCookies: List<String>) {
        if (setCookies.isEmpty()) return
        val merged = QuarkCookies.merge(cookie, setCookies)
        if (merged != cookie) synchronized(this) { cookie = merged }
    }

    /** Called at startup: refreshes __puus via /config and checks the login. */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        if (!loggedIn) return@withContext
        runCatching { QuarkApi.data(api("GET", "/config", ua = WEB_UA)) }
            .onSuccess { AppLog.i("Quark", "夸克登录有效") }
            .onFailure { AppLog.w("Quark", "夸克登录检查失败：${it.message}") }
    }

    /** Saves a cookie from the WebView login and reads the nickname. */
    suspend fun saveCookie(raw: String) = withContext(Dispatchers.IO) {
        cookie = raw.trim()
        fetchNickname()
        AppLog.i("Quark", "夸克已登录：$nickname")
    }

    private fun fetchNickname() {
        runCatching {
            val req = Request.Builder().url("https://pan.quark.cn/account/info?fr=pc&platform=pc")
                .header("Cookie", cookie).header("User-Agent", WEB_UA).header("Referer", REFERER).build()
            Http.client.newCall(req).execute().use { r ->
                val o = QuarkApi.json.parseToJsonElement(r.body.string()).jsonObject
                val name = ((o["data"] as? JsonObject)?.get("nickname") as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty()
                prefs.edit().putString("nickname", name.ifBlank { "夸克用户" }).apply()
            }
        }.onFailure { prefs.edit().putString("nickname", "夸克用户").apply() }
    }

    // ---------- QR login (scan with the Quark app) ----------
    /** One QR login attempt with its own cookie jar (CAS cookies, ctoken) and no redirects. */
    class QrLogin {
        private val store = mutableListOf<Cookie>()
        private val jar = object : CookieJar {
            @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                cookies.forEach { c -> store.removeAll { it.name == c.name && it.domain == c.domain && it.path == c.path }; store += c }
            }
            @Synchronized override fun loadForRequest(url: HttpUrl): List<Cookie> =
                store.filter { it.matches(url) && it.expiresAt > System.currentTimeMillis() }
        }
        private val client = Http.client.newBuilder().cookieJar(jar).followRedirects(false).followSslRedirects(false).build()
        private var token = ""

        private fun get(url: String, query: Map<String, String> = emptyMap(), extra: Map<String, String> = emptyMap()): String {
            val u = url.toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
            val req = Request.Builder().url(u).header("User-Agent", WEB_UA).header("Origin", "https://pan.quark.cn")
                .header("Referer", REFERER).header("Accept", "application/json, text/plain, */*").header("Accept-Language", "zh-CN,zh;q=0.9")
                .apply { extra.forEach { (k, v) -> header(k, v) } }.build()
            return client.newCall(req).execute().use { it.body.string() }
        }

        private fun cas() = mapOf("client_id" to "532", "v" to "1.2", "request_id" to UUID.randomUUID().toString())

        /** Returns the QR content (a su.quark.cn link the Quark app opens). */
        suspend fun start(): String = withContext(Dispatchers.IO) {
            runCatching { get(REFERER) }
            token = QuarkApi.parseQrToken(get("https://uop.quark.cn/cas/ajax/getTokenForQrcodeLogin", cas()))
            QuarkApi.qrContent(token)
        }

        /** Polls until confirmed (then logs in and returns true), expired (false) or [timeoutMs]. */
        suspend fun await(timeoutMs: Long = 170_000): Boolean = withContext(Dispatchers.IO) {
            val end = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < end) {
                delay(2000)
                val state = runCatching {
                    QuarkApi.parseQrState(get("https://uop.quark.cn/cas/ajax/getServiceTicketByQrcodeToken", cas() + ("token" to token)))
                }.getOrElse { QuarkApi.QrState.Waiting }
                when (state) {
                    QuarkApi.QrState.Waiting -> continue
                    QuarkApi.QrState.Expired -> return@withContext false
                    is QuarkApi.QrState.Failed -> throw IOException("夸克扫码登录失败（${state.status}）")
                    is QuarkApi.QrState.Ticket -> { exchange(state.ticket); return@withContext true }
                }
            }
            false
        }

        /** service_ticket → login cookies: account/info with the ticket, then the drive flush issues __pus/__puus. */
        private fun exchange(ticket: String) {
            val ctoken = store.firstOrNull { it.name == "ctoken" }?.value
            val csrf = ctoken?.let { mapOf("X-CSRF-Token" to it) }.orEmpty()
            get("https://pan.quark.cn/account/info", mapOf("st" to ticket, "lw" to "scan"), csrf)
            runCatching { get("https://pan.quark.cn/account/user_login_method_info", mapOf("fr" to "pc", "platform" to "pc")) }
            runCatching { get("$API/auth/pc/flush", mapOf("pr" to "ucpro", "fr" to "pc", "uc_param_str" to "")) }
            val auth = synchronized(jar) { store.filter { it.name in QuarkCookies.AUTH && it.value.isNotEmpty() } }
                .associate { it.name to it.value }
            if (auth["__pus"].isNullOrEmpty()) throw IOException("扫码已确认，但夸克没有发登录凭证，请重试或用网页登录")
            cookie = QuarkCookies.format(auth)
            // A web ticket may issue only __pus; /config with it returns __puus.
            if (auth["__puus"].isNullOrEmpty()) runCatching { api("GET", "/config", ua = WEB_UA) }
            fetchNickname()
            AppLog.i("Quark", "扫码登录成功：$nickname")
        }
    }

    // ---------- drive ----------
    suspend fun listOwn(dirFid: String): List<QuarkFile> = withContext(Dispatchers.IO) {
        val all = mutableListOf<QuarkFile>()
        var page = 1
        while (page <= 20) {
            val items = QuarkApi.parseOwnList(api("GET", "/file/sort", mapOf(
                "pdir_fid" to dirFid, "_page" to page.toString(), "_size" to "100", "_fetch_total" to "1",
                "fetch_all_file" to "1", "fetch_risk_file_name" to "1", "_sort" to "file_type:asc,file_name:asc",
            ), ua = WEB_UA))
            all += items
            if (items.size < 100) break
            page++
        }
        all.filterNot { it.isDir && it.name == TEMP_DIR.removePrefix("/") }
            .sortedWith(compareByDescending<QuarkFile> { it.isDir }.thenBy { it.name })
    }

    /** fid of the temp folder, created on first use. */
    private fun tempDir(): String {
        prefs.getString("temp_dir", null)?.let { return it }
        val existing = runCatching {
            QuarkApi.parsePathFid(api("POST", "/file/info/path_list", body = buildJsonObject {
                putJsonArray("file_path") { add(kotlinx.serialization.json.JsonPrimitive(TEMP_DIR)) }; put("namespace", "0")
            }, ua = WEB_UA))
        }.getOrNull()
        val fid = existing ?: QuarkApi.parseMkdir(api("POST", "/file", body = buildJsonObject {
            put("pdir_fid", "0"); put("file_name", ""); put("dir_path", TEMP_DIR); put("dir_init_lock", false)
        }, ua = WEB_UA))
        prefs.edit().putString("temp_dir", fid).apply()
        return fid
    }

    /** 转存 one shared file into the temp folder; returns its fid in the user's drive (recorded for deletion). */
    suspend fun saveShareTemp(pwdId: String, passcode: String, fid: String, fidToken: String): String = withContext(Dispatchers.IO) {
        val stoken = QuarkShare.parseToken(api("POST", "/share/sharepage/token", body = buildJsonObject {
            put("pwd_id", pwdId); put("passcode", passcode)
        }, ua = WEB_UA))
        fun save(dir: String) = QuarkApi.parseTaskId(api("POST", "/share/sharepage/save", body = buildJsonObject {
            putJsonArray("fid_list") { add(kotlinx.serialization.json.JsonPrimitive(fid)) }
            putJsonArray("fid_token_list") { add(kotlinx.serialization.json.JsonPrimitive(fidToken)) }
            put("to_pdir_fid", dir); put("pwd_id", pwdId); put("stoken", stoken); put("pdir_fid", "0"); put("scene", "link")
        }, ua = WEB_UA))
        val taskId = runCatching { save(tempDir()) }.getOrElse {
            // Folder may have been deleted by the user: recreate once.
            prefs.edit().remove("temp_dir").apply()
            save(tempDir())
        }
        var saved: String? = null
        for (i in 0 until 60) {
            saved = QuarkApi.parseTask(api("GET", "/task", mapOf("task_id" to taskId, "retry_index" to i.toString()), ua = WEB_UA))
            if (saved != null) break
            delay(500)
        }
        val newFid = saved ?: throw IOException("夸克转存超时")
        addTemp(newFid)
        AppLog.i("Quark", "已转存到临时目录：$newFid")
        newFid
    }

    /**
     * Original-file link (Range capable, IP bound). Throws [QuarkApiException] with [QuarkApi.TOO_LARGE]
     * when Quark refuses (non-client size limit) even with the PC client UA and client params.
     */
    suspend fun downloadUrl(fid: String): String = withContext(Dispatchers.IO) {
        val body = buildJsonObject { putJsonArray("fids") { add(kotlinx.serialization.json.JsonPrimitive(fid)) } }
        try {
            QuarkApi.parseDownloadUrl(api("POST", "/file/download", body = body))
        } catch (e: QuarkApiException) {
            if (e.code != QuarkApi.TOO_LARGE) throw e
            AppLog.w("Quark", "原画下载受限（23018），加客户端参数重试")
            QuarkApi.parseDownloadUrl(api("POST", "/file/download", mapOf("sys" to "win32", "ve" to "3.14.2", "kkkk" to "1"), body))
        }
    }

    /** Best transcoded HLS tier (fallback only, when no original link). Waits while Quark transcodes (21002). */
    suspend fun transcodeUrl(fid: String): String = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("fid", fid); put("resolutions", "low,normal,high,super,2k,4k"); put("supports", "fmp4,m3u8") }
        repeat(8) {
            try {
                val d = QuarkApi.data(api("POST", "/file/v2/play", body = body, ua = WEB_UA)) as JsonObject
                return@withContext QuarkApi.parseStreams(d).firstOrNull()?.url ?: throw IOException("没有可用的转码档位")
            } catch (e: QuarkApiException) {
                if (e.code != QuarkApi.TRANSCODING) throw e
                delay(3000)
            }
        }
        throw IOException("夸克还在转码，稍后再试")
    }

    // ---------- temp files ----------
    private fun temps(): Set<String> = prefs.getStringSet("temp_fids", emptySet())!!
    @Synchronized private fun addTemp(fid: String) { prefs.edit().putStringSet("temp_fids", temps() + fid).apply() }

    /** Deletes temp files and purges them from the recycle bin. With [fids] null: everything recorded (startup). */
    suspend fun deleteTemp(fids: Collection<String>? = null) = withContext(Dispatchers.IO) {
        if (!loggedIn) return@withContext
        val list = (fids ?: temps()).toList()
        if (list.isEmpty()) return@withContext
        runCatching {
            QuarkApi.data(api("POST", "/file/delete", body = buildJsonObject {
                put("action_type", 2)
                putJsonArray("filelist") { list.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
                put("exclude_fids", buildJsonArray { })
            }, ua = WEB_UA))
            synchronized(this@QuarkAccount) { prefs.edit().putStringSet("temp_fids", temps() - list.toSet()).apply() }
            AppLog.i("Quark", "已删除临时文件 ${list.size} 个")
            delay(1000)
            val records = QuarkApi.parseRecycleRecords(api("GET", "/file/recycle/list", mapOf("_page" to "1", "_size" to "50"), ua = WEB_UA), list)
            if (records.isNotEmpty()) {
                QuarkApi.data(api("POST", "/file/recycle/remove", body = buildJsonObject {
                    put("select_mode", 2)
                    putJsonArray("record_list") { records.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
                }, ua = WEB_UA))
                AppLog.i("Quark", "已从回收站彻底删除 ${records.size} 个")
            }
        }.onFailure { AppLog.w("Quark", "删除临时文件失败，下次启动再试", it) }
    }
}
