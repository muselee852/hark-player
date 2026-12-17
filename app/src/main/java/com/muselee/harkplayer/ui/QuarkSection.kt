package com.muselee.harkplayer.ui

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
import com.muselee.harkplayer.data.QuarkAccount
import com.muselee.harkplayer.data.QuarkFile
import com.muselee.harkplayer.data.QuarkShare
import com.muselee.harkplayer.download.DownloadCenter
import com.muselee.harkplayer.download.MediaSource
import com.muselee.harkplayer.download.QuarkOwnSource
import com.muselee.harkplayer.download.Sources
import com.muselee.harkplayer.log.AppLog
import com.muselee.harkplayer.player.SourcePlayer
import kotlinx.coroutines.launch

/**
 * Quark share links (and, when logged in, the user's own drive).
 * Logged in: original file via 转存 + /file/download, adaptive multi-connection + read-ahead.
 * Guest: share preview link through the same proxy.
 */
@Composable
fun QuarkSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var session by remember { mutableStateOf<QuarkShare.Session?>(null) }
    var own by remember { mutableStateOf(false) } // browsing the user's own drive
    val path = remember { mutableStateListOf<Pair<String, String>>() } // fid to name
    var files by remember { mutableStateOf<List<QuarkFile>>(emptyList()) }

    fun run(block: suspend () -> Unit) {
        scope.launch {
            busy = true; error = null
            runCatching { block() }.onFailure { error = it.message ?: "网络错误"; AppLog.e("Quark", "操作失败", it) }
            busy = false; status = null
        }
    }

    suspend fun list(fid: String) = if (own) QuarkAccount.listOwn(fid) else QuarkShare.list(session!!, fid)

    fun openDir(fid: String, name: String) = run {
        files = list(fid)
        path += fid to name
    }

    fun sourceOf(f: QuarkFile): MediaSource = if (own) QuarkOwnSource(f.fid) else Sources.quark(session!!, f)

    fun play(f: QuarkFile) = run {
        status = if (QuarkAccount.loggedIn) (if (own) "取原画地址…" else "转存到网盘取原画地址…") else "获取预览地址…"
        SourcePlayer.play(context, f.name, sourceOf(f))
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(if (QuarkAccount.loggedIn) "夸克（已登录：原画多线程 + 预读缓存）" else "夸克分享（未登录：预览链接，设置里登录更快）",
            style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        OutlinedTextField(value = text, onValueChange = { text = it }, maxLines = 3,
            placeholder = { Text("粘贴夸克分享链接（可带提取码）") }, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy, modifier = Modifier.weight(1f), onClick = {
                val link = QuarkShare.parseLink(text)
                if (link == null) { error = "没识别到 pan.quark.cn/s/ 链接"; return@Button }
                run {
                    val s = QuarkShare.open(link)
                    session = s; own = false
                    path.clear()
                    files = QuarkShare.list(s, "0")
                    path += "0" to "根目录"
                }
            }) { Text("解析") }
            if (QuarkAccount.loggedIn) OutlinedButton(enabled = !busy, modifier = Modifier.weight(1f), onClick = {
                own = true; path.clear()
                run { files = QuarkAccount.listOwn("0"); path += "0" to "我的网盘" }
            }) { Text("我的网盘") }
        }

        if (busy) {
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        if (path.size > 1) {
            TextButton(onClick = {
                path.removeAt(path.lastIndex)
                val (fid, name) = path.removeAt(path.lastIndex)
                openDir(fid, name)
            }) { Text("← 返回上级（${path[path.lastIndex - 1].second}）") }
        }
        val videos = files.filter { it.isVideo }
        if (videos.size > 1) {
            OutlinedButton(onClick = {
                DownloadCenter.enqueueAll(context, videos.map { it.name to sourceOf(it) })
                toast(context, "已加入 ${videos.size} 个下载")
            }, modifier = Modifier.fillMaxWidth()) { Text("一键下载本目录 ${videos.size} 个视频") }
        }
        files.filter { it.isDir || it.isVideo }.forEach { f ->
            Row(
                Modifier.fillMaxWidth().clickable(enabled = !busy) { if (f.isDir) openDir(f.fid, f.name) else play(f) }
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(if (f.isDir) "📁" else "▶")
                Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (!f.isDir) {
                    Text(QuarkShare.formatSize(f.size), style = MaterialTheme.typography.bodySmall)
                    // 先缓存再看: fills the cache with all connections; progress / ETA in 下载 tab, play anytime.
                    TextButton(onClick = { DownloadCenter.enqueue(context, f.name, sourceOf(f), cacheOnly = true); toast(context, "开始先缓存，在“下载”页看进度") }) { Text("先缓存") }
                    TextButton(onClick = { DownloadCenter.enqueue(context, f.name, sourceOf(f)); toast(context, "已加入下载") }) { Text("下载") }
                }
            }
        }
        if ((session != null || own) && files.none { it.isDir || it.isVideo } && !busy && error == null) {
            Text("这个目录里没有视频", style = MaterialTheme.typography.bodySmall)
        }
    }
}
