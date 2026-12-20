package com.muselee.harkplayer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.muselee.harkplayer.log.AppLog
import com.muselee.harkplayer.ui.theme.AppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Shows the app log (newest at the bottom) with copy / share / clear. */
class LogActivity : ComponentActivity() {
    /**
     * Shares the log as a .txt file. Sent as text, a log this long is over Android's size limit for one hand-over
     * between apps (about 1 MB, and 200k characters is ~400 KB before the share sheet copies it again), so the
     * share sheet failed or the receiving app got nothing.
     */
    private fun shareLog(text: String) {
        runCatching {
            val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
            val file = java.io.File(dir, "Hark影视日志.txt").apply { writeText(text) }
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.share", file)
            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Hark影视日志")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = ClipData.newRawUri("log", uri)
            startActivity(Intent.createChooser(send, "分享日志"))
        }.onFailure { toast(this, "分享失败：${it.message}") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize()) {
                    var text by remember { mutableStateOf("加载中…") }
                    var reload by remember { mutableStateOf(0) }
                    val scroll = rememberScrollState()
                    LaunchedEffect(reload) {
                        text = withContext(Dispatchers.IO) { AppLog.read() }.ifEmpty { "暂无日志" }
                        scroll.scrollTo(scroll.maxValue)
                    }
                    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                        Row {
                            TextButton(onClick = { reload++ }) { Text("刷新") }
                            TextButton(onClick = {
                                getSystemService(ClipboardManager::class.java).// Chat inputs keep only the first ~36 KB of a paste (user 12-20 got 06:42-07:17, not his 09:29 test),
                                // so copy just the newest part; 分享 still sends the whole log as a file.
                                setPrimaryClip(ClipData.newPlainText("log", text.takeLast(30_000)))
                                toast(this@LogActivity, "已复制最新一段；要完整日志请点「分享」")
                            }) { Text("复制") }
                            TextButton(onClick = { shareLog(text) }) { Text("分享") }
                            TextButton(onClick = { AppLog.clear(); text = "已清空" }) { Text("清空") }
                        }
                        SelectionContainer(Modifier.weight(1f)) {
                            Text(text, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp,
                                modifier = Modifier.fillMaxSize().verticalScroll(scroll).horizontalScroll(rememberScrollState()).padding(8.dp))
                        }
                    }
                }
            }
        }
    }
}
