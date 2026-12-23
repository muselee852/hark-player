package com.muselee.harkplayer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.muselee.harkplayer.data.PikPak
import com.muselee.harkplayer.data.QuarkAccount
import com.muselee.harkplayer.data.Settings
import com.muselee.harkplayer.player.DecoderInfo
import com.muselee.harkplayer.ui.theme.Cinema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 设置: 订阅与插件 (+ 一键更新插件), 网盘账号, 清理缓存 / 关于. Everything else lives on its sub-page. */
@Composable
fun SettingsScreen(state: UiState, vm: MainViewModel, open: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var cacheTick by remember { mutableIntStateOf(0) }
    val cacheBytes by produceState(-1L, cacheTick) {
        // Images/http live in cacheDir, videos in BlockCache (external files): the row and 清理 cover both (apksim 12-23: 47.7 MB shown, 85 MB video cache left).
        value = withContext(Dispatchers.IO) { sizeOf(context.cacheDir) + runCatching { com.muselee.harkplayer.download.BlockCache.usedBytes() }.getOrDefault(0L) }
    }
    var confirmClear by remember { mutableStateOf(false) }
    var showFailed by remember { mutableStateOf(false) }
    val subs = Settings.urls(state.subscriptionUrl).size
    val sites = state.config?.sites.orEmpty().filterNot { it.key in state.removed }
    val u = state.update
    // 一键更新插件 just ran: subscription plugins the 插件 list does not show, and why (user 12-19: "29 个只装上 27").
    val missing = remember(u.result, sites, state.removed) {
        com.muselee.harkplayer.data.PluginUpdate.missing(u.result?.plugins.orEmpty(), sites.map { it.key }.toSet(), state.removed)
    }
    var showMissing by remember { mutableStateOf(false) }
    val tasks by com.muselee.harkplayer.download.DownloadCenter.tasks.collectAsState()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        PageTopBar("设置", onBack)
        ListGroup("订阅与插件") {
            ListRow(null, "我的订阅", if (subs == 0) "未添加" else "$subs 个") { open(Pages.SUBSCRIPTIONS) }
            ListRow(null, "插件", if (sites.isEmpty()) "" else "${sites.size} 个", divider = false) { open(Pages.PLUGINS) }
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                PrimaryButton(if (u.running) "更新中 ${u.done}/${u.total.coerceAtLeast(u.done)}" else "一键更新插件",
                    Modifier.fillMaxWidth(), enabled = !u.running && subs > 0) { vm.updatePlugins() }
                val line = if (state.lastUpdate.isNotEmpty()) "上次更新：${state.lastUpdate}" else ""
                if (line.isNotEmpty()) Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(line, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (u.result?.failed?.isNotEmpty() == true) TextButton(onClick = { showFailed = true }) { Text("查看失败", style = MaterialTheme.typography.labelSmall) }
                    if (missing.isNotEmpty()) TextButton(onClick = { showMissing = true }) { Text("${missing.size} 个没显示", style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
        ListGroup("网盘账号") {
            ListRow(null, "夸克网盘", if (QuarkAccount.loggedIn) "已登录" else "未登录") { open(Pages.QUARK) }
            ListRow(null, "PikPak", if (PikPak.loggedIn) "已登录" else "未登录", divider = false) { open(Pages.PIKPAK) }
        }
        ListGroup("") {
            ListRow(null, "下载管理", if (tasks.isEmpty()) "" else "${tasks.size} 个任务") { open(Pages.DOWNLOADS) }
            ListRow(null, "清理缓存", if (cacheBytes < 0) "" else mb(cacheBytes)) { confirmClear = true }
            ListRow(null, "关于", versionName(context), divider = false) { open(Pages.ABOUT) }
        }
    }

    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false },
        title = { Text("清理缓存") }, text = { Text("删除图片和播放的临时缓存（${mb(cacheBytes.coerceAtLeast(0))}），不影响订阅、历史和收藏。") },
        confirmButton = { TextButton(onClick = { confirmClear = false; context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }; runCatching { com.muselee.harkplayer.download.BlockCache.clear() }; cacheTick++ }) { Text("清理") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } })
    if (showFailed) AlertDialog(onDismissRequest = { showFailed = false }, title = { Text("更新失败的插件") },
        text = { Text(u.result?.failed.orEmpty().joinToString("\n") + "\n\n它们继续使用旧版本。") },
        confirmButton = { TextButton(onClick = { showFailed = false }) { Text("知道了") } })
    if (showMissing) AlertDialog(onDismissRequest = { showMissing = false }, title = { Text("没显示的插件") },
        text = { Text(missing.joinToString("\n") { "${it.first}：${it.second}" }) },
        confirmButton = { TextButton(onClick = { showMissing = false }) { Text("知道了") } },
        dismissButton = if (missing.any { it.second == "你在插件页删过" }) ({ TextButton(onClick = { showMissing = false; vm.restoreRemoved() }) { Text("恢复删过的") } }) else null)
}

