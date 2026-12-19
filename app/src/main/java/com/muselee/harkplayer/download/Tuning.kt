package com.muselee.harkplayer.download

/**
 * How many parallel Range connections (start / max) and how big each chunk is, per source.
 * Quark original links (logged in, /file/download): start 6 × 16 MB, adaptively raised while it helps;
 * more connections can trigger 403 risk control, which lowers it again.
 * Everything else (incl. Quark guest preview links): fixed 16 × 8 MB.
 */
data class Tuning(val threads: Int, val chunk: Long, val maxThreads: Int = threads) {
    companion object {
        const val MB = 1L shl 20
        val DEFAULT = Tuning(16, 8 * MB)
        const val QUARK_THREADS = 6
        const val QUARK_MAX_THREADS = 16
        const val QUARK_CHUNK_MB = 16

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
 * Adaptive connection count. While every connection is busy (saturated), each measuring window that is
 * at least 8 % faster than the best so far adds a connection; three windows in a row without that gain stop
 * raising (per-connection gain is gone; one slow window alone is just noise, it stalled 国宝 at 7 of 16).
 * A 403/429 drops one connection and stops raising for good.
 */
class ConcurrencyTuner(start: Int, private val min: Int = 2, private val max: Int = start) {
    @Volatile var limit: Int = start.coerceIn(1, maxOf(1, max))
        private set
    private var bestRate = 0.0
    private var misses = 0
    private var raising = max > start

    @Synchronized
    fun onWindow(bytesPerSec: Double, saturated: Boolean): Int {
        if (!raising || !saturated || bytesPerSec <= 0) return limit
        if (bestRate == 0.0 || bytesPerSec > bestRate * 1.08) {
            bestRate = bytesPerSec
            misses = 0
            if (limit < max) limit++ else raising = false
        } else if (++misses >= 3) raising = false
        return limit
    }

    @Synchronized
    fun onThrottle(): Int {
        raising = false
        limit = maxOf(minOf(min, limit), limit - 1)
        return limit
    }
}
