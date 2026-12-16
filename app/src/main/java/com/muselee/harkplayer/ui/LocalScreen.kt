package com.muselee.harkplayer.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.muselee.harkplayer.player.MpvPlayerActivity
import com.muselee.harkplayer.player.PlayerLauncher

@Composable
fun LocalScreen(modifier: Modifier) {
    val context = LocalContext.current
    var url by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            context.startActivity(
                Intent(context, MpvPlayerActivity::class.java).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            )
        }
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("本地视频", style = MaterialTheme.typography.titleMedium)
        Button(onClick = { picker.launch(arrayOf("video/*")) }, modifier = Modifier.fillMaxWidth()) {
            Text("选择手机里的视频文件")
        }
        Text("本地视频用 mpv 内核：原盘 Remux（MKV / M2TS）、HEVC 10bit、4K HDR、TrueHD / DTS-HD、PGS 字幕。也可以在文件管理器里用“Hark影视”打开。",
            style = MaterialTheme.typography.bodySmall)

        Text("网络地址", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        OutlinedTextField(value = url, onValueChange = { url = it }, singleLine = true,
            placeholder = { Text("m3u8 / mp4 / rtsp 链接") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { if (url.isNotBlank()) PlayerLauncher.playlist(context, "", listOf("网络视频"), listOf(url.trim()), 0) },
            modifier = Modifier.fillMaxWidth()) { Text("播放") }

        Text("网页嗅探", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Button(onClick = { context.startActivity(Intent(context, SniffActivity::class.java)) }, modifier = Modifier.fillMaxWidth()) {
            Text("打开内置浏览器嗅探视频")
        }

        QuarkSection()
        PikPakSection()
    }
}
