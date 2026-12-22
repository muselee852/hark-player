package com.muselee.harkplayer.data

/**
 * Details already loaded this session (a show's episode list, a plugin folder's items), so opening the same
 * one again shows it at once instead of asking the server again. Least recently used dropped past [MAX].
 * shortcut: memory only, gone when the app is killed; upgrade to a disk copy if he wants it across restarts.
 */
object DetailMemo {
    const val MAX = 60
    private val map = object : LinkedHashMap<String, Vod>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Vod>?) = size > MAX
    }

    fun key(siteKey: String, id: String) = "$siteKey|$id"

    @Synchronized fun get(key: String): Vod? = map[key]

    /** Keeps only details worth showing again (something to play or to browse). */
    @Synchronized fun put(key: String, vod: Vod) {
        if (vod.sources.isNotEmpty() || vod.children.isNotEmpty()) map[key] = vod
    }

    @Synchronized fun clear() = map.clear()
}
