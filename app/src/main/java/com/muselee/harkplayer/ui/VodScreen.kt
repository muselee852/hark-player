package com.muselee.harkplayer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import com.muselee.harkplayer.data.Vod

@Composable
fun VodScreen(state: UiState, vm: MainViewModel, modifier: Modifier, onGoSettings: () -> Unit) {
    val vod = state.selectedVod
    if (vod != null) {
        BackHandler { vm.closeVod() }
        VodDetail(vod, state.loadingDetail, vm, modifier = modifier)
        return
    }
    val config = state.config
    if (config == null) {
        Column(modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (state.loadingConfig) CircularProgressIndicator()
            else {
                Text("还没有订阅。去设置里填入 .json 订阅地址。")
                Button(onClick = onGoSettings, modifier = Modifier.padding(top = 12.dp)) { Text("去设置") }
            }
        }
        return
    }

    if (config.sites.isEmpty() && config.choices.isNotEmpty()) {
        Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("这是多仓订阅，选择一个仓库/线路：", style = MaterialTheme.typography.titleMedium)
            config.choices.forEach { c -> OutlinedButton(onClick = { vm.chooseSub(c) }, modifier = Modifier.fillMaxWidth()) { Text(c.name, maxLines = 1) } }
        }
        return
    }
    Column(modifier.fillMaxSize()) {
        if (config.choices.isNotEmpty()) ChoiceBar(config, vm)
        SiteAndSearchBar(state, vm)
        if (state.searchKeyword == null && state.categories.isNotEmpty()) {
            LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(selected = state.categoryId == null, onClick = { vm.selectCategory(null) }, label = { Text(if (state.site?.type == com.muselee.harkplayer.data.Site.PLUGIN || state.site?.isSpider == true) "首页" else "最新") }) }
                items(state.categories, key = { it.id }) { c ->
                    FilterChip(selected = state.categoryId == c.id, onClick = { vm.selectCategory(c.id) }, label = { Text(c.name) })
                }
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(108.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            itemsIndexed(state.videos, key = { i, v -> "${v.id}-$i" }) { i, v ->
                if (i >= state.videos.size - 6) LaunchedEffect(state.videos.size) { vm.loadMore() }
                Poster(v) { vm.openVod(v) }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    when {
                        state.loadingVideos -> CircularProgressIndicator()
                        state.videos.isEmpty() -> Text("没有内容")
                    }
                }
            }
        }
    }
}

/** Multi-repo subscription: which sub-config is loaded, and a menu to switch. */
@Composable
private fun ChoiceBar(config: com.muselee.harkplayer.data.SubscriptionConfig, vm: MainViewModel) {
    var menu by remember { mutableStateOf(false) }
    val current = config.choices.lastOrNull { it.url in config.chosen }
    Box(Modifier.padding(horizontal = 12.dp)) {
        OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
            Text("仓库/线路：${current?.name ?: "选择"}", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            config.choices.forEach { c ->
                DropdownMenuItem(text = { Text((if (c.url in config.chosen) "✓ " else "") + c.name) }, onClick = { menu = false; vm.chooseSub(c) })
            }
        }
    }
}

@Composable
private fun SiteAndSearchBar(state: UiState, vm: MainViewModel) {
    var menu by remember { mutableStateOf(false) }
    var keyword by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            OutlinedButton(onClick = { menu = true }) {
                Text(state.site?.name ?: "选择片源", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(84.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                state.config?.sites.orEmpty().forEach { s ->
                    DropdownMenuItem(
                        enabled = s.supported,
                        text = { Text(if (s.supported) s.name else "${s.name}（不支持）") },
                        onClick = { menu = false; vm.selectSite(s) },
                    )
                }
            }
        }
        OutlinedTextField(
            value = keyword, onValueChange = { keyword = it }, singleLine = true,
            placeholder = { Text("搜索影片") },
            modifier = Modifier.weight(1f).padding(start = 8.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { vm.search(keyword) }),
            trailingIcon = { IconButton(onClick = { vm.search(keyword) }) { Icon(Icons.Default.Search, "搜索") } },
        )
    }
}

@Composable
private fun Poster(v: Vod, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick)) {
        Box {
            AsyncImage(
                model = imageModel(v.pic, v.picHeaders), contentDescription = v.name, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(0.7f).clip(RoundedCornerShape(8.dp)),
            )
            if (v.remarks.isNotBlank()) {
                Surface(color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f), shape = RoundedCornerShape(bottomStart = 8.dp),
                    modifier = Modifier.align(Alignment.TopEnd)) {
                    Text(v.remarks, style = MaterialTheme.typography.labelSmall, maxLines = 1,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                }
            }
        }
        Text(v.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(top = 4.dp))
    }
}

/** Cover with the request headers a plugin declared (e.g. Referer for hot-link protected images). */
@Composable
private fun imageModel(url: String, headers: Map<String, String>): Any {
    if (headers.isEmpty()) return url
    val context = LocalContext.current
    return remember(url, headers) {
        ImageRequest.Builder(context).data(url)
            .httpHeaders(NetworkHeaders.Builder().apply { headers.forEach { (k, v) -> set(k, v) } }.build())
            .build()
    }
}

@Composable
private fun VodDetail(vod: Vod, loading: Boolean, vm: MainViewModel, modifier: Modifier) {
    val context = LocalContext.current
    var sourceIndex by remember(vod.id) { mutableIntStateOf(0) }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = vm::closeVod) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            Text(vod.name, style = MaterialTheme.typography.titleLarge, maxLines = 2)
        }
        Row(Modifier.padding(vertical = 8.dp)) {
            AsyncImage(model = imageModel(vod.pic, vod.picHeaders), contentDescription = vod.name, contentScale = ContentScale.Crop,
                modifier = Modifier.width(110.dp).aspectRatio(0.7f).clip(RoundedCornerShape(8.dp)))
            Text(
                vod.content.replace(Regex("<[^>]*>"), "").trim().ifBlank { vod.remarks },
                style = MaterialTheme.typography.bodySmall, maxLines = 8, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        vod.images.forEach { img ->
            AsyncImage(model = img, contentDescription = null, contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(8.dp)))
        }
        if (vod.children.isNotEmpty()) ChildGrid(vod, loading, vm)
        if (loading) CircularProgressIndicator(Modifier.padding(16.dp))
        if (!loading && vod.sources.isEmpty() && vod.children.isEmpty()) Text("没有可播放的地址")
        if (vod.sources.size > 1) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(vod.sources.size) { i ->
                    FilterChip(selected = sourceIndex == i, onClick = { sourceIndex = i }, label = { Text(vod.sources[i].name) })
                }
            }
        }
        val source = vod.sources.getOrNull(sourceIndex)
        if (source != null) {
            FlowEpisodes(source.episodes.map { it.name }) { index -> vm.playEpisode(context, vod, source, index) }
        }
    }
}

/** Sub-items of a plugin list-mode detail; tapping one opens its own detail. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ChildGrid(vod: Vod, loading: Boolean, vm: MainViewModel) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(top = 8.dp),
    ) {
        vod.children.forEach { c -> Box(Modifier.width(108.dp)) { Poster(c) { vm.openVod(c) } } }
    }
    if (vod.nextPage != null && !loading) {
        OutlinedButton(onClick = vm::loadMoreChildren, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("加载更多") }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FlowEpisodes(names: List<String>, onPlay: (Int) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 12.dp),
    ) {
        names.forEachIndexed { i, n -> OutlinedButton(onClick = { onPlay(i) }) { Text(n, maxLines = 1) } }
    }
}

