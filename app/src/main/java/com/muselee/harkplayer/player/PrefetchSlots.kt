package com.muselee.harkplayer.player

/**
 * Episodes made ready ahead (the next few after the one playing), so tapping 下一集 or a nearby number starts at once.
 * Each entry is handed over once, only while fresh (stream links expire); oldest dropped past [capacity].
 */
class PrefetchSlots<T : Any>(private val capacity: Int = 6, private val maxAgeMs: Long = 8 * 60_000L,
                             private val now: () -> Long = System::currentTimeMillis) {
    private val map = LinkedHashMap<String, Pair<T, Long>>()

    @Synchronized fun put(key: String, value: T) {
        map.remove(key); map[key] = value to now()
        while (map.size > capacity) map.remove(map.keys.first())
    }

    @Synchronized fun peek(key: String): T? = map[key]?.takeIf { now() - it.second <= maxAgeMs }?.first

    @Synchronized fun has(key: String): Boolean = peek(key) != null

    @Synchronized fun take(key: String): T? = peek(key).also { map.remove(key) }
}
