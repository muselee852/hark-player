package com.muselee.harkplayer.download

import com.muselee.harkplayer.log.AppLog
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.RandomAccessFile
import java.util.BitSet
import java.util.concurrent.ConcurrentHashMap

/**
 * Temporary cache shared by playback and downloads, kept apart from finished downloads.
 * Each video is a sparse file plus a bitmap of complete 1 MB blocks. When the total passes [limitBytes]
 * (12 GB), the least recently used videos are deleted ("循环覆盖").
 */
object BlockCache {
    const val BLOCK = 1L shl 20
    @Volatile var limitBytes: Long = 12L shl 30
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val open = ConcurrentHashMap<String, Entry>()
    lateinit var root: File
        private set

    fun init(dir: File) { root = File(dir, "media").apply { mkdirs() } }

    @Serializable
    data class Meta(val key: String, val name: String, val size: Long, val source: MediaSource, var lastUsed: Long = System.currentTimeMillis())

    class Entry internal constructor(val meta: Meta, private val dataFile: File, private val mapFile: File, private val metaFile: File) {
        private val blocks: BitSet = if (mapFile.exists()) BitSet.valueOf(mapFile.readBytes()) else BitSet()
        private val raf = RandomAccessFile(dataFile, "rw").apply { if (length() != meta.size) setLength(meta.size) }
        val blockCount: Int = ((meta.size + BLOCK - 1) / BLOCK).toInt()
        val file: File get() = dataFile

        @Synchronized fun cachedBlocks(): Int = blocks.cardinality()
        val cachedBytes: Long get() = minOf(meta.size, cachedBlocks() * BLOCK)
        val complete: Boolean get() = cachedBlocks() >= blockCount

        @Synchronized fun has(from: Long, toIncl: Long): Boolean {
            val a = (from / BLOCK).toInt(); val b = (toIncl / BLOCK).toInt()
            return blocks.nextClearBit(a) > b
        }

        @Synchronized fun firstMissing(fromBlock: Int = 0): Int = blocks.nextClearBit(fromBlock).takeIf { it < blockCount } ?: -1
        @Synchronized fun isCached(block: Int) = blocks.get(block)

        @Synchronized fun read(from: Long, toIncl: Long): ByteArray {
            val buf = ByteArray((toIncl - from + 1).toInt())
            raf.seek(from); raf.readFully(buf)
            touch()
            return buf
        }

        /** Writes bytes at [offset] and marks every block fully covered by them as cached. */
        @Synchronized fun write(offset: Long, data: ByteArray) {
            raf.seek(offset); raf.write(data)
            val end = offset + data.size - 1
            var b = ((offset + BLOCK - 1) / BLOCK).toInt()
            while (b < blockCount) {
                val bs = b * BLOCK
                val be = minOf(bs + BLOCK, meta.size) - 1
                if (be > end) break
                blocks.set(b); b++
            }
            mapFile.writeBytes(blocks.toByteArray())
        }

        fun touch() {
            val now = System.currentTimeMillis()
            if (now - meta.lastUsed > 60_000) { meta.lastUsed = now; saveMeta() }
        }

        fun saveMeta() = runCatching { metaFile.writeText(json.encodeToString(Meta.serializer(), meta)) }

        @Synchronized fun close() = runCatching { raf.close() }
    }

    /** Opens (or creates) the cache entry for [source]. Evicts old entries first so the new one fits. */
    @Synchronized
    fun entry(source: MediaSource, name: String, size: Long): Entry {
        // shortcut: the key is the file id only, so a guest preview and the original of the same fid with a different size share one cache key and files; key by size too when both get cached for the same file.
        open[source.key]?.let { if (it.meta.size == size) return it.also { e -> e.touch() } }
        val key = source.key
        val metaFile = File(root, "$key.json")
        val meta = Meta(key, name, size, source)
        if (!metaFile.exists()) metaFile.writeText(json.encodeToString(Meta.serializer(), meta))
        val e = Entry(meta, File(root, "$key.data"), File(root, "$key.map"), metaFile)
        open[key] = e
        return e
    }

    /**
     * Bytes other caches keep inside the same 12 GB (covers, user 12-19: "图片，视频共用12GB，不用分"),
     * re-measured at most once a minute.
     */
    @Volatile var sharedDirs: List<File> = emptyList()
    @Volatile private var sharedBytes = 0L
    @Volatile private var sharedAt = 0L
    fun sharedUsed(): Long {
        val now = System.currentTimeMillis()
        if (now - sharedAt > 60_000) {
            sharedBytes = sharedDirs.sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
            sharedAt = now
        }
        return sharedBytes
    }

    /** Keys a download is writing right now (never deleted to make room, whoever asks). */
    val busy: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Keys being played right now (set by the playback proxy). */
    @Volatile var playing: () -> Set<String> = { emptySet() }

    /** Frees space so [incoming] more bytes fit under the limit, deleting least recently used entries except [keep],
     *  anything a download is writing and anything being played (a download and a video no longer delete each other). */
    @Synchronized
    fun makeRoom(incoming: Long, keep: Set<String>) {
        var used = usedBytes() + sharedUsed()
        if (used + incoming <= limitBytes) return
        val playingNow = runCatching { playing() }.getOrDefault(emptySet())
        for (m in list().sortedBy { it.meta.lastUsed }) {
            if (used + incoming <= limitBytes) break
            if (m.meta.key in keep || m.meta.key in busy || m.meta.key in playingNow) continue
            used -= m.cachedBytes
            AppLog.i("Cache", "缓存超过 ${limitBytes shr 30}GB，删除最久未用：${m.meta.name}")
            delete(m.meta.key)
        }
    }

    /** [progress] 0..1; HLS entries report segments done / total. */
    data class Info(val meta: Meta, val cachedBytes: Long, val complete: Boolean, val progress: Float)

    fun list(): List<Info> = root.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { f ->
        runCatching {
            val meta = json.decodeFromString(Meta.serializer(), f.readText())
            val live = open[meta.key]
            val cached = live?.cachedBytes ?: run {
                val map = File(root, "${meta.key}.map")
                val n = if (map.exists()) BitSet.valueOf(map.readBytes()).cardinality() else 0
                minOf(meta.size, n * BLOCK)
            }
            Info(meta, cached, cached >= meta.size, if (meta.size > 0) cached.toFloat() / meta.size else 0f)
        }.getOrNull()
    } + HlsCache.list()

    /** Size of a fully cached file for [key], else null (then the network is needed). */
    fun completeSize(key: String): Long? = list().firstOrNull { it.meta.key == key && it.complete && it.meta.size > 0 }?.meta?.size

    fun usedBytes(): Long = list().sumOf { it.cachedBytes }

    @Synchronized
    fun delete(key: String) {
        open.remove(key)?.close()
        listOf("json", "data", "map").forEach { File(root, "$key.$it").delete() }
        HlsCache.delete(key)
    }

    fun clear() = list().forEach { delete(it.meta.key) }
}
