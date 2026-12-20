package com.muselee.harkplayer.download

/**
 * How many parallel Range connections (start / max) and how big each chunk is, per source.
 * Quark original links (logged in, /file/download): start 6 × 16 MB, adaptively raised while it helps;
 * more connections can trigger 403 risk control, which lowers it again.
 * PikPak links (*.mypikpak.com / .net): fixed 8 — its CDN serves one link to at most 8 connections (more get 503).
 * Everything else (incl. Quark guest preview links): fixed 16 × 8 MB.
 */
/** [burst] > [threads]: playback opens and every seek start with [burst] connections, then settle (see [BurstPolicy]). */
data class Tuning(val threads: Int, val chunk: Long, val maxThreads: Int = threads, val burst: Int = 0) {
    companion object {
        const val MB = 1L shl 20
        val DEFAULT = Tuning(16, 8 * MB)
        const val QUARK_THREADS = 16
        const val QUARK_MAX_THREADS = 16
        const val QUARK_CHUNK_MB = 16
        /** User 12-20: 打开和拖进度先拉高线程冲缓存，稳定后固定 16。32 = TVBox free-user Quark configs. */
        const val QUARK_BURST = 32
        /**
         * 0.8.43: 6 × 2 MB, exactly the user's old app Panda 1.7.26 (its PikPakProxy CONNECTIONS = 6, CHUNK = 2 MB),
         * which played these PikPak links smoothly. At 8 × 4 MB the server cut every reply after a few hundred KB.
         */
        const val PIKPAK_THREADS = 6
        val PIKPAK = Tuning(PIKPAK_THREADS, 2 * MB)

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

/**
 * Burst after open / seek (user 12-20): [burst] connections until [leadBytes] are cached ahead of the read position
 * or [maxMs] passed, then [steady]. A 403/429 ends the burst at once.
 */
class BurstPolicy(private val burst: Int, private val steady: Int, private val leadBytes: Long = 256L shl 20,
                  private val maxMs: Long = 90_000, private val clock: () -> Long = System::currentTimeMillis) {
    @Volatile private var since = -1L
    val active: Boolean get() = since >= 0
    val limit: Int get() = if (active) burst else steady

    /** Open / seek. No-op when [burst] is not above [steady]. */
    fun start() { since = if (burst > steady) clock() else -1L }

    /** True once, when the burst just ended. [lead]: bytes cached right after the read position (-1 = unknown). */
    fun check(lead: Long): Boolean {
        if (!active) return false
        if (lead >= leadBytes || clock() - since >= maxMs) { since = -1L; return true }
        return false
    }

    fun stop(): Boolean { val was = active; since = -1L; return was }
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
