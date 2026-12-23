package com.muselee.harkplayer.ui

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.MoreHoriz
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
        while (true) { cache = withContext(Dispatchers.IO) { BlockCache.list().filter { it.cachedBytes > 0 }.sortedByDescending { it.meta.lastUsed } }; delay(3000) }
    }
    val scope = rememberCoroutineScope()
    fun playCached(t: com.muselee.harkplayer.download.DownloadTask) = scope.launch {
        runCatching { SourcePlayer.play(context, t.name, t.source) }.onFailure { toast(context, "播放失败：${it.message}") }
    }
    val active = tasks.filter { it.status != DlStatus.DONE }
    val done = tasks.filter { it.status == DlStatus.DONE }

    LazyColumn(modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Text("保存到 Download/HarkPlayer，自动转成 MKV。", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
        }
        if (active.isEmpty() && done.isEmpty()) item { StateCard("还没有下载任务。") }
        items(active, key = { it.id }) { t ->
            Column(Modifier.fillMaxWidth().raised(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t.name, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TaskMenu(buildList<Pair<String, () -> Unit>> {
                        when (t.status) {
                            DlStatus.RUNNING, DlStatus.QUEUED, DlStatus.REMUXING -> add("暂停" to { DownloadCenter.pause(t.id) })
                            else -> add((if (t.status == DlStatus.FAILED) "重试" else "继续") to { DownloadCenter.resume(context, t.id) })
                        }
                        if (t.cacheOnly) add("边缓存边看" to { playCached(t) })
                        add("删除" to { DownloadCenter.remove(t.id, deleteFiles = true) })
                    })
                }
                LinearProgressIndicator(progress = { t.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.onSurface, trackColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f), drawStopIndicator = {})
                val state = when (t.status) {
                    DlStatus.QUEUED -> "排队中"; DlStatus.RUNNING -> "下载中"; DlStatus.REMUXING -> "转封装"
                    DlStatus.PAUSED -> "已暂停"; DlStatus.FAILED -> "失败"; DlStatus.DONE -> "完成"
                }
                Text(buildString {
                    append(state); append(" · ${(t.progress * 100).toInt()}%")
                    if (t.size > 0) append(" · ${formatSize(t.done)} / ${formatSize(t.size)}")
                    if (t.speed > 0) append(" · ${formatSize(t.speed)}/s")
                    t.message?.let { append("\n$it") }
                }, style = MaterialTheme.typography.labelSmall,
                    color = if (t.status == DlStatus.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (done.isNotEmpty()) item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                Text("已完成 ${done.size}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f).padding(start = 4.dp))
                TextButton(onClick = { DownloadCenter.clearFinished() }) { Text("清除记录", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        if (done.isNotEmpty()) item {
            Column(Modifier.fillMaxWidth().raised(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))) {
                done.forEach { t ->
                    Row(Modifier.fillMaxWidth().clickable {
                        t.output?.let { PlayerLauncher.playlist(context, "", listOf(t.name), listOf(it), 0, mpv = true) } ?: playCached(t)
                    }.padding(start = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.output?.substringAfterLast('/') ?: t.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(formatSize(t.size.coerceAtLeast(t.done)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TaskMenu(listOf<Pair<String, () -> Unit>>("删除" to { DownloadCenter.remove(t.id, deleteFiles = true) }))
                    }
                }
            }
        }

        item {
            val used = cache.sumOf { it.cachedBytes }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text("临时缓存", style = MaterialTheme.typography.titleSmall)
                    Text("${formatSize(used)} / ${BlockCache.limitBytes shr 30}GB，满了自动删最久没用的", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (cache.isNotEmpty()) TextButton(onClick = { BlockCache.clear(); refresh++ }) { Text("清空", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        if (cache.isNotEmpty()) item {
            Column(Modifier.fillMaxWidth().raised(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))) {
                cache.forEach { c ->
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(c.meta.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(if (c.complete) "已缓存完整 · ${formatSize(c.cachedBytes)}" else "已缓存 ${(c.progress * 100).toInt()}% · ${formatSize(c.cachedBytes)}",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TaskMenu(listOf<Pair<String, () -> Unit>>(
                            (if (c.complete) "转存到下载" else "下载剩余") to { DownloadCenter.enqueue(context, c.meta.name, c.meta.source) },
                            "删除" to { BlockCache.delete(c.meta.key); refresh++ },
                        ))
                    }
                }
            }
        }
    }
}

/** ··· with a short list of actions. */
@Composable
private fun TaskMenu(actions: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        androidx.compose.material3.IconButton(onClick = { open = true }) {
            androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.MoreHoriz, "更多", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            actions.forEach { (label, f) -> androidx.compose.material3.DropdownMenuItem(text = { Text(label) }, onClick = { open = false; f() }) }
        }
    }
}
