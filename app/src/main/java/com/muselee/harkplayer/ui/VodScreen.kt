package com.muselee.harkplayer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.muselee.harkplayer.ui.theme.Cinema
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
    val searching = state.searchKeyword != null
    val home = remember(state.videos, searching) { HomeLayout.split(state.videos, searching) }
    Column(modifier.fillMaxSize()) {
        HomeTopBar(state, vm)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(108.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (home.hero.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "hero") { HeroPager(home.hero) { vm.openVod(it) } }
            if (!searching && state.categories.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }, key = "cats") {
                val homeLabel = if (state.site?.type == com.muselee.harkplayer.data.Site.PLUGIN || state.site?.isSpider == true) "首页" else "最新"
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { CategoryPill(homeLabel, state.categoryId == null) { vm.selectCategory(null) } }
                    items(state.categories, key = { it.id }) { c -> CategoryPill(c.name, state.categoryId == c.id) { vm.selectCategory(c.id) } }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }, key = "title") {
                val title = state.searchKeyword?.let { "搜索：$it" }
                    ?: state.categories.firstOrNull { it.id == state.categoryId }?.name ?: "热门推荐"
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 4.dp))
            }
            itemsIndexed(home.grid, key = { i, v -> "${v.id}-$i" }) { i, v ->
                if (i >= home.grid.size - 6) LaunchedEffect(state.videos.size) { vm.loadMore() }
                Poster(v) { vm.openVod(v) }
            }
            item(span = { GridItemSpan(maxLineSpan) }, key = "footer") {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    when {
                        state.loadingVideos -> CircularProgressIndicator()
                        state.videos.isEmpty() -> Text("没有内容", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/** "影视" title, 片源 picker, search; plus the 仓库/线路 picker for multi-repo subscriptions. */
@Composable
private fun HomeTopBar(state: UiState, vm: MainViewModel) {
    var siteMenu by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(state.searchKeyword != null) }
    var keyword by remember { mutableStateOf(state.searchKeyword.orEmpty()) }
    val config = state.config
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("影视", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Box {
                PickerPill(state.site?.name ?: "选择片源") { siteMenu = true }
                DropdownMenu(expanded = siteMenu, onDismissRequest = { siteMenu = false }) {
                    config?.sites.orEmpty().forEach { s ->
                        DropdownMenuItem(
                            enabled = s.supported,
                            text = { Text(if (s.supported) s.name else "${s.name}（不支持）") },
                            onClick = { siteMenu = false; vm.selectSite(s) },
                        )
                    }
                }
            }
            IconButton(onClick = { searchOpen = !searchOpen }) { Icon(Icons.Default.Search, "搜索") }
        }
        if (config != null && config.choices.isNotEmpty()) ChoicePill(config, vm)
        if (searchOpen) {
            OutlinedTextField(
                value = keyword, onValueChange = { keyword = it }, singleLine = true,
                placeholder = { Text("搜索影片") },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.search(keyword) }),
                trailingIcon = {
                    IconButton(onClick = { keyword = ""; searchOpen = false; if (state.searchKeyword != null) vm.search("") }) {
                        Icon(Icons.Default.Close, "关闭搜索")
                    }
                },
            )
        }
    }
}

/** Multi-repo subscription: which sub-config is loaded, and a menu to switch. */
@Composable
private fun ChoicePill(config: com.muselee.harkplayer.data.SubscriptionConfig, vm: MainViewModel) {
    var menu by remember { mutableStateOf(false) }
    val current = config.choices.lastOrNull { it.url in config.chosen }
    Box(Modifier.padding(top = 6.dp)) {
        PickerPill("仓库/线路：${current?.name ?: "选择"}", maxWidth = 260.dp) { menu = true }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            config.choices.forEach { c ->
                DropdownMenuItem(text = { Text((if (c.url in config.chosen) "✓ " else "") + c.name) }, onClick = { menu = false; vm.chooseSub(c) })
            }
        }
    }
}

@Composable
private fun PickerPill(label: String, maxWidth: androidx.compose.ui.unit.Dp = 120.dp, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(50), color = Cinema.Card) {
        Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = maxWidth))
            Icon(Icons.Default.ArrowDropDown, null, tint = Cinema.TextMuted)
        }
    }
}

@Composable
private fun CategoryPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(50)
    Box(
        Modifier.clip(shape)
            .then(if (selected) Modifier.background(Cinema.AccentBrush) else Modifier.background(Cinema.Card))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) Color.White else Cinema.TextMuted, maxLines = 1)
    }
}

/** Swipeable banner of the first covers in the current list. */
@Composable
private fun HeroPager(items: List<Vod>, onOpen: (Vod) -> Unit) {
    val pager = rememberPagerState(pageCount = { items.size })
    Column {
        HorizontalPager(state = pager, pageSpacing = 12.dp) { page ->
            items.getOrNull(page)?.let { HeroCard(it) { onOpen(it) } }
        }
        if (items.size > 1) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center) {
            repeat(items.size) { i ->
                val on = i == pager.currentPage
                Box(Modifier.padding(horizontal = 3.dp).size(width = if (on) 16.dp else 6.dp, height = 6.dp).clip(RoundedCornerShape(50))
                    .background(if (on) Cinema.AccentEnd else Cinema.CardHigh))
            }
        }
    }
}

@Composable
private fun HeroCard(v: Vod, onOpen: () -> Unit) {
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(RoundedCornerShape(20.dp)).background(Cinema.Card).clickable(onClick = onOpen)) {
        AsyncImage(model = imageModel(v.pic, v.picHeaders), contentDescription = v.name, contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Transparent, 0.4f to Color.Transparent, 1f to Color(0xEE0E0F12))))
        Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
            Text(v.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (v.remarks.isNotBlank()) Text(v.remarks, style = MaterialTheme.typography.bodySmall, color = Color(0xCCFFFFFF), maxLines = 1)
            Row(
                Modifier.padding(top = 12.dp).clip(RoundedCornerShape(50)).background(Cinema.AccentBrush)
                    .clickable(onClick = onOpen).padding(start = 14.dp, end = 18.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(20.dp))
                Text("开始观看", color = Color.White, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 6.dp))
            }
        }
    }
}

@Composable
private fun Poster(v: Vod, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(14.dp)).background(Cinema.Card)) {
            AsyncImage(
                model = imageModel(v.pic, v.picHeaders), contentDescription = v.name, contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
            if (v.remarks.isNotBlank()) {
                Text(v.remarks, style = MaterialTheme.typography.labelSmall, maxLines = 1, color = Color.White,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).clip(RoundedCornerShape(6.dp))
                        .background(Cinema.AccentBrush).padding(horizontal = 5.dp, vertical = 1.dp))
            }
        }
        Text(v.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp))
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
            Text(vod.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 2)
        }
        Row(Modifier.padding(vertical = 8.dp)) {
            AsyncImage(model = imageModel(vod.pic, vod.picHeaders), contentDescription = vod.name, contentScale = ContentScale.Crop,
                modifier = Modifier.width(116.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(16.dp)).background(Cinema.Card))
            Text(
                vod.content.replace(Regex("<[^>]*>"), "").trim().ifBlank { vod.remarks },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 8, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        vod.images.forEach { img ->
            AsyncImage(model = img, contentDescription = null, contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp)))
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
        names.forEachIndexed { i, n ->
            Surface(onClick = { onPlay(i) }, shape = RoundedCornerShape(12.dp), color = Cinema.Card) {
                Text(n, maxLines = 1, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
            }
        }
    }
}

