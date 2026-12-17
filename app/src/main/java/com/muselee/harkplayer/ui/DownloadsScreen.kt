package com.muselee.harkplayer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.muselee.harkplayer.player.SourcePlayer
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.muselee.harkplayer.data.QuarkShare.formatSize
import com.muselee.harkplayer.download.BlockCache
import com.muselee.harkplayer.download.DlStatus
import com.muselee.harkplayer.download.DownloadCenter
import com.muselee.harkplayer.player.PlayerLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Download tasks (saved to Download/HarkPlayer) and the separate 12 GB temporary cache. */
@Composable
fun DownloadsScreen(modifier: Modifier) {
    val context = LocalContext.current
    val tasks by DownloadCenter.tasks.collectAsStateWithLifecycle()
    var cache by remember { mutableStateOf<List<BlockCache.Info>>(emptyList()) }
    var refresh by remember { mutableStateOf(0) }
    LaunchedEffect(refresh) {
        while (true) { cache = withContext(Dispatchers.IO) { BlockCache.list().sortedByDescending { it.meta.lastUsed } }; delay(3000) }
    }
    val scope = rememberCoroutineScope()
    fun playCached(t: com.muselee.harkplayer.download.DownloadTask) = scope.launch {
        runCatching { SourcePlayer.play(context, t.name, t.source) }.onFailure { toast(context, "播放失败：${it.message}") }
    }
    val active = tasks.filter { it.status != DlStatus.DONE }
    val done = tasks.filter { it.status == DlStatus.DONE }

    LazyColumn(modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text("下载", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
            Text("保存到 手机存储/Download/HarkPlayer，自动无损转成 MKV，不受缓存上限限制。", style = MaterialTheme.typography.bodySmall)
        }
        if (active.isEmpty() && done.isEmpty()) item { Text("还没有下载任务", style = MaterialTheme.typography.bodyMedium) }
        items(active, key = { it.id }) { t ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(t.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    LinearProgressIndicator(progress = { t.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    val state = when (t.status) {
                        DlStatus.QUEUED -> "排队中"; DlStatus.RUNNING -> "下载中"; DlStatus.REMUXING -> "转封装"
                        DlStatus.PAUSED -> "已暂停"; DlStatus.FAILED -> "失败"; DlStatus.DONE -> "完成"
                    }
                    Text(buildString {
                        append(state); append("  ${(t.progress * 100).toInt()}%")
                        if (t.size > 0) append("  ${formatSize(t.done)} / ${formatSize(t.size)}")
                        if (t.speed > 0) append("  ${formatSize(t.speed)}/s")
                        t.message?.let { append("\n$it") }
                    }, style = MaterialTheme.typography.bodySmall,
                        color = if (t.status == DlStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (t.status) {
                            DlStatus.RUNNING, DlStatus.QUEUED, DlStatus.REMUXING -> TextButton(onClick = { DownloadCenter.pause(t.id) }) { Text("暂停") }
                            else -> TextButton(onClick = { DownloadCenter.resume(context, t.id) }) { Text(if (t.status == DlStatus.FAILED) "重试" else "继续") }
                        }
                        TextButton(onClick = { DownloadCenter.remove(t.id, deleteFiles = true) }) { Text("删除") }
                        if (t.cacheOnly) TextButton(onClick = { playCached(t) }) { Text("边缓存边看") }
                    }
                }
            }
        }
        if (done.isNotEmpty()) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("已完成 ${done.size}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { DownloadCenter.clearFinished() }) { Text("清除记录") }
            }
        }
        items(done, key = { it.id }) { t ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.output?.substringAfterLast('/') ?: t.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(formatSize(t.size.coerceAtLeast(t.done)), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = {
                    t.output?.let { PlayerLauncher.playlist(context, "", listOf(t.name), listOf(it), 0, mpv = true) } ?: playCached(t)
                }) { Text("播放") }
                TextButton(onClick = { DownloadCenter.remove(t.id, deleteFiles = true) }) { Text("删除") }
            }
        }

        item {
            val used = cache.sumOf { it.cachedBytes }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 24.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("临时缓存", style = MaterialTheme.typography.titleMedium)
                    Text("${formatSize(used)} / ${BlockCache.limitBytes shr 30}GB，满了自动删除最久没用的", style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(onClick = { BlockCache.clear(); refresh++ }) { Text("清空") }
            }
        }
        if (cache.isEmpty()) item { Text("边看边缓存的视频会出现在这里", style = MaterialTheme.typography.bodySmall) }
        items(cache, key = { "c_" + it.meta.key }) { c ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(c.meta.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(if (c.complete) "已缓存完整 · ${formatSize(c.cachedBytes)}" else "已缓存 ${(c.progress * 100).toInt()}% · ${formatSize(c.cachedBytes)}",
                        style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { DownloadCenter.enqueue(context, c.meta.name, c.meta.source) }) { Text(if (c.complete) "转存到下载" else "下载剩余") }
                TextButton(onClick = { BlockCache.delete(c.meta.key); refresh++ }) { Text("删除") }
            }
        }
        item { Text("", Modifier.padding(bottom = 24.dp)) }
    }
}
