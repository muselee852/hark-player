package com.muselee.harkplayer.download

/**
 * How many parallel Range connections (start / max) and how big each chunk is, per source.
 * Quark original links (logged in, /file/download): start 6 × 16 MB, adaptively raised while it helps;
 * more connections can trigger 403 risk control, which lowers it again.
 * PikPak links (*.mypikpak.com / .net): fixed 8 — its CDN serves one link to at most 8 connections (more get 503).
 * Everything else (incl. Quark guest preview links): fixed 16 × 8 MB.
 */
data class Tuning(val threads: Int, val chunk: Long, val maxThreads: Int = threads) {
    companion object {
        const val MB = 1L shl 20
        val DEFAULT = Tuning(16, 8 * MB)
        const val QUARK_THREADS = 16
        const val QUARK_MAX_THREADS = 16
        const val QUARK_CHUNK_MB = 16
        /** PikPak's cap per link (user 12-19: "上限8就调到8"). */
        const val PIKPAK_THREADS = 8
        val PIKPAK = Tuning(PIKPAK_THREADS, 8 * MB)

        fun isPikPak(url: String): Boolean {
            val host = url.substringAfter("://", "").substringBefore('/').substringBefore(':').lowercase()
            return host == "mypikpak.com" || host.endsWith(".mypikpak.com") ||
                host == "mypikpak.net" || host.endsWith(".mypikpak.net")
        }

        /** A PikPak link always gets [PIKPAK], whatever the caller passed; other links keep [tuning]. */
        fun forUrl(url: String, tuning: Tuning): Tuning = if (isPikPak(url)) PIKPAK else tuning

        /** Clamps user settings; chunk is a whole number of 1 MB cache blocks. */
        fun of(threads: Int, chunkMb: Int, maxThreads: Int) = threads.coerceIn(1, 32).let { t ->
            Tuning(t, chunkMb.coerceIn(1, 64) * MB, maxThreads.coerceIn(t, 32))
        }

        fun isThrottle(code: Int) = code == 403 || code == 429
    }
}

/** Upstream answered 403/429: the server is rate limiting, so slow down instead of hammering it. */
class ThrottledException(val code: Int) : java.io.IOException("HTTP $code（限流）")

/**
 * Adaptive connection count. Quark caps each connection (~0.5 MB/s), so more connections add speed almost one
 * for one until the server pushes back. While every connection is busy (saturated), a window where each
 * connection still pulls at least half of the best per-connection speed seen adds one more; three windows in a
 * row below that stop raising. (User 12-19: comparing total speed with one lucky 5.9 MB/s window stopped 国宝
 * at 8 of 16 connections, ~3.6 MB/s — just the film's own bitrate, so it kept stalling.)
 * A 403/429 drops one connection and stops raising for good.
 */
class ConcurrencyTuner(start: Int, private val min: Int = 2, private val max: Int = start) {
    @Volatile var limit: Int = start.coerceIn(1, maxOf(1, max))
        private set
    private var bestPerConn = 0.0
    private var misses = 0
    private var raising = max > start
    private val fixed = max <= start

    @Synchronized
    fun onWindow(bytesPerSec: Double, saturated: Boolean): Int {
        if (!raising || !saturated || bytesPerSec <= 0) return limit
        val perConn = bytesPerSec / limit
        if (bestPerConn == 0.0 || perConn >= bestPerConn * 0.5) {
            if (perConn > bestPerConn) bestPerConn = perConn
            misses = 0
            if (limit < max) limit++ else raising = false
        } else if (++misses >= 3) raising = false
        return limit
    }

    @Synchronized
    fun onThrottle(): Int {
        raising = false
        if (fixed) return limit // a fixed count (start == max) is never lowered either (user 12-19: 不增不减)
        limit = maxOf(minOf(min, limit), limit - 1)
        return limit
    }
}
