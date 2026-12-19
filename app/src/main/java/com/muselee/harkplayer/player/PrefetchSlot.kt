package com.muselee.harkplayer.player

/**
 * One episode made ready ahead of time (the next one, fetched ~2 minutes before the current one ends).
 * [take] hands it over only for the same episode and while it is fresh (stream links expire); any take empties the slot.
 */
class PrefetchSlot<T : Any>(private val maxAgeMs: Long = 10 * 60_000L, private val now: () -> Long = System::currentTimeMillis) {
    private var key: String? = null
    private var value: T? = null
    private var at = 0L

    @Synchronized fun put(key: String, value: T) { this.key = key; this.value = value; at = now() }

    @Synchronized fun has(key: String): Boolean = this.key == key && value != null && now() - at <= maxAgeMs

    @Synchronized fun take(key: String): T? {
        val v = if (has(key)) value else null
        this.key = null; value = null
        return v
    }
}
