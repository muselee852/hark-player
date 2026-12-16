package com.muselee.harkplayer.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.muselee.harkplayer.data.Http
import com.muselee.harkplayer.data.PikFile
import com.muselee.harkplayer.data.PikPak
import com.muselee.harkplayer.data.PikReference
import com.muselee.harkplayer.data.QuarkShare.formatSize
import com.muselee.harkplayer.download.DownloadCenter
import com.muselee.harkplayer.download.MediaSource
import com.muselee.harkplayer.download.PikPakOwnSource
import com.muselee.harkplayer.download.PikPakSource
import com.muselee.harkplayer.log.AppLog
import com.muselee.harkplayer.player.ParallelProxy
import com.muselee.harkplayer.player.PlayerLauncher
import kotlinx.coroutines.launch

/** PikPak share links and magnets, all with the one account from Settings. */
@Composable
fun PikPakSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var share by remember { mutableStateOf<PikPak.ShareSession?>(null) }
    val path = remember { mutableStateListOf<Pair<String, String>>() }
    var files by remember { mutableStateOf<List<PikFile>>(emptyList()) }
    var magnetMode by remember { mutableStateOf(false) }
    var refs by remember { mutableStateOf(PikPak.references()) }

    fun run(block: suspend () -> Unit) {
        scope.launch {
            busy = true; error = null
            runCatching { block() }.onFailure { error = it.message ?: "网络错误"; AppLog.e("PikPak", "操作失败", it) }
            busy = false; status = null
        }
    }

    fun sourceOf(f: PikFile): MediaSource =
        if (magnetMode) PikPakOwnSource(f.id) else PikPakSource(share!!.link.shareId, share!!.link.passCode, f.id)

    fun play(f: PikFile) = run {
        status = if (PikPak.loggedIn && !magnetMode) "秒存取完整地址…" else "获取地址…"
        val (url, temp) = if (magnetMode) PikPak.ownFileUrl(f.id) to null
        else {
            val p = PikPak.play(share!!.link.shareId, share!!.passCodeToken, f.id)
            if (p.partial) toast(context, "未登录：这个文件只能看前一部分，登录 PikPak 可看完整")
            p.url to p.tempId
        }
        val local = ParallelProxy.get(Http.client).register(url, mapOf("User-Agent" to PikPak.UA), sourceOf(f), f.name)
        PlayerLauncher.playlist(context, "", listOf(f.name), listOf(local), 0, mpv = true, tempIds = listOfNotNull(temp))
    }

    fun openDir(id: String, name: String) = run {
        files = PikPak.listShare(share!!, id); path += id to name
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("PikPak 分享 / 磁力云播", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Text(if (PikPak.loggedIn) "已登录 ${PikPak.username}：分享视频秒存取完整地址，看完自动彻底删除，不占网盘"
            else "未登录：分享里的大文件只能看前一部分，磁力云播需要登录（设置 → PikPak）",
            style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(value = text, onValueChange = { text = it }, maxLines = 3,
            placeholder = { Text("粘贴 mypikpak.com/s/… 分享链接或 magnet: 磁力") }, modifier = Modifier.fillMaxWidth())
        Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
            if (PikPak.isMagnet(text)) run {
                magnetMode = true; share = null; path.clear()
                files = PikPak.magnet(text) { status = it }
                if (files.isEmpty()) error = "磁力里没有视频"
            } else {
                val link = PikPak.parseLink(text)
                if (link == null) { error = "没识别到 PikPak 分享链接或磁力"; return@Button }
                run {
                    magnetMode = false
                    val s = PikPak.openShare(link); share = s; path.clear()
                    files = PikPak.listShare(s, link.parentId); path += link.parentId to "根目录"
                }
            }
        }) { Text("解析") }
        if (busy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(); status?.let { Text(it) }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (!magnetMode && path.size > 1) TextButton(onClick = {
            path.removeAt(path.lastIndex); val (id, name) = path.removeAt(path.lastIndex); openDir(id, name)
        }) { Text("← 返回上级") }

        val videos = files.filter { it.isVideo }
        if (videos.size > 1) OutlinedButton(onClick = {
            DownloadCenter.enqueueAll(context, videos.map { it.name to sourceOf(it) }); toast(context, "已加入 ${videos.size} 个下载")
        }, modifier = Modifier.fillMaxWidth()) { Text("一键下载 ${videos.size} 个视频") }

        files.filter { it.isDir || it.isVideo }.forEach { f ->
            Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { if (f.isDir) openDir(f.id, f.name) else play(f) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (f.isDir) "📁" else "▶")
                Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (!f.isDir) {
                    Text(formatSize(f.size), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { DownloadCenter.enqueue(context, f.name, sourceOf(f)); toast(context, "已加入下载") }) { Text("下载") }
                    if (!magnetMode) TextButton(onClick = {
                        val s = share ?: return@TextButton
                        PikPak.saveReference(PikReference(s.link.shareId, s.link.passCode, f.id, f.name, f.size, System.currentTimeMillis()))
                        refs = PikPak.references(); toast(context, "已以引用保存")
                    }) { Text("引用") }
                }
            }
        }

        if (refs.isNotEmpty()) {
            Text("引用保存（不占网盘）", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            refs.sortedByDescending { it.savedAt }.forEach { r ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(r.name, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = { playRef(context, r, ::run) }) { Text("播放") }
                    TextButton(onClick = { DownloadCenter.enqueue(context, r.name, PikPakSource(r.shareId, r.passCode, r.fileId)) }) { Text("下载") }
                    TextButton(onClick = { PikPak.removeReference(r); refs = PikPak.references() }) { Text("移除") }
                }
            }
        }
    }
}

private fun playRef(context: Context, r: PikReference, run: (suspend () -> Unit) -> Unit) = run {
    val p = PikPak.playReference(r)
    val local = ParallelProxy.get(Http.client).register(p.url, mapOf("User-Agent" to PikPak.UA), PikPakSource(r.shareId, r.passCode, r.fileId), r.name)
    PlayerLauncher.playlist(context, "", listOf(r.name), listOf(local), 0, mpv = true, tempIds = listOfNotNull(p.tempId))
}
