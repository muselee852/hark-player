package com.muselee.harkplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.muselee.harkplayer.data.SourceCatalog
import com.muselee.harkplayer.data.Vod
import com.muselee.harkplayer.ui.theme.Cinema

/** 搜索: box + 取消, history chips, progress line, 全部 / per-source tabs, result rows, 搜索全部片源. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(state: UiState, search: SearchUi, vm: MainViewModel, modifier: Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var text by remember(search.keyword) { mutableStateOf(search.keyword) }
    var tab by remember(search.keyword) { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (search.keyword.isEmpty()) runCatching { focus.requestFocus() } }
    val sites = state.visibleSites
    val rest = remember(sites, search.asked) { SourceCatalog.searchRest(sites, search.asked).size }

    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).raised(RoundedCornerShape(50), 4.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                Box(Modifier.weight(1f).padding(start = 8.dp)) {
                    if (text.isEmpty()) Text("搜索片名", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    BasicTextField(text, { text = it }, singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { vm.search(text) }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus))
                }
            }
            TextButton(onClick = vm::closeSearch) { Text("取消", color = MaterialTheme.colorScheme.onSurface) }
        }

        if (search.keyword.isEmpty()) {
            if (state.searchHistory.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("搜索历史", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = vm::clearSearchHistory) { Text("清除", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.searchHistory.forEach { k -> Chip(k, false) { text = k; vm.search(k) } }
                }
            } else Text("先搜常用和最近用过的片源，再按需搜索全部。", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
            return@Column
        }

        Text("已搜 ${search.done}/${search.total} 个片源 · 找到 ${search.found} 个结果", style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (search.running) LinearProgressIndicator(progress = { if (search.total > 0) search.done.toFloat() / search.total else 0f },
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.fillMaxWidth().height(2.dp))

        val withHits = search.results.filter { it.videos.isNotEmpty() }
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Chip("全部 ${search.found}", tab == null) { tab = null } }
            items(withHits, key = { it.site.key }) { r -> Chip("${r.site.name} ${r.videos.size}", tab == r.site.key) { tab = r.site.key } }
        }
        val rows = withHits.filter { tab == null || it.site.key == tab }.flatMap { r -> r.videos.map { r.site.name to it } }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(rows.size, key = { i -> "${rows[i].second.siteKey}|${rows[i].second.id}|$i" }) { i ->
                val (siteName, v) = rows[i]
                ResultRow(v, siteName) { vm.openVod(context, v) }
            }
            if (rows.isEmpty() && !search.running) item {
                StateCard(if (search.total == 0) "没有可以搜索的片源（片源都不支持搜索，或都被关掉了）。" else "在已搜的片源里没找到「${search.keyword}」。")
            }
            if (rest > 0) item {
                OutlinedButton(onClick = vm::searchAll, modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text("搜索全部片源（还剩 $rest 个）") }
            }
        }
    }
}

@Composable
private fun ResultRow(v: Vod, siteName: String, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        AsyncImage(model = imageModel(v.pic, v.picHeaders), contentDescription = v.name, contentScale = ContentScale.Crop,
            modifier = Modifier.width(64.dp).height(90.dp).softShadow(RoundedCornerShape(10.dp), 4.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(v.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = listOf(v.year, v.typeName, v.remarks).filter { it.isNotBlank() }.joinToString(" · ")
            if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("来源：$siteName", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}
