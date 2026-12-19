package com.muselee.harkplayer.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.muselee.harkplayer.data.WatchStore
import com.muselee.harkplayer.ui.Action
import com.muselee.harkplayer.ui.Chip
import com.muselee.harkplayer.ui.Episodes
import com.muselee.harkplayer.ui.Intro
import com.muselee.harkplayer.ui.imageModel

/**
 * Portrait page under the video (follows the app theme): title, "类型 · 年份 · 地区 · N集", intro with 展开,
 * 收藏 / 换源, 线路 chips, 选集 grid with range tabs. Tapping a line or episode switches in place.
 */
@Composable
internal fun PortraitPage(a: BasePlayerActivity, modifier: Modifier) {
    val info = PlaybackSession.info.takeIf { a.sessionMode }
    val nav = a.nav
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(info?.name ?: a.videoTitle.ifBlank { a.episodeTitle }, style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis)
        // One grey line: "4K 50帧 26GB · 类型 · 年份 · N集 · 备注", each fact once (user 12-19).
        val line = DetailInfo.infoLine(a.mediaInfo, info?.tags.orEmpty(), nav.episodes.size, info?.remarks.orEmpty(), info?.intro.orEmpty())
        if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (info != null) {
            // A film (no episode list) shows its whole 简介, so the page is not half empty (user 12-19).
            if (!DetailInfo.isTagLike(info.intro)) Intro(info.intro, info.name, startOpen = nav.episodes.size <= 1)
            val store = remember { WatchStore.get(a) }
            val favorites by store.favorites.collectAsState()
            val faved = favorites.any { it.key == info.favoriteKey }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                Action(if (faved) Icons.Default.Star else Icons.Default.StarBorder, if (faved) "已收藏" else "收藏", faved) {
                    PlaybackSession.onFavorite?.invoke()
                }
                // 换源 opens the same-title search back in the app; this page closes so back lands there.
                Action(Icons.Default.SwapHoriz, "换源", false) { PlaybackSession.onChangeSource?.invoke(); a.finish() }
            }
        }
        if (nav.lines.size > 1) {
            Text(if (a.isLive) "换源" else "线路", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(nav.lines) { i, name -> Chip(name, i == nav.line) { if (i != nav.line) a.selectLine(i) } }
            }
        }
        if (nav.episodes.size > 1) Episodes(nav.episodes, nav.episode) { a.selectEpisode(it) }
    }
}

/** Video area while the show's stream is being found: its cover, dimmed, with a small spinner and 返回. */
@Composable
internal fun BoxScope.WaitingCover(a: BasePlayerActivity) {
    val info = PlaybackSession.info
    if (info != null && info.pic.isNotBlank()) {
        AsyncImage(model = imageModel(info.pic, info.picHeaders), contentDescription = info.name, contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize())
    }
    Box(Modifier.matchParentSize().background(Color(0x66000000)))
    if (a.error == null && a.switching == null) CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp,
        modifier = Modifier.align(Alignment.Center).size(32.dp))
    IconButton(onClick = { a.finish() }, modifier = Modifier.align(Alignment.TopStart).padding(4.dp)) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回", tint = Color.White)
    }
}
