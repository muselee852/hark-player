package com.muselee.harkplayer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.muselee.harkplayer.ui.theme.Cinema
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

private data class Tab(val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("影视", Icons.Default.Movie),
    Tab("直播", Icons.Default.LiveTv),
    Tab("本地", Icons.Default.FolderOpen),
    Tab("下载", Icons.Default.Download),
    Tab("设置", Icons.Default.Settings),
)

@Composable
fun MainScreen(vm: MainViewModel = viewModel(), startTab: String? = null) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(if (startTab == "download") 3 else if (state.subscriptionUrl.isBlank()) 4 else 0) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let { com.muselee.harkplayer.log.AppLog.i("UI", it); snackbar.showSnackbar(it); vm.clearMessage() }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            // Dark rounded bar floating above the system navigation bar; accent marks the open tab.
            Box(Modifier.fillMaxWidth().background(Cinema.Background).navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
                NavigationBar(
                    containerColor = Cinema.Card, tonalElevation = 0.dp, windowInsets = WindowInsets(0),
                    modifier = Modifier.clip(RoundedCornerShape(24.dp)),
                ) {
                    tabs.forEachIndexed { i, t ->
                        NavigationBarItem(
                            selected = tab == i, onClick = { tab = i },
                            icon = { Icon(t.icon, contentDescription = null) }, label = { Text(t.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Cinema.AccentEnd, selectedTextColor = Cinema.AccentEnd,
                                indicatorColor = Cinema.AccentEnd.copy(alpha = 0.14f),
                                unselectedIconColor = Cinema.TextMuted, unselectedTextColor = Cinema.TextMuted,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        val m = Modifier.padding(padding)
        when (tab) {
            0 -> VodScreen(state, vm, m, onGoSettings = { tab = 4 })
            1 -> LiveScreen(state, vm, m)
            2 -> LocalScreen(m)
            3 -> DownloadsScreen(m)
            else -> SettingsScreen(state, vm, m)
        }
    }
}
