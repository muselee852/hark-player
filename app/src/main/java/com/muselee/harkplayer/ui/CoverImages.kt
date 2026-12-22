package com.muselee.harkplayer.ui

import android.content.Context
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.network.httpHeaders
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.Options
import com.muselee.harkplayer.data.Http
import com.muselee.harkplayer.log.AppLog
import com.muselee.harkplayer.plugin.PluginHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cover images for the whole app.
 * - Requests carry a phone browser User-Agent: douban's image server answers 403 to OkHttp's own one.
 * - Plugin covers with `coverTransform {type:aes, mode:cbc, key, iv}` (黄果/黄桃/热浪/每日大赛…) are encrypted files:
 *   the plugin parser marks them with a `#harkaes=<key>:<iv>` fragment and [AesCoverFetcher] decrypts them.
 */
object CoverImages {
    const val AES_MARK = "#harkaes="

    /** `url#harkaes=key:iv` for an aes/cbc transform (key and iv as utf8 text), else [url] unchanged. */
    fun withAes(url: String, type: String, mode: String, key: String, iv: String): String =
        if (url.isNotEmpty() && type.equals("aes", true) && mode.equals("cbc", true) && key.length in setOf(16, 24, 32) && iv.length == 16)
            url + AES_MARK + java.net.URLEncoder.encode(key, "UTF-8") + ":" + java.net.URLEncoder.encode(iv, "UTF-8")
        else url

    /** AES-CBC without padding; a trailing partial block (the files are not padded) is dropped. */
    fun decrypt(data: ByteArray, key: String, iv: String): ByteArray {
        val body = data.copyOf(data.size - data.size % 16)
        val c = Cipher.getInstance("AES/CBC/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key.toByteArray(), "AES"), IvParameterSpec(iv.toByteArray()))
        return c.doFinal(body)
    }

    /**
     * OkHttp lets only 5 requests per host run at once by default, and most covers come from one host (the cover
     * worker, ~1-2 s each): a screen of 12-18 covers queued up and stayed white, and scrolling cancelled and
     * re-queued them (user 12-19 recording). Covers get their own queue: 16 per host, 64 in all.
     */
    internal val dispatcher = okhttp3.Dispatcher().apply { maxRequests = 64; maxRequestsPerHost = 16 }

    internal val client: OkHttpClient by lazy {
        Http.client.newBuilder().dispatcher(dispatcher).addInterceptor(CoverLog).addInterceptor { chain ->
            // A dropped connection is tried once more before the cover is left blank.
            try { chain.proceed(chain.request()) } catch (e: java.io.IOException) {
                if (chain.call().isCanceled()) throw e
                chain.proceed(chain.request())
            }
        }.addInterceptor { chain ->
            val r = chain.request()
            val ua = r.header("User-Agent")
            chain.proceed(if (ua == null || ua.startsWith("okhttp", true)) r.newBuilder().header("User-Agent", PluginHost.DEFAULT_UA).build() else r)
        }.addNetworkInterceptor { chain ->
            // Keep every cover we got on the phone: many image servers say "don't cache", and Coil obeyed,
            // so the same poster was downloaded again on every visit (user 12-19: "已经找到的图，为什么不保存在本地").
            val res = chain.proceed(chain.request())
            if (!res.isSuccessful) res else res.newBuilder().removeHeader("Pragma").removeHeader("Expires")
                .header("Cache-Control", "public, max-age=315360000").build() // no expiry: kept until the 1 GB is full
        }.build()
    }

    fun install(context: Context) {
        com.muselee.harkplayer.download.BlockCache.sharedDirs =
            listOf(java.io.File(context.cacheDir, "covers"), java.io.File(context.cacheDir, "covers-aes"))
        SingletonImageLoader.setSafe { ctx: PlatformContext ->
            ImageLoader.Builder(ctx).eventListener(object : coil3.EventListener() {
                override fun onError(request: coil3.request.ImageRequest, result: coil3.request.ErrorResult) =
                    CoverLog.failed(request.data.toString(), result.throwable)
            }).components {
                add(AesCoverFetcher.Factory())
                val network = OkHttpNetworkFetcherFactory(callFactory = { client })
                add(PosterStore.FetcherImpl.Factory(network)) // phone cache → poster store → original link (user 12-21)
                add(network)
            }.diskCache {
                // Covers live inside the one 12 GB cache (user 12-19: shared with videos, up to 2 GB of it for
                // pictures). Their size counts toward the 12 GB; past 2 GB the least recently seen covers go,
                // past 12 GB the least recently watched videos go. No time limit.
                coil3.disk.DiskCache.Builder().directory(okio.Path.Companion.run { java.io.File(context.cacheDir, "covers").toOkioPath() })
                    .maxSizeBytes(2L shl 30).build()
            }.build()
        }
    }

    private class AesCoverFetcher(private val url: String, private val key: String, private val iv: String, private val options: Options) : Fetcher {
        override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
            // Decrypted covers are kept on disk too, so they are fetched and decrypted only once.
            val dir = java.io.File(options.context.cacheDir, "covers-aes").apply { mkdirs() }
            val saved = java.io.File(dir, Integer.toHexString(url.hashCode()) + "-" + url.length)
            if (saved.length() > 0) { saved.setLastModified(System.currentTimeMillis()) }
            if (saved.length() > 0) return@withContext SourceFetchResult(ImageSource(Buffer().write(saved.readBytes()), options.fileSystem), null, DataSource.DISK)
            val rb = Request.Builder().url(url)
            options.httpHeaders.asMap().forEach { (k, vs) -> vs.forEach { rb.addHeader(k, it) } }
            val bytes = client.newCall(rb.build()).execute().use { r ->
                if (!r.isSuccessful) throw java.io.IOException("封面 HTTP ${r.code}")
                r.body.bytes()
            }
            val plain = decrypt(bytes, key, iv)
            runCatching {
                java.io.File(dir, saved.name + ".tmp").apply { writeBytes(plain); renameTo(saved) }
            }
            trimAes(options.context.cacheDir, dir)
            SourceFetchResult(ImageSource(Buffer().write(plain), options.fileSystem), null, DataSource.NETWORK)
        }

        companion object {
            private val writes = java.util.concurrent.atomic.AtomicInteger()

            /** Pictures stay within 2 GB together (covers + decrypted covers): oldest-seen decrypted ones go first. */
            fun trimAes(cacheDir: java.io.File, dir: java.io.File) {
                if (writes.incrementAndGet() % 50 != 1) return // measured now and then, not on every cover
                runCatching {
                    val covers = java.io.File(cacheDir, "covers").walkTopDown().filter { it.isFile }.sumOf { it.length() }
                    val files = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
                    var total = covers + files.sumOf { it.length() }
                    for (f in files) { if (total <= (2L shl 30)) break; total -= f.length(); f.delete() }
                }
            }
        }

        class Factory : Fetcher.Factory<Uri> {
            override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
                val s = data.toString()
                val at = s.indexOf(AES_MARK).takeIf { it > 0 } ?: return null
                val parts = s.substring(at + AES_MARK.length).split(':')
                if (parts.size != 2) return null
                val dec = { p: String -> java.net.URLDecoder.decode(p, "UTF-8") }
                return AesCoverFetcher(s.substring(0, at), dec(parts[0]), dec(parts[1]), options)
            }
        }
    }
}

