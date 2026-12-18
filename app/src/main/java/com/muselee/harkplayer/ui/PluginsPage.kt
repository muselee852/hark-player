package com.muselee.harkplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.muselee.harkplayer.data.Site
import com.muselee.harkplayer.data.SourceGroup
import com.muselee.harkplayer.plugin.Plugins
import com.muselee.harkplayer.ui.theme.Cinema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Group order on the 插件 page. */
private val ORDER = listOf(SourceGroup.SHORT, SourceGroup.VIDEO, SourceGroup.LIVE, SourceGroup.OTHER)

/**
 * 插件: one grey line of counts, search, 全部 / 已启用, collapsible type groups with 全停 / 全开, one row per source with a
 * status dot, a switch and a ··· menu (更新此插件 / 置顶常用 / 设置与登录 / 删除). ⟳ = 一键更新插件, + = add a url.
 */
@Composable
fun PluginsPage(state: UiState, vm: MainViewModel, onBack: () -> Unit) {
    val all = state.config?.sites.orEmpty().filterNot { it.key in state.removed }
    var query by remember { mutableStateOf("") }
    var onlyEnabled by remember { mutableStateOf(false) }
    val folded = remember { mutableStateMapOf<SourceGroup, Boolean>() }
    var adding by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf<Site?>(null) }
    // Plugins that declare a login and have no saved cookies yet: tagged 需登录.
    val needLogin by produceState(emptySet<String>(), all) {
        value = withContext(Dispatchers.IO) {
            all.filter { it.type == Site.PLUGIN && Plugins.manifest(it.api)?.login == true && runCatching { !Plugins.host(it.api).hasCookies() }.getOrDefault(true) }
                .map { it.key }.toSet()
        }
    }
    val enabled = { s: Site -> s.supported && s.key !in state.disabled }
    val shown = all.filter { (!onlyEnabled || enabled(it)) && (query.isBlank() || it.name.contains(query.trim(), true) || it.from.contains(query.trim(), true)) }
    val u = state.update

    Column(Modifier.fillMaxSize()) {
        PageTopBar("插件", onBack, centered = true) {
            IconButton(onClick = { vm.updatePlugins() }, enabled = !u.running) { Icon(Icons.Default.Refresh, "一键更新插件") }
            IconButton(onClick = { adding = true }) { Icon(Icons.Default.Add, "添加地址") }
        }
        Text(if (u.running) "更新中 ${u.done}/${u.total.coerceAtLeast(u.done)}" else "已启用 ${all.count(enabled)}/${all.size}",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterHorizontally))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).raised(RoundedCornerShape(50), 4.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            Box(Modifier.weight(1f).padding(start = 8.dp)) {
                if (query.isEmpty()) Text("搜索插件名或来源", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                BasicTextField(query, { query = it }, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), modifier = Modifier.fillMaxWidth())
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip("全部", !onlyEnabled) { onlyEnabled = false }
            Chip("已启用", onlyEnabled) { onlyEnabled = true }
            Spacer(Modifier.weight(1f))
            val anyOpen = ORDER.any { folded[it] != true }
            Text(if (anyOpen) "全收起" else "全展开", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clickable { ORDER.forEach { g -> folded[g] = anyOpen } }.padding(6.dp))
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (all.isEmpty()) item { StateCard("还没有插件。点右上角 + 添加订阅或插件地址。") }
            ORDER.forEach { g ->
                val list = shown.filter { (state.groups[it.key] ?: SourceGroup.VIDEO) == g }
                if (list.isEmpty()) return@forEach
                item(key = g.name) {
                    val total = all.filter { (state.groups[it.key] ?: SourceGroup.VIDEO) == g }
                    GroupCard(g.label, total.count(enabled), total.size, folded[g] == true, { folded[g] = folded[g] != true },
                        anyOn = total.any(enabled), onAll = { on -> vm.setEnabled(total.filter { it.supported }.map { it.key }, on) }) {
                        list.forEach { s -> PluginRow(s, state, s.key in needLogin, vm) { options = s } }
                    }
                }
            }
            if (state.removed.isNotEmpty()) item {
                Text("已删除 ${state.removed.size} 个 · 恢复", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().clickable { vm.restoreRemoved() }.padding(12.dp))
            }
        }
    }

    if (adding) AddUrlDialog(onDismiss = { adding = false }) { vm.addSubscription(it); adding = false }
    options?.let { s ->
        val m = Plugins.manifest(s.api)
        if (m != null) AlertDialog(onDismissRequest = { options = null }, title = { Text(m.name) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { PluginOptions(m) } },
            confirmButton = { TextButton(onClick = { options = null }) { Text("完成") } })
    }
}

