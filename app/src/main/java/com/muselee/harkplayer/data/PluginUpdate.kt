package com.muselee.harkplayer.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * One thing 一键更新插件 re-downloads (a plugin, a spider jar / js). Throws when it fails.
 * [key]: the [Site.key] it updates (`jar:<spec>` for a jar shared by several sites), for 更新此插件.
 */
class UpdateTask(val name: String, val key: String = "", val source: String = "", val run: suspend () -> Unit)

/**
 * [failed]: names of what could not be updated (its old copy is kept).
 * [plugins]: every plugin the subscriptions list, as (name, installed manifest id or null when never installed),
 * so 设置 can say which of them the 插件 list does not show and why.
 */
data class UpdateResult(val ok: Int, val failed: List<String>, val plugins: List<Pair<String, String?>> = emptyList()) {
    val summary: String get() = "已更新 $ok 个，失败 ${failed.size} 个"
}

object PluginUpdate {
    /**
     * Plugins a subscription lists that the 插件 list ([shownKeys]) does not show, each with the reason in plain words.
     * [removed]: site keys deleted on the 插件 page.
     */
    fun missing(plugins: List<Pair<String, String?>>, shownKeys: Set<String>, removed: Set<String>): List<Pair<String, String>> {
        val seen = HashMap<String, String>()
        return plugins.mapNotNull { (name, id) ->
            if (id == null) return@mapNotNull name to "没装上（下载失败）"
            seen[id]?.let { return@mapNotNull name to "和「$it」是同一个插件，只显示一个" }
            seen[id] = name
            val key = "plugin:$id"
            when {
                key in removed -> name to "你在插件页删过"
                key !in shownKeys -> name to "装上了，但加载订阅时没出来（详见日志）"
                else -> null
            }
        }
    }

    /** Runs every task (at most [concurrency] at once); one failing never stops the others. */
    suspend fun runAll(tasks: List<UpdateTask>, concurrency: Int = 4, onDone: (Int) -> Unit = {}): UpdateResult = coroutineScope {
        val gate = Semaphore(concurrency.coerceAtLeast(1))
        val done = AtomicInteger()
        val results = tasks.map { t ->
            async {
                gate.withPermit {
                    val ok = try { t.run(); true } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        com.muselee.harkplayer.log.AppLog.w("Update", "更新失败 ${t.name}：${e.message}"); false
                    }
                    onDone(done.incrementAndGet())
                    t.name to ok
                }
            }
        }.awaitAll()
        UpdateResult(results.count { it.second }, results.filterNot { it.second }.map { it.first })
    }

    /**
     * Downloads into a temp file next to [target] and swaps it in only when [download] succeeded and [valid]
     * accepts the new file; on any failure the old [target] is left exactly as it was and the error is thrown.
     */
    fun replaceIfOk(target: File, download: () -> ByteArray, valid: (File) -> Boolean = { it.length() > 0 }) {
        target.parentFile?.mkdirs()
        val tmp = File(target.path + ".new")
        try {
            tmp.delete()
            tmp.writeBytes(download())
            if (!valid(tmp)) throw IllegalStateException("下载的文件无效")
            // A read-only old file (loaded dex) can still be replaced: the folder is writable.
            if (!tmp.renameTo(target)) { target.delete(); if (!tmp.renameTo(target)) throw IllegalStateException("无法替换旧文件") }
        } finally {
            tmp.delete()
        }
    }
}