/** 我的订阅: the subscription urls; add / edit / delete, then 保存并加载. */
@Composable
fun SubscriptionsPage(state: UiState, vm: MainViewModel, onBack: () -> Unit) {
    val urls = remember(state.subscriptionUrl) { mutableStateListOf<String>().apply { addAll(Settings.urls(state.subscriptionUrl)) } }
    var input by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Int?>(null) }
    val changed = urls.toList() != Settings.urls(state.subscriptionUrl)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        PageTopBar("我的订阅", onBack)
        if (urls.isNotEmpty()) ListGroup(null) {
            urls.forEachIndexed { i, u ->
                Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(u, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f).padding(vertical = 12.dp))
                    TextButton(onClick = { editing = i; input = u }) { Text("改", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    IconButton(onClick = { urls.removeAt(i); if (editing == i) { editing = null; input = "" } }) {
                        Icon(Icons.Default.Close, "删除", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(value = input, onValueChange = { input = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(if (editing != null) "修改地址" else "粘贴订阅地址 https://…") },
                trailingIcon = {
                    if (input.isNotBlank()) TextButton(onClick = {
                        val v = input.trim()
                        editing?.let { urls[it] = v } ?: run { if (v !in urls) urls.add(v) }
                        editing = null; input = ""
                    }) { Text(if (editing != null) "确定" else "添加") }
                })
            Text("支持 TVBox 配置、i短剧插件订阅和单个插件地址。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PrimaryButton("保存并加载", Modifier.fillMaxWidth(), enabled = changed && !state.loadingConfig) { vm.saveSubscriptions(urls.toList()); onBack() }
        }
    }
}

@Composable
fun AccountPage(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTopBar(title, onBack)
        Column(Modifier.padding(horizontal = 16.dp)) { content() }
    }
}

/** 关于: version, 日志, 本机解码能力 (folded). */
@Composable
fun AboutPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var decoders by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        PageTopBar("关于", onBack)
        ListGroup(null) {
            ListRow(null, "版本", versionName(context), onClick = null)
            ListRow(null, "查看日志") { context.startActivity(android.content.Intent(context, LogActivity::class.java)) }
            ListRow(null, "本机解码能力", if (decoders) "收起" else "", divider = false) { decoders = !decoders }
        }
        if (decoders) {
            val rows = remember { runCatching { DecoderInfo.rows() }.getOrDefault(emptyList()) }
            Column(Modifier.padding(horizontal = 26.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                rows.forEach { r ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(r.format, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Text(when {
                            r.decoder == "不支持" -> "不支持"
                            r.hardware && r.can4k60 -> "硬解 · 4K60"
                            r.hardware -> "硬解"
                            else -> "软解"
                        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private fun sizeOf(f: File): Long = if (f.isDirectory) f.listFiles()?.sumOf(::sizeOf) ?: 0 else f.length()

private fun mb(bytes: Long): String = if (bytes < 1 shl 20) "${bytes / 1024} KB" else "%.1f MB".format(bytes / 1048576.0)

private fun versionName(context: android.content.Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