@Composable
private fun GroupCard(name: String, on: Int, total: Int, folded: Boolean, toggle: () -> Unit, anyOn: Boolean, onAll: (Boolean) -> Unit,
                      content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().raised(RoundedCornerShape(16.dp))) {
        Row(Modifier.fillMaxWidth().clickable(onClick = toggle).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(if (folded) "▸" else "▾", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(18.dp))
            Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text("  $on/$total", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { onAll(!anyOn) }) { Text(if (anyOn) "全停" else "全开", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (!folded) content()
    }
}

@Composable
private fun PluginRow(s: Site, state: UiState, needLogin: Boolean, vm: MainViewModel, onOptions: () -> Unit) {
    val on = s.supported && s.key !in state.disabled
    val failed = !s.supported || s.key in state.failedSites
    var menu by remember { mutableStateOf(false) }
    val manifest = if (s.type == Site.PLUGIN) Plugins.manifest(s.api) else null
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 2.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(when {
            failed -> MaterialTheme.colorScheme.error
            on -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.outline
        }))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                val tag = when { !s.supported -> "失效"; needLogin -> "需登录"; else -> "" }
                if (manifest?.adult == true) Text("18+", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp))
                if (tag.isNotEmpty()) Text(tag, style = MaterialTheme.typography.labelSmall, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp))
            }
            val kind = manifest?.let { "v${it.version}" } ?: when { s.isJsSpider -> "JS 爬虫"; s.isJarSpider -> "jar 爬虫"; s.type == Site.PLUGIN -> "插件"; else -> "苹果CMS" }
            val status = when { !s.supported -> s.unsupportedReason; s.key in state.failedSites -> "加载失败"; !on -> "已关闭"; else -> "正常" }
            Text(listOf(kind, s.from, status).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Switch(checked = on, enabled = s.supported, onCheckedChange = { vm.setEnabled(listOf(s.key), it) },
            colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.primary, checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                uncheckedThumbColor = MaterialTheme.colorScheme.outline, uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant), modifier = Modifier.height(28.dp))
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreHoriz, "更多", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (s.supported) DropdownMenuItem(text = { Text("更新此插件") }, onClick = { menu = false; vm.updatePlugins(s) })
                if (s.supported) DropdownMenuItem(text = { Text(if (s.key in state.starred) "取消置顶" else "置顶常用") }, onClick = { menu = false; vm.toggleStar(s) })
                if (manifest != null && (manifest.settings.isNotEmpty() || manifest.login))
                    DropdownMenuItem(text = { Text("设置与登录") }, onClick = { menu = false; onOptions() })
                DropdownMenuItem(text = { Text("删除", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; vm.removeSite(s) })
            }
        }
    }
}

@Composable
private fun AddUrlDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var url by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("添加地址") },
        text = { OutlinedTextField(value = url, onValueChange = { url = it }, singleLine = true, placeholder = { Text("订阅或插件地址 https://…") }) },
        confirmButton = { TextButton(onClick = { if (url.isNotBlank()) onAdd(url) }, enabled = url.startsWith("http")) { Text("添加") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}
