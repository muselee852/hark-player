package com.muselee.harkplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.muselee.harkplayer.data.Filter
import com.muselee.harkplayer.data.Filters
import com.muselee.harkplayer.data.Site
import com.muselee.harkplayer.data.SourceCatalog
import com.muselee.harkplayer.data.Vod
import com.muselee.harkplayer.data.WatchEntry
import com.muselee.harkplayer.ui.theme.Cinema
import kotlinx.coroutines.delay

/** 首页: search bar, source tabs + ☰ panel, category chips, small banner, 继续观看, sections / category grid. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(state: UiState, vm: MainViewModel, modifier: Modifier, onGoSubscriptions: () -> Unit) {
    val config = state.config
    var panelOpen by remember { mutableStateOf(false) }
    // Order is fixed per subscription load / star change, so tapping a tab does not reshuffle the row under the finger.
    val order = remember(state.visibleSites, state.starred) { SourceCatalog.tabOrder(state.visibleSites, state.recent, state.starred) }
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            SearchBar(state.site?.name) { vm.openSearch() }
            when {
                config == null -> {
                    if (state.loadingConfig) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = MaterialTheme.colorScheme.primary) }
                    else StateCard("还没有订阅。去「我的 → 设置 → 我的订阅」添加订阅地址。", button = "去添加", onClick = onGoSubscriptions)
                }
                config.sites.isEmpty() && config.choices.isNotEmpty() -> ChoiceList(config, vm)
                state.visibleSites.none { it.supported } -> StateCard("没有可用的片源：订阅里的片源本 App 不支持，或都被关掉了（设置 → 插件）。", button = "重试") {
                    vm.loadSubscription(state.subscriptionUrl, save = false)
                }
                else -> {
                    SourceTabs(state, vm, order) { panelOpen = true }
                    CategoryChips(state, vm)
                    PullToRefreshBox(isRefreshing = state.loadingVideos && state.videos.isEmpty(), onRefresh = vm::refresh,
                        modifier = Modifier.fillMaxSize()) {
                        // 继续观看 shows once, on the first tab only (user 12-18: not under every plugin).
                        HomeContent(state, vm, showContinue = order.firstOrNull()?.key == state.site?.key)
                    }
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(visible = panelOpen && config != null,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)) +
                androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(200)) { -it / 6 },
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(200))) {
            SourcePanel(state, vm, onClose = { panelOpen = false })
        }
    }
}

/** Full-width search bar; tapping opens the 搜索 page. */
@Composable
private fun SearchBar(current: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)
        .raisedClickable(RoundedCornerShape(50), 4.dp, onClick = onClick).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Text(if (current != null) "搜索 片名（先搜常用片源）" else "搜索 …", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
    }
}

/** One row of source names (recent + starred first); ☰ at the right end opens the full panel. */
@Composable
private fun SourceTabs(state: UiState, vm: MainViewModel, order: List<Site>, onMenu: () -> Unit) {
    val list = rememberLazyListState()
    LaunchedEffect(state.site?.key, order) {
        val i = order.indexOfFirst { it.key == state.site?.key }
        if (i >= 0) list.animateScrollToItem(i)
    }
    Box(Modifier.fillMaxWidth().height(40.dp)) {
        LazyRow(state = list, contentPadding = PaddingValues(start = 16.dp, end = 56.dp), horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxSize()) {
            items(order, key = { it.key }) { s ->
                val on = s.key == state.site?.key
                Column(Modifier.clickable { if (!on) vm.selectSite(s) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(s.name, maxLines = 1, style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Box(Modifier.padding(top = 3.dp).size(width = 14.dp, height = 2.dp).clip(RoundedCornerShape(2.dp))
                        .background(if (on) MaterialTheme.colorScheme.primary else Color.Transparent))
                }
            }
        }
        val bg = MaterialTheme.colorScheme.background
        Row(Modifier.align(Alignment.CenterEnd).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(24.dp).fillMaxHeight().background(Brush.horizontalGradient(listOf(bg.copy(alpha = 0f), bg))))
            Box(Modifier.background(bg).fillMaxHeight(), contentAlignment = Alignment.Center) {
                IconButton(onClick = onMenu) { Icon(Icons.Default.Menu, "全部片源") }
            }
        }
    }
}

/** 推荐 / 电视剧 / 电影 …: the current source's categories. */
@Composable
private fun CategoryChips(state: UiState, vm: MainViewModel) {
    if (state.categories.isEmpty()) return
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Chip("推荐", state.categoryId == null) { vm.selectCategory(null) } }
        // The app's own 推荐 chip already shows the source home; skip the source's duplicate 推荐 category.
        items(state.categories.filter { it.name.trim() != "推荐" }, key = { it.id }) { c -> Chip(c.name, state.categoryId == c.id) { vm.selectCategory(c.id) } }
    }
}

