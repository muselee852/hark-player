package com.muselee.harkplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.muselee.harkplayer.ui.theme.Cinema

/** Pages opened from 我的 / 设置 (kept as a simple stack in [MainScreen]). */
object Pages {
    const val HISTORY = "history"
    const val FAVORITES = "favorites"
    const val DOWNLOADS = "downloads"
    const val LOCAL = "local"
    const val SETTINGS = "settings"
    const val SUBSCRIPTIONS = "subscriptions"
    const val PLUGINS = "plugins"
    const val QUARK = "quark"
    const val PIKPAK = "pikpak"
    const val ABOUT = "about"
}

/** 我的: name line, 观看历史 row, list card (收藏 / 下载 / 本地视频 / 设置). */
@Composable
fun MineScreen(vm: MainViewModel, modifier: Modifier, open: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val history by vm.watch.history.collectAsState()
    val favorites by vm.watch.favorites.collectAsState()
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text("Hark影视", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(20.dp))
        ListGroup(null) {
            ListRow(null, "观看历史", if (history.isEmpty()) "还没有" else "${history.size} 部", divider = history.isNotEmpty()) { open(Pages.HISTORY) }
            if (history.isNotEmpty()) LazyRow(contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(history.take(10), key = { it.key }) { e -> HistoryCard(e, Modifier.width(140.dp)) { vm.openEntry(context, e) } }
            }
        }
        Spacer(Modifier.size(12.dp))
        ListGroup(null) {
            ListRow(null, "我的收藏", if (favorites.isEmpty()) "" else "${favorites.size} 部") { open(Pages.FAVORITES) }
            ListRow(null, "本地视频") { open(Pages.LOCAL) }
            ListRow(null, "设置", "订阅、播放器、主题", divider = false) { open(Pages.SETTINGS) }
        }
    }
}

/** 观看历史: newest first; tap opens the detail (current episode orange there). */
@Composable
fun HistoryPage(vm: MainViewModel, onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val history by vm.watch.history.collectAsState()
    Column(Modifier.fillMaxSize()) {
        PageTopBar("观看历史", onBack) { if (history.isNotEmpty()) TextButton(onClick = vm.watch::clearHistory) { Text("清空", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        if (history.isEmpty()) { StateCard("还没有观看记录。看过的剧会出现在这里，下次接着看。"); return@Column }
        LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(history, key = { it.key }) { e -> HistoryCard(e) { vm.openEntry(context, e) } }
        }
    }
}

/** 我的收藏: poster grid. */
@Composable
fun FavoritesPage(vm: MainViewModel, onBack: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val favorites by vm.watch.favorites.collectAsState()
    Column(Modifier.fillMaxSize()) {
        PageTopBar("我的收藏", onBack)
        if (favorites.isEmpty()) { StateCard("还没有收藏。在详情页点「收藏」就会出现在这里。"); return@Column }
        LazyVerticalGrid(GridCells.Fixed(3), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(favorites, key = { it.key }) { e -> PosterCard(e.toVod()) { vm.openEntry(context, e) } }
        }
    }
}

/** Wraps an existing page (下载 / 本地视频) with a back bar. */
@Composable
fun WrappedPage(title: String, onBack: () -> Unit, content: @Composable (Modifier) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        PageTopBar(title, onBack)
        content(Modifier.weight(1f))
    }
}
