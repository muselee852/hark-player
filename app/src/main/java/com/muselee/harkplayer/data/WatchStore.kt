package com.muselee.harkplayer.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** One 观看记录 / 收藏 row. [key] = site + item id. Position fields are only used by history. */
@Serializable
data class WatchEntry(
    val siteKey: String,
    val vodId: String,
    val name: String,
    val siteName: String = "",
    val pic: String = "",
    val picHeaders: Map<String, String> = emptyMap(),
    val remarks: String = "",
    val pluginId: String? = null,
    val sourceName: String = "",
    val episodeIndex: Int = 0,
    val episodeName: String = "",
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val updatedAt: Long = 0,
) {
    val key: String get() = keyOf(siteKey, vodId)

    /** 0..1 watched of the current episode; 0 when the length is unknown. */
    val progress: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    /** "第3集" for the history card: a bare "1"/"03" name reads as a count (apksim run 12-23 showed "1"). */
    val episodeLabel: String get() = episodeName.trim().let { n ->
        when {
            n.isEmpty() -> "第${episodeIndex + 1}集"
            n.all { it.isDigit() } -> "第${n.trimStart('0').ifEmpty { "0" }}集"
            else -> n
        }
    }

    fun toVod() = Vod(id = vodId, name = name, pic = pic, picHeaders = picHeaders, remarks = remarks, pluginId = pluginId, siteKey = siteKey)

    companion object {
        fun keyOf(siteKey: String, vodId: String) = "$siteKey|$vodId"

        fun of(site: Site, vod: Vod) = WatchEntry(site.key, vod.id, vod.name, site.name, vod.pic, vod.picHeaders, vod.remarks, vod.pluginId)
    }
}

@Serializable
private data class WatchFile(val history: List<WatchEntry> = emptyList(), val favorites: List<WatchEntry> = emptyList())

/**
 * 观看记录 and 我的收藏, kept in one small JSON file (newest first). Smallest store that survives restarts;
 * shortcut: whole file rewritten on each change (≤ [MAX] rows each, a few KB) — move to Room if it grows to thousands.
 */
class WatchStore(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val lock = Any()
    private val _history: MutableStateFlow<List<WatchEntry>>
    private val _favorites: MutableStateFlow<List<WatchEntry>>
    val history: StateFlow<List<WatchEntry>>
    val favorites: StateFlow<List<WatchEntry>>

    init {
        val saved = runCatching { json.decodeFromString(WatchFile.serializer(), file.readText()) }.getOrDefault(WatchFile())
        _history = MutableStateFlow(saved.history)
        _favorites = MutableStateFlow(saved.favorites)
        history = _history.asStateFlow()
        favorites = _favorites.asStateFlow()
    }

    /** An episode was opened: it becomes the newest row; position kept only when it is the same episode. */
    fun opened(e: WatchEntry) = change {
        val old = _history.value.firstOrNull { it.key == e.key }
        val same = old != null && old.sourceName == e.sourceName && old.episodeIndex == e.episodeIndex
        _history.value = upsert(_history.value, e.copy(
            positionMs = if (same) old!!.positionMs else 0, durationMs = if (same) old!!.durationMs else 0, updatedAt = now()))
    }

    /** The player's position for the row [key]; [episodeIndex] when the player moved to another episode of the list. */
    fun progress(key: String, positionMs: Long, durationMs: Long, episodeIndex: Int? = null, episodeName: String? = null) = change {
        _history.value = withProgress(_history.value, key, positionMs, durationMs, episodeIndex, episodeName, now())
    }

    fun find(key: String): WatchEntry? = _history.value.firstOrNull { it.key == key }

    fun remove(key: String) = change { _history.value = _history.value.filterNot { it.key == key } }

    fun clearHistory() = change { _history.value = emptyList() }

    fun isFavorite(key: String) = _favorites.value.any { it.key == key }

    /** Adds or removes a 收藏; returns true when it is now a favorite. */
    fun toggleFavorite(e: WatchEntry): Boolean {
        var added = false
        change {
            added = !isFavorite(e.key)
            _favorites.value = if (added) upsert(_favorites.value, e.copy(positionMs = 0, durationMs = 0, updatedAt = now()))
            else _favorites.value.filterNot { it.key == e.key }
        }
        return added
    }

    private fun change(f: () -> Unit) = synchronized(lock) {
        f()
        // Write to a temp file first so a crash mid-write never loses the old list.
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(WatchFile.serializer(), WatchFile(_history.value, _favorites.value)))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }.onFailure { com.muselee.harkplayer.log.AppLog.w("Watch", "保存观看记录失败：${it.message}") }
    }

    companion object {
        const val MAX = 200

        /** Seconds from the end that count as "watched to the end" (resume starts the episode over). */
        private const val END_MARGIN_MS = 15_000

        @Volatile private var instance: WatchStore? = null

        fun get(context: Context): WatchStore = instance ?: synchronized(this) {
            instance ?: WatchStore(File(context.applicationContext.filesDir, "watch.json")).also { instance = it }
        }

        fun upsert(list: List<WatchEntry>, e: WatchEntry, max: Int = MAX): List<WatchEntry> =
            (listOf(e) + list.filterNot { it.key == e.key }).take(max)

        fun withProgress(list: List<WatchEntry>, key: String, positionMs: Long, durationMs: Long,
                         episodeIndex: Int?, episodeName: String?, now: Long): List<WatchEntry> {
            val old = list.firstOrNull { it.key == key } ?: return list
            if (positionMs < 0) return list
            val moved = episodeIndex != null && episodeIndex != old.episodeIndex
            return upsert(list, old.copy(
                positionMs = positionMs, durationMs = durationMs.coerceAtLeast(0),
                episodeIndex = episodeIndex ?: old.episodeIndex,
                episodeName = episodeName ?: if (moved) "" else old.episodeName,
                updatedAt = now))
        }

        /** Where to start [episodeIndex] of [sourceName]: the saved position, or 0 when another episode / near the end. */
        fun resumeMs(e: WatchEntry?, sourceName: String, episodeIndex: Int): Long {
            if (e == null || e.sourceName != sourceName || e.episodeIndex != episodeIndex) return 0
            if (e.durationMs > 0 && e.durationMs - e.positionMs < END_MARGIN_MS) return 0
            return e.positionMs
        }
    }
}
