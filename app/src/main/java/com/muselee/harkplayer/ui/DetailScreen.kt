package com.muselee.harkplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.muselee.harkplayer.data.Vod
import com.muselee.harkplayer.data.WatchEntry
import com.muselee.harkplayer.ui.theme.Cinema

/** Episodes per range tab when a list is long. */
private const val RANGE = 50

/**
 * 详情: 16:9 cover with a big play button (opens the player), title, "类型 · 年份 · N集", intro with 展开,
 * 收藏 / 换源, 线路 chips, 选集 grid (current orange, range tabs for long lists).
 * 下载 / 分享 are not offered: there is no download or share path for these sources yet.
 */
@Composable
fun DetailScreen(vod: Vod, loading: Boolean, vm: MainViewModel, modifier: Modifier) {
    val context = LocalContext.current
    val history by vm.watch.history.collectAsState()
    val favorites by vm.watch.favorites.collectAsState()
    val key = WatchEntry.keyOf(vod.siteKey, vod.id)
    val seen = history.firstOrNull { it.key == key }
    val faved = favorites.any { it.key == key }
    var sourceIndex by remember(vod.id, vod.sources.size) {
        mutableIntStateOf(vod.sources.indexOfFirst { it.name == seen?.sourceName }.coerceAtLeast(0))
    }
    val source = vod.sources.getOrNull(sourceIndex)
    val current = if (source != null && seen != null && seen.sourceName == source.name) seen.episodeIndex else -1
    fun play(i: Int) { source?.let { if (i in it.episodes.indices) vm.playEpisode(context, vod, it, i) } }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black)) {
            AsyncImage(model = imageModel(vod.pic, vod.picHeaders), contentDescription = vod.name, contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize())
            Box(Modifier.matchParentSize().background(Color(0x55000000)))
            if (source != null) Box(Modifier.align(Alignment.Center).size(60.dp)
                .raisedClickable(CircleShape, 8.dp, accent = true) { play(current.coerceAtLeast(0)) }, contentAlignment = Alignment.Center) {
                Icon(Icons.Default.PlayArrow, "播放", tint = com.muselee.harkplayer.ui.theme.LocalPalette.current.onAccent, modifier = Modifier.size(36.dp))
            }
            IconButton(onClick = vm::closeVod, modifier = Modifier.padding(4.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = Color.White) }
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(vod.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 2)
            val meta = listOf(vod.typeName, vod.year, vod.area, source?.episodes?.size?.takeIf { it > 1 }?.let { "${it}集" }.orEmpty(), vod.remarks)
                .filter { it.isNotBlank() }.distinct().joinToString(" · ")
            if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Intro(com.muselee.harkplayer.player.DetailInfo.cleanIntro(vod.content), vod.id)
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                Action(if (faved) Icons.Default.Star else Icons.Default.StarBorder, if (faved) "已收藏" else "收藏", faved) {
                    vm.toggleFavorite(vod)
                }
                Action(Icons.Default.SwapHoriz, "换源", false) { vm.search(vod.name, sameTitleOnly = true) }
            }
            vod.images.forEach { img ->
                AsyncImage(model = img, contentDescription = null, contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)))
            }
            if (vod.children.isNotEmpty()) Children(vod, loading, vm)
            if (loading) CircularProgressIndicator(Modifier.padding(16.dp).align(Alignment.CenterHorizontally), color = MaterialTheme.colorScheme.primary)
            if (!loading && vod.sources.isEmpty() && vod.children.isEmpty()) StateCard("这部没有可播放的地址，可以点「换源」去别的片源找找。")
            if (vod.sources.size > 1) {
                Text("线路", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(vod.sources.size) { i -> Chip(vod.sources[i].name, sourceIndex == i) { sourceIndex = i } }
                }
            }
            if (source != null && source.episodes.isNotEmpty()) Episodes(source.episodes.map { it.name }, current, ::play)
        }
    }
}

/** Intro (plain [text]) folded to 3 lines with 展开 / 收起; [key] resets the fold for another show. */
@Composable
internal fun Intro(text: String, key: Any, startOpen: Boolean = false) {
    if (text.isEmpty()) return
    var open by remember(key) { mutableStateOf(startOpen) }
    Column {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (open) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis)
        if (text.length > 60) Text(if (open) "收起" else "展开", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable { open = !open }.padding(vertical = 2.dp))
    }
}

@Composable
internal fun Action(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 选集: 6 per row (3 when names are long); range tabs of [RANGE] for long lists. */
@Composable
internal fun Episodes(names: List<String>, current: Int, onPlay: (Int) -> Unit) {
    var range by remember(names.size) { mutableIntStateOf(if (current >= 0) current / RANGE else 0) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("选集", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text("  共${names.size}集", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (names.size > RANGE) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
        items((0..(names.size - 1) / RANGE).toList()) { r ->
            Chip("${r * RANGE + 1}-${minOf((r + 1) * RANGE, names.size)}", range == r) { range = r }
        }
    }
    val start = range * RANGE
    val shown = names.drop(start).take(RANGE)
    val cols = if (shown.any { it.length > 5 }) 3 else 6
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.chunked(cols).forEachIndexed { rowIdx, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEachIndexed { j, n ->
                    val i = start + rowIdx * cols + j
                    val on = i == current
                    Text(n, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
                        color = if (on) com.muselee.harkplayer.ui.theme.LocalPalette.current.onAccent else MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                        modifier = Modifier.weight(1f).raisedClickable(RoundedCornerShape(10.dp), if (on) 4.dp else 2.dp, accent = on) { onPlay(i) }
                            .padding(vertical = 10.dp, horizontal = 2.dp))
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Sub-items of a plugin list-mode detail; tapping one opens its own detail. */
@Composable
private fun Children(vod: Vod, loading: Boolean, vm: MainViewModel) {
    val context = LocalContext.current
    // A folder whose items are all episodes (第N集 / EP03 …): number buttons like 选集, in episode order.
    val nums = remember(vod.children) { com.muselee.harkplayer.data.EpisodeNo.all(vod.children.map { it.name }) }
    if (nums != null) {
        val order = nums.indices.sortedBy { nums[it] }
        Episodes(order.map { nums[it].toString() }, -1) { i -> vm.openVod(context, vod.children[order[i]], full = true) }
        if (vod.nextPage != null && !loading) OutlinedButton(onClick = vm::loadMoreChildren, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        vod.children.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Only a video file goes straight to full screen; a sub-folder opens its list (no black player first).
                row.forEach { c -> PosterCard(c, Modifier.weight(1f)) { vm.openVod(context, c, full = com.muselee.harkplayer.data.EpisodeNo.isVideoFile(c.name, c.remarks)) } }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (vod.nextPage != null && !loading) OutlinedButton(onClick = vm::loadMoreChildren, modifier = Modifier.fillMaxWidth()) { Text("加载更多") }
    }
}