@Composable
internal fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(label, maxLines = 1, style = MaterialTheme.typography.labelLarge,
        color = if (selected) com.muselee.harkplayer.ui.theme.LocalPalette.current.onAccent else MaterialTheme.colorScheme.onSurface,
        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        modifier = Modifier.padding(vertical = 4.dp)
            .raisedClickable(RoundedCornerShape(50), if (selected) 4.dp else 2.dp, accent = selected, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp))
}

@Composable
private fun HomeContent(state: UiState, vm: MainViewModel, showContinue: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val history by vm.watch.history.collectAsState()
    val recommend = state.categoryId == null
    val layout = remember(state.videos, recommend) { HomeLayout.split(state.videos, searching = !recommend) }
    val sections = remember(layout.grid, state.categories) { HomeSections.split(layout.grid, state.categories) }
    val filters = state.categoryId?.let { state.filters[it] }.orEmpty()
    // User 12-19: each 目录 keeps its own scroll. A 目录 not seen yet starts at the top; going back to one
    // returns to where it was left. (Before, all 目录 shared one scroll, so a new one opened mid-page.)
    val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val listKey = "${state.site?.key}|${state.categoryId}"
    val hasItems = state.videos.isNotEmpty()
    // The 目录 whose list the grid shows now; set on first show so coming back from a player keeps the saved scroll.
    var shownKey by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(listKey) }
    val hasItemsNow by androidx.compose.runtime.rememberUpdatedState(hasItems)
    val listKeyNow by androidx.compose.runtime.rememberUpdatedState(listKey)
    LaunchedEffect(grid) {
        androidx.compose.runtime.snapshotFlow { Triple(shownKey, grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset) }
            .collect { (k, i, o) -> if (hasItemsNow && k == listKeyNow) HomeScroll.saved[k] = i to o }
    }
    LaunchedEffect(listKey, hasItems) {
        if (hasItems && shownKey != listKey) {
            shownKey = listKey
            val (i, o) = HomeScroll.saved[listKey] ?: (0 to 0)
            grid.scrollToItem(i, o)
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = grid,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (filters.isNotEmpty()) full("filters") { FilterRows(filters, state.picked, vm::pickFilter) }
        if (state.loadError != null && state.videos.isEmpty()) {
            full("error") { StateCard("加载失败：${state.loadError}\n可以下拉或点重试，也可以换个片源。", button = "重试", onClick = vm::refresh) }
            return@LazyVerticalGrid
        }
        if (recommend && layout.hero.isNotEmpty()) full("banner") { Banner(layout.hero) { vm.openVod(context, it) } }
        if (recommend && showContinue && history.isNotEmpty()) full("continue") { ContinueRow(history.take(10)) { vm.openEntry(context, it) } }
        if (recommend) {
            sections.forEachIndexed { si, sec ->
                full("sec$si") { SectionHeader(sec.title, sec.categoryId?.let { id -> { vm.selectCategory(id) } }) }
                posters(sec.videos, "s$si", state, vm)
            }
        } else posters(state.videos, "c", state, vm)
        full("footer") {
            Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                when {
                    state.loadingVideos && state.videos.isNotEmpty() -> CircularProgressIndicator(Modifier.size(24.dp), color = MaterialTheme.colorScheme.primary)
                    !state.loadingVideos && state.videos.isEmpty() && state.loadError == null -> StateCard("这里还没有内容，下拉刷新试试。")
                }
            }
        }
    }
}