/**
 * Covers left no trace in the log (user 12-20: white covers further down the list, nothing to look at). Writes each
 * failed or slow cover (host, status, time; never the full address) and every 50 covers a count.
 */
internal object CoverLog : okhttp3.Interceptor {
    private val ok = java.util.concurrent.atomic.AtomicInteger()
    private val bad = java.util.concurrent.atomic.AtomicInteger()
    private val totalMs = java.util.concurrent.atomic.AtomicLong()
    private val written = java.util.concurrent.atomic.AtomicInteger()

    override fun intercept(chain: okhttp3.Interceptor.Chain): okhttp3.Response {
        val host = chain.request().url.host
        val t0 = System.currentTimeMillis()
        val res = try { chain.proceed(chain.request()) } catch (e: java.io.IOException) {
            if (!chain.call().isCanceled()) note(false, host, "${e.javaClass.simpleName} ${e.message ?: ""}", System.currentTimeMillis() - t0)
            throw e
        }
        val ms = System.currentTimeMillis() - t0
        // "Not in the poster store yet" is normal (the original link is tried next, Poster counts it): it is not a
        // failed cover, and it used to fill the 200 warning lines so the real failures never showed (log 12-22).
        if (res.code == 404 && chain.request().url.toString().startsWith(PosterStore.BASE)) return res
        note(res.isSuccessful, host, "HTTP ${res.code}", ms)
        return res
    }

    /** Downloaded but could not be shown (not an image, cancelled decode, AES failure). */
    fun failed(data: String, e: Throwable) {
        if (e is kotlinx.coroutines.CancellationException || data.isBlank()) return // blank = the item has no cover
        val host = runCatching { android.net.Uri.parse(data).host }.getOrNull() ?: "?"
        if (written.incrementAndGet() <= 200) AppLog.w("Cover", "封面显示失败 $host：${e.javaClass.simpleName} ${e.message ?: ""}".trim())
    }

    private fun note(success: Boolean, host: String, what: String, ms: Long) {
        if (success) ok.incrementAndGet() else bad.incrementAndGet()
        totalMs.addAndGet(ms)
        if ((!success || ms > 3000) && written.incrementAndGet() <= 200)
            AppLog.w("Cover", "封面${if (success) "慢" else "失败"} $host：$what，${ms}ms")
        val all = ok.get() + bad.get()
        if (all % 50 == 0) AppLog.i("Cover", "封面累计：成功 ${ok.get()}，失败 ${bad.get()}，平均 ${totalMs.get() / all}ms")
    }
}
