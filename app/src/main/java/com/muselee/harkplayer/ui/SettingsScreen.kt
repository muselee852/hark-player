package com.muselee.harkplayer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.muselee.harkplayer.player.DecoderInfo

@Composable
fun SettingsScreen(state: UiState, vm: MainViewModel, modifier: Modifier) {
    var url by remember(state.subscriptionUrl) { mutableStateOf(state.subscriptionUrl) }
    val decoders = remember { runCatching { DecoderInfo.rows() }.getOrDefault(emptyList()) }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("订阅（每行一个地址）", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(value = url, onValueChange = { url = it }, singleLine = false,
            placeholder = { Text("https://…/config.json\nhttps://…/subscription.json") }, modifier = Modifier.fillMaxWidth())
        Button(onClick = { if (url.isNotBlank()) vm.loadSubscription(url) }, enabled = !state.loadingConfig,
            modifier = Modifier.fillMaxWidth()) {
            if (state.loadingConfig) CircularProgressIndicator(Modifier.padding(2.dp)) else Text("保存并加载")
        }
        state.config?.let { c ->
            Text("片源 ${c.sites.count { it.supported }} 个可用 / 共 ${c.sites.size} 个；直播源 ${c.lives.size} 个",
                style = MaterialTheme.typography.bodySmall)
        }
        Text("支持 TVBox 格式的 json（含注释、Base64），片源支持苹果CMS JSON/XML 接口；jar 爬虫源暂不支持。" +
            "也支持 i短剧（idj1）JS 插件：插件订阅（subscription.json）或单个 .idjplugin / .pandaplugin 地址。",
            style = MaterialTheme.typography.bodySmall)
        PluginSettings(state.config?.sites.orEmpty())

        PikPakAccount()

        QuarkAccountUi()

        Text("日志", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Text("操作、播放、下载、网络错误和崩溃都会记录，遇到问题打开日志复制或分享给我。", style = MaterialTheme.typography.bodySmall)
        val ctx = androidx.compose.ui.platform.LocalContext.current
        Button(onClick = { ctx.startActivity(android.content.Intent(ctx, LogActivity::class.java)) }, modifier = Modifier.fillMaxWidth()) { Text("查看日志") }

        Text("本机解码能力", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        decoders.forEach { r ->
            Row(Modifier.fillMaxWidth()) {
                Text(r.format, modifier = Modifier.weight(1f))
                Text(
                    when {
                        r.decoder == "不支持" -> "不支持"
                        r.hardware && r.can4k60 -> "硬解 · 4K60"
                        r.hardware -> "硬解"
                        else -> "软解"
                    },
                    color = if (r.hardware && r.can4k60) Color(0xFF81C784) else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Text("播放内核：Media3 ExoPlayer 硬件解码优先，FFmpeg 补充 DTS/TrueHD/AC3 等音频。播放时点“信息”可看分辨率、帧率、解码器和丢帧。",
            style = MaterialTheme.typography.bodySmall)
    }
}
