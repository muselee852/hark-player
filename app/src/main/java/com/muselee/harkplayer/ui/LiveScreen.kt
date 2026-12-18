package com.muselee.harkplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.muselee.harkplayer.player.PlayerLauncher

@Composable
fun LiveScreen(state: UiState, vm: MainViewModel, modifier: Modifier) {
    val context = LocalContext.current
    val lives = state.config?.lives.orEmpty()
    var groupIndex by remember(state.liveGroups) { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }

    Column(modifier.fillMaxSize()) {
        if (lives.size > 1) {
            Box(Modifier.padding(12.dp)) {
                OutlinedButton(onClick = { menu = true }) { Text(state.liveSource?.name ?: "选择直播源") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    lives.forEach { l -> DropdownMenuItem(text = { Text(l.name) }, onClick = { menu = false; vm.selectLive(l) }) }
                }
            }
        }
        when {
            state.loadingLive -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            state.liveGroups.isEmpty() -> Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(if (lives.isEmpty()) "订阅里没有直播源" else "没有频道")
            }
            else -> Row(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.width(120.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceVariant)) {
                    itemsIndexed(state.liveGroups) { i, g ->
                        Text(
                            g.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (i == groupIndex) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (i == groupIndex) androidx.compose.ui.text.font.FontWeight.SemiBold else null,
                            modifier = Modifier.fillMaxWidth().clickable { groupIndex = i }.padding(14.dp),
                        )
                    }
                }
                val channels = state.liveGroups.getOrNull(groupIndex)?.channels.orEmpty()
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(channels) { _, ch ->
                        Column(Modifier.fillMaxWidth().clickable { PlayerLauncher.live(context, ch.name, ch.urls) }.padding(16.dp)) {
                            Text(ch.name)
                            if (ch.urls.size > 1) Text("${ch.urls.size} 条线路", style = MaterialTheme.typography.labelSmall)
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
