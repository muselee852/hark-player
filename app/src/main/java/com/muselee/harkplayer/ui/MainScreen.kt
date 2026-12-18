package com.muselee.harkplayer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.muselee.harkplayer.ui.theme.Cinema

private data class Tab(val label: String, val icon: ImageVector)

private val tabs = listOf(Tab("首页", Icons.Default.Home), Tab("直播", Icons.Default.LiveTv), Tab("我的", Icons.Default.Person))

/**
 * 首页 / 直播 / 我的. Full-screen pages sit above the tabs, newest first: 详情, then 搜索, then pages opened from
 * 我的 / 设置 (a small stack, so back returns where you came from).
 */
@Composable
fun MainScreen(vm: MainViewModel = viewModel(), startTab: String? = null) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(if (startTab == "download") 2 else 0) }
    // shortcut: the page stack is not kept across process death / rotation; fine for a few levels.
    val pages = remember { mutableStateListOf<String>().apply { if (startTab == "download") add(Pages.DOWNLOADS) } }
    val snackbar = remember { SnackbarHostState() }
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val open: (String) -> Unit = { pages.add(it) }
    val back: () -> Unit = { if (pages.isNotEmpty()) pages.removeAt(pages.lastIndex) }

    LaunchedEffect(state.message) {
        state.message?.let { com.muselee.harkplayer.log.AppLog.i("UI", it); snackbar.showSnackbar(it); vm.clearMessage() }
    }

    val vod = state.selectedVod
    val search = state.search
    val page = pages.lastOrNull()
    val overlay = vod != null || search != null || page != null

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (!overlay) NavigationBar(containerColor = MaterialTheme.colorScheme.background, tonalElevation = 0.dp) {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i, onClick = { tab = i },
                        icon = { Icon(t.icon, contentDescription = null) }, label = { Text(t.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.primary, selectedTextColor = MaterialTheme.colorScheme.primary,
                            indicatorColor = MaterialTheme.colorScheme.background,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant, unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        val m = Modifier.padding(padding)
        when {
            vod != null -> BackHandler { vm.closeVod() }
            search != null -> BackHandler { vm.closeSearch() }
            page != null -> BackHandler(onBack = back)
        }
        val screen = when {
            vod != null -> "detail${state.vodStack.size}"
            search != null -> "search"
            page != null -> "page${pages.size}"
            else -> "tab$tab"
        }
        // Calm 200 ms fade between screens; each branch reads the current state and draws nothing if it is gone.
        Crossfade(targetState = screen, animationSpec = tween(200), modifier = m.fillMaxSize(), label = "screen") { k ->
            Box(Modifier.fillMaxSize()) {
                when {
                    k.startsWith("detail") -> state.selectedVod?.let { DetailScreen(it, state.loadingDetail, vm, Modifier) }
                    k == "search" -> state.search?.let { SearchScreen(state, it, vm, Modifier) }
                    k.startsWith("page") -> pages.lastOrNull()?.let { Page(it, state, vm, open, back) }
                    // Saveable holder: the home list keeps its scroll position when you come back from 详情.
                    k == "tab0" -> holder.SaveableStateProvider(k) { HomeScreen(state, vm, Modifier) { tab = 2; open(Pages.SETTINGS); open(Pages.SUBSCRIPTIONS) } }
                    k == "tab1" -> holder.SaveableStateProvider(k) { LiveScreen(state, vm, Modifier) }
                    else -> holder.SaveableStateProvider(k) { MineScreen(vm, Modifier, open) }
                }
            }
        }
    }
}

@Composable
private fun Page(page: String, state: UiState, vm: MainViewModel, open: (String) -> Unit, back: () -> Unit) {
    when (page) {
        Pages.HISTORY -> HistoryPage(vm, back)
        Pages.FAVORITES -> FavoritesPage(vm, back)
        Pages.DOWNLOADS -> WrappedPage("下载管理", back) { DownloadsScreen(it) }
        Pages.LOCAL -> WrappedPage("本地视频", back) { LocalScreen(it) }
        Pages.SETTINGS -> SettingsScreen(state, vm, open, back)
        Pages.SUBSCRIPTIONS -> SubscriptionsPage(state, vm, back)
        Pages.PLUGINS -> PluginsPage(state, vm, back)
        Pages.QUARK -> AccountPage("夸克网盘", back) { QuarkAccountUi() }
        Pages.PIKPAK -> AccountPage("PikPak", back) { PikPakAccount() }
        Pages.ABOUT -> AboutPage(back)
        else -> Unit
    }
}
