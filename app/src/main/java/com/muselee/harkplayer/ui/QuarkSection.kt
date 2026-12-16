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
import com.muselee.harkplayer.data.QuarkFile
import com.muselee.harkplayer.data.QuarkShare
import com.muselee.harkplayer.player.PlayerLauncher
import com.muselee.harkplayer.player.ParallelProxy
import com.muselee.harkplayer.data.Http
import kotlinx.coroutines.launch
import androidx.compose.material3.OutlinedButton
import com.muselee.harkplayer.download.DownloadCenter
import com.muselee.harkplayer.download.Sources

/** Paste a Quark share link, browse it anonymously and play a video with mpv. */
@Composable
fun QuarkSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var session by remember { mutableStateOf<QuarkShare.Session?>(null) }
    val path = remember { mutableStateListOf<Pair<String, String>>() } // fid to name
    var files by remember { mutableStateOf<List<QuarkFile>>(emptyList()) }

    fun run(block: suspend () -> Unit) {
        scope.launch {
            busy = true; error = null
            runCatching { block() }.onFailure { error = it.message ?: "网络错误" }
            busy = false
        }
    }

    fun openDir(fid: String, name: String) = run {
        val s = session ?: return@run
        files = QuarkShare.list(s, fid)
        path += fid to name
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("夸克分享（16 线程 × 8MB 加速，边看边缓存）", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        OutlinedTextField(value = text, onValueChange = { text = it }, maxLines = 3,
            placeholder = { Text("粘贴夸克分享链接（可带提取码）") }, modifier = Modifier.fillMaxWidth())
        Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
            val link = QuarkShare.parseLink(text)
            if (link == null) { error = "没识别到 pan.quark.cn/s/ 链接"; return@Button }
            run {
                val s = QuarkShare.open(link)
                session = s
                path.clear()
                files = QuarkShare.list(s, "0")
                path += "0" to "根目录"
            }
        }) { Text("解析") }

        if (busy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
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
                val s = session ?: return@OutlinedButton
                DownloadCenter.enqueueAll(context, videos.map { it.name to Sources.quark(s, it) })
                toast(context, "已加入 ${videos.size} 个下载")
            }, modifier = Modifier.fillMaxWidth()) { Text("一键下载本目录 ${videos.size} 个视频") }
        }
        files.filter { it.isDir || it.isVideo }.forEach { f ->
            Row(
                Modifier.fillMaxWidth().clickable(enabled = !busy) {
                    if (f.isDir) openDir(f.fid, f.name)
                    else run {
                        val s = session ?: return@run
                        val url = QuarkShare.playUrl(s, f)
                        // 16 parallel connections x 8 MB chunks through a local proxy (guest links throttle per connection).
                        val local = ParallelProxy.get(Http.client).register(url,
                            mapOf("User-Agent" to QuarkShare.USER_AGENT, "Referer" to QuarkShare.REFERER),
                            Sources.quark(s, f), f.name)
                        PlayerLauncher.playlist(context, "", listOf(f.name), listOf(local), 0, mpv = true)
                    }
                }.padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(if (f.isDir) "📁" else "▶")
                Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (!f.isDir) {
                    Text(QuarkShare.formatSize(f.size), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { session?.let { DownloadCenter.enqueue(context, f.name, Sources.quark(it, f)); toast(context, "已加入下载") } }) { Text("下载") }
                }
            }
        }
        if (session != null && files.none { it.isDir || it.isVideo } && !busy && error == null) {
            Text("这个目录里没有视频", style = MaterialTheme.typography.bodySmall)
        }
    }
}