private fun LazyGridScope.full(key: String, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

private fun LazyGridScope.posters(list: List<Vod>, prefix: String, state: UiState, vm: MainViewModel) {
    items(list.size, key = { "$prefix-${list[it].id}-$it" }) { i ->
        val v = list[i]
        val context = androidx.compose.ui.platform.LocalContext.current
        if (v === state.videos.lastOrNull()) LaunchedEffect(state.videos.size) { vm.loadMore() }
        PosterCard(v) { vm.openVod(context, v) }
    }
}

/** 筛选 rows above a category grid; each row scrolls sideways, the picked value is orange. */
@Composable
private fun FilterRows(filters: List<Filter>, picked: Map<String, String>, onPick: (String, String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        filters.forEach { f ->
            val sel = Filters.selected(f, picked)
            // shortcut: multi-select rows are offered as single choice; add multi-pick if a plugin needs it.
            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                item { Text(f.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 6.dp)) }
                items(f.values) { v ->
                    val on = v.value == sel
                    Text(v.name, maxLines = 1, style = MaterialTheme.typography.labelLarge,
                        color = if (on) com.muselee.harkplayer.ui.theme.LocalPalette.current.onAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                        modifier = Modifier.padding(vertical = 3.dp)
                            .then(if (on) Modifier.raised(RoundedCornerShape(50), 3.dp, accent = true) else Modifier.clip(RoundedCornerShape(50)))
                            .clickable { onPick(f.key, v.value) }.padding(horizontal = 10.dp, vertical = 5.dp))
                }
            }
        }
    }
}

/** Small banner (~96dp): cover behind a shade, title + subtitle, dots; turns every 4 s. */
@Composable
private fun Banner(items: List<Vod>, onOpen: (Vod) -> Unit) {
    val pager = rememberPagerState(pageCount = { items.size })
    LaunchedEffect(items.size) {
        while (items.size > 1) { delay(4000); pager.animateScrollToPage((pager.currentPage + 1) % items.size) }
    }
    Box(Modifier.fillMaxWidth().height(96.dp).softShadow(RoundedCornerShape(16.dp))) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
            val v = items[page]
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant).clickable { onOpen(v) }) {
                AsyncImage(model = imageModel(v.pic, v.picHeaders), contentDescription = v.name, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Color(0xCC000000), Color(0x22000000)))))
                Column(Modifier.align(Alignment.CenterStart).padding(horizontal = 16.dp).fillMaxWidth(0.75f)) {
                    Text(v.name, color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val sub = listOf(v.remarks, v.subtitle()).filter { it.isNotBlank() }.joinToString(" · ")
                    if (sub.isNotEmpty()) Text(sub, color = Color(0xCCFFFFFF), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (items.size > 1) Row(Modifier.align(Alignment.BottomEnd).padding(8.dp)) {
            repeat(items.size) { i ->
                val on = i == pager.currentPage
                Box(Modifier.padding(horizontal = 2.dp).size(width = if (on) 10.dp else 4.dp, height = 4.dp).clip(RoundedCornerShape(50))
                    .background(if (on) Color.White else Color(0x66FFFFFF)))
            }
        }
    }
}

/** 继续观看: 16:9 thumbs with an orange progress bar, "第N集", "看到 mm:ss". */
@Composable
private fun ContinueRow(list: List<WatchEntry>, onOpen: (WatchEntry) -> Unit) {
    Column {
        SectionHeader("继续观看")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 4.dp)) {
            itemsIndexed(list, key = { _, e -> e.key }) { _, e -> HistoryCard(e, Modifier.width(150.dp)) { onOpen(e) } }
        }
    }
}

@Composable
internal fun HistoryCard(e: WatchEntry, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(interactionSource = null, indication = null, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).softShadow(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            AsyncImage(model = imageModel(e.pic, e.picHeaders), contentDescription = e.name, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
            if (e.progress > 0f) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color(0x66000000))) {
                Box(Modifier.fillMaxWidth(e.progress).fillMaxHeight().background(Color.White))
            }
        }
        Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
        val ep = e.episodeName.ifBlank { "第${e.episodeIndex + 1}集" }
        Text(if (e.positionMs > 0) "$ep · 看到 ${clock(e.positionMs)}" else ep, maxLines = 1, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Multi-repo subscription with nothing picked yet. */
@Composable
private fun ChoiceList(config: com.muselee.harkplayer.data.SubscriptionConfig, vm: MainViewModel) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("这是多仓订阅，先选一个仓库/线路：", style = MaterialTheme.typography.titleMedium)
        config.choices.forEach { c -> OutlinedButton(onClick = { vm.chooseSub(c) }, modifier = Modifier.fillMaxWidth()) { Text(c.name, maxLines = 1) } }
    }
}

/** Scroll position of each 首页 目录 (source|category) for this app session: index and offset of the first visible item. */
internal object HomeScroll {
    val saved = HashMap<String, Pair<Int, Int>>()
}
