package com.muselee.harkplayer.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import com.muselee.harkplayer.log.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Poster store (user 12-21): every cover is kept once on the user's own Cloudflare (D1 "posters") as a ~60 KB WebP,
 * so a cover found once keeps showing even after its source link dies or slows down.
 * Order for a cover: phone cache → poster store → original link. A cover loaded from the original link is shrunk
 * to ≤ 60 KB WebP on the phone and sent to the store in the background. If the store is down, nothing changes:
 * the original link is used as before.
 */
object PosterStore {
    const val BASE = "https://posters.wrkjq8j2q.workers.dev/p/"
    const val MAX_BYTES = 60 * 1024
    private const val MAX_SIDE = 800

    fun key(url: String): String =
        MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }

    /** A WebP file starts with "RIFF", 4 size bytes, "WEBP". */
    fun isWebp(b: ByteArray): Boolean =
        b.size > 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WEBP"

    private val client by lazy {
        CoverImages.client.newBuilder().connectTimeout(3, TimeUnit.SECONDS).readTimeout(4, TimeUnit.SECONDS).build()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val shrinking = Semaphore(2) // at most 2 covers re-encoded at once, so scrolling stays smooth
    private val sent = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    private val hits = java.util.concurrent.atomic.AtomicInteger()
    private val misses = java.util.concurrent.atomic.AtomicInteger()
    private val saved = java.util.concurrent.atomic.AtomicInteger()

    /**
     * Store unreachable (no answer, not a plain "not there yet"): after 3 in a row it is skipped for 5 minutes,
     * so covers go straight to their original link instead of each waiting for the store (user 12-21).
     */
    class Breaker(private val limit: Int = 3, private val pauseMs: Long = 5 * 60_000L, private val now: () -> Long = System::currentTimeMillis) {
        private var fails = 0
        private var until = 0L
        @Synchronized fun open(): Boolean = now() < until
        @Synchronized fun ok() { fails = 0 }
        /** True when this failure starts a pause. */
        @Synchronized fun failed(): Boolean {
            if (++fails < limit) return false
            until = now() + pauseMs; fails = 0
            return true
        }
    }
    private val breaker = Breaker()

    /** The stored poster, or null when it is not there yet or the store did not answer. */
    internal fun get(url: String): ByteArray? {
        if (breaker.open()) return null
        return runCatching {
            client.newCall(Request.Builder().url(BASE + key(url)).build()).execute().use { r ->
                breaker.ok()
                if (r.isSuccessful) r.body.bytes().takeIf(::isWebp) else null
            }
        }.onFailure { if (breaker.failed()) AppLog.w("Poster", "海报库连不上，先跳过 5 分钟") }.getOrNull().also { if (it != null) count(hits) else count(misses) }
    }

    /** Shrink [original] and send it to the store, in the background, once per cover per app run. */
    internal fun upload(url: String, original: ByteArray) {
        if (breaker.open()) return
        val k = key(url)
        if (!sent.add(k)) return
        scope.launch {
            val webp = shrinking.withPermit { runCatching { shrink(original) }.getOrNull() } ?: return@launch
            runCatching {
                val body = webp.toRequestBody("image/webp".toMediaType())
                client.newCall(Request.Builder().url(BASE + k).put(body).build()).execute().use { r ->
                    if (r.code == 201) count(saved)
                }
            }
        }
    }

    /** ≤ [MAX_SIDE] px on the long side, WebP quality stepped down until it fits [MAX_BYTES]. */
    private fun shrink(src: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(src, 0, src.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        var bmp = BitmapFactory.decodeByteArray(src, 0, src.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val side = maxOf(bmp.width, bmp.height)
        if (side > MAX_SIDE) {
            val s = MAX_SIDE.toFloat() / side
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt().coerceAtLeast(1), (bmp.height * s).toInt().coerceAtLeast(1), true)
        }
        @Suppress("DEPRECATION")
        val fmt = if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
        var q = 85
        while (q >= 30) {
            val out = ByteArrayOutputStream()
            bmp.compress(fmt, q, out)
            if (out.size() <= MAX_BYTES) return out.toByteArray()
            q -= 10
        }
        return null
    }

    private fun count(c: java.util.concurrent.atomic.AtomicInteger) {
        c.incrementAndGet()
        val all = hits.get() + misses.get()
        if (all > 0 && all % 50 == 0) AppLog.i("Poster", "海报库：命中 ${hits.get()}，未命中 ${misses.get()}，新存 ${saved.get()}")
    }

    /**
     * Runs before Coil's network fetcher for plain http(s) covers (encrypted covers keep their own fetcher).
     * Phone cache first; then the store; then the original link through Coil's own fetcher, and its bytes go to the store.
     */
    class FetcherImpl(
        private val url: String,
        private val data: Uri,
        private val options: Options,
        private val loader: ImageLoader,
        private val network: Fetcher.Factory<Uri>,
    ) : Fetcher {
        override suspend fun fetch(): FetchResult? {
            val disk = loader.diskCache
            val cacheKey = options.diskCacheKey ?: url
            disk?.openSnapshot(cacheKey)?.let { snap ->
                val f = snap.data
                if ((options.fileSystem.metadataOrNull(f)?.size ?: 0L) > 0L)
                    return SourceFetchResult(ImageSource(f, options.fileSystem, cacheKey, snap), null, DataSource.DISK)
                snap.close()
            }
            val stored = withContext(Dispatchers.IO) { get(url) }
            if (stored != null) {
                runCatching {
                    disk?.openEditor(cacheKey)?.let { ed ->
                        options.fileSystem.write(ed.data) { write(stored) }
                        ed.commit()
                    }
                }
                return SourceFetchResult(ImageSource(Buffer().write(stored), options.fileSystem), "image/webp", DataSource.NETWORK)
            }
            val res = network.create(data, options, loader)?.fetch() ?: return null
            if (res !is SourceFetchResult) return res
            val bytes = withContext(Dispatchers.IO) { res.source.source().use { it.readByteArray() } }
            res.source.close()
            upload(url, bytes)
            return SourceFetchResult(ImageSource(Buffer().write(bytes), options.fileSystem), res.mimeType, res.dataSource)
        }

        class Factory(private val network: Fetcher.Factory<Uri>) : Fetcher.Factory<Uri> {
            override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
                val s = data.toString()
                if (!(s.startsWith("http://") || s.startsWith("https://")) || s.contains(CoverImages.AES_MARK)) return null
                if (s.startsWith(BASE)) return null
                return FetcherImpl(s, data, options, imageLoader, network)
            }
        }
    }
}
