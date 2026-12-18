package com.muselee.harkplayer.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.muselee.harkplayer.data.Category
import com.muselee.harkplayer.data.ChannelGroup
import com.muselee.harkplayer.data.LiveSource
import com.muselee.harkplayer.data.Repository
import com.muselee.harkplayer.data.Settings
import com.muselee.harkplayer.data.Site
import com.muselee.harkplayer.data.SubscriptionConfig
import com.muselee.harkplayer.data.Vod
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiState(
    val subscriptionUrl: String = "",
    val config: SubscriptionConfig? = null,
    val loadingConfig: Boolean = false,
    val site: Site? = null,
    val categories: List<Category> = emptyList(),
    val categoryId: String? = null,
    val videos: List<Vod> = emptyList(),
    val page: Int = 1,
    val pageCount: Int = 1,
    val loadingVideos: Boolean = false,
    val searchKeyword: String? = null,
    /** Detail pages opened, newest last (plugin list-mode details nest). */
    val vodStack: List<Vod> = emptyList(),
    val loadingDetail: Boolean = false,
    val liveSource: LiveSource? = null,
    val liveGroups: List<ChannelGroup> = emptyList(),
    val loadingLive: Boolean = false,
    val message: String? = null,
) {
    val selectedVod: Vod? get() = vodStack.lastOrNull()
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = Settings(app)
    private val repo = Repository()
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var videoJob: Job? = null

    init {
        viewModelScope.launch {
            val url = settings.subscriptionUrl.first()
            _state.update { it.copy(subscriptionUrl = url) }
            if (url.isNotBlank()) loadSubscription(url, save = false)
        }
    }

    fun loadSubscription(url: String, save: Boolean = true) {
        viewModelScope.launch {
            _state.update { it.copy(subscriptionUrl = url, loadingConfig = true, message = null) }
            if (save) settings.setSubscriptionUrl(url)
            val picks = settings.subChoices()
            runCatching { repo.loadSubscriptions(url) { picks[it] } }
                .onSuccess { (config, failed) ->
                    val savedKey = settings.siteKeyFlow.first()
                    val supported = config.sites.filter { it.supported }
                    val site = supported.firstOrNull { it.key == savedKey } ?: supported.firstOrNull()
                    _state.update {
                        it.copy(
                            config = config, loadingConfig = false,
                            message = if (config.sites.isEmpty() && config.lives.isEmpty() && config.choices.isNotEmpty()) "这是多仓订阅，请先选择一个仓库/线路" else "已加载：${supported.size} 个可用片源，${config.lives.size} 个直播源" +
                                (config.sites.size - supported.size).let { n -> if (n > 0) "（$n 个片源暂不支持，详见日志）" else "" } +
                                if (failed.isNotEmpty()) "；${failed.size} 个订阅加载失败（详见日志）" else "",
                        )
                    }
                    site?.let { selectSite(it) }
                    config.lives.firstOrNull()?.let { selectLive(it) }
                }
                .onFailure { e -> _state.update { it.copy(loadingConfig = false, message = "订阅加载失败：${e.message}") } }
        }
    }

    fun selectSite(site: Site) {
        _state.update {
            it.copy(site = site, categories = emptyList(), categoryId = null, videos = emptyList(),
                page = 1, pageCount = 1, searchKeyword = null, vodStack = emptyList())
        }
        viewModelScope.launch { settings.setSiteKey(site.key) }
        videoJob?.cancel()
        videoJob = viewModelScope.launch {
            _state.update { it.copy(loadingVideos = true) }
            val home = runCatching { repo.categories(site) }
            home.onSuccess { page -> _state.update { it.copy(categories = page.categories) } }
            if (site.type == Site.PLUGIN || site.isSpider) {
                // A plugin's / spider's home already gave page 1; with no items there, open its first category.
                home.onFailure { e -> if (e !is kotlinx.coroutines.CancellationException) _state.update { it.copy(loadingVideos = false, message = "片源加载失败：${e.message}") } }
                val page = home.getOrNull() ?: return@launch
                if (page.videos.isEmpty() && page.categories.isNotEmpty()) {
                    _state.update { it.copy(categoryId = page.categories.first().id) }
                    loadPage(1)
                } else _state.update { it.copy(videos = page.videos, page = 1, pageCount = 1, loadingVideos = false) }
                return@launch
            }
            loadPage(1)
        }
    }

    fun selectCategory(id: String?) {
        _state.update { it.copy(categoryId = id, searchKeyword = null, videos = emptyList(), page = 1) }
        videoJob?.cancel()
        videoJob = viewModelScope.launch { loadPage(1) }
    }

    fun loadMore() {
        val s = _state.value
        if (s.loadingVideos || s.page >= s.pageCount || s.searchKeyword != null) return
        videoJob = viewModelScope.launch { loadPage(s.page + 1) }
    }

    private suspend fun loadPage(page: Int) {
        val site = _state.value.site ?: return
        _state.update { it.copy(loadingVideos = true) }
        runCatching { repo.list(site, _state.value.categoryId, page) }
            .onSuccess { result ->
                _state.update {
                    it.copy(videos = if (page == 1) result.videos else it.videos + result.videos,
                        page = page, pageCount = result.pageCount, loadingVideos = false)
                }
            }
            .onFailure { e -> _state.update { it.copy(loadingVideos = false, message = "片源加载失败：${e.message}") } }
    }

    fun search(keyword: String) {
        val site = _state.value.site ?: return
        if (keyword.isBlank()) { selectCategory(_state.value.categoryId); return }
        videoJob?.cancel()
        videoJob = viewModelScope.launch {
            _state.update { it.copy(loadingVideos = true, searchKeyword = keyword, videos = emptyList()) }
            runCatching { repo.search(site, keyword) }
                .onSuccess { r -> _state.update { it.copy(videos = r.videos, loadingVideos = false) } }
                .onFailure { e -> _state.update { it.copy(loadingVideos = false, message = "搜索失败：${e.message}") } }
        }
    }

    fun openVod(vod: Vod) {
        _state.update { it.copy(vodStack = it.vodStack + vod) }
        if (vod.sources.isNotEmpty()) return
        val site = _state.value.site ?: return
        viewModelScope.launch {
            _state.update { it.copy(loadingDetail = true) }
            runCatching { repo.detail(site, vod.id) }
                .onSuccess { d -> replaceTop(vod) { d?.withListHints(vod) ?: vod }; _state.update { it.copy(loadingDetail = false) } }
                .onFailure { e -> _state.update { it.copy(loadingDetail = false, message = "详情加载失败：${e.message}") } }
        }
    }

    /** Next page of a plugin list-mode detail. */
    fun loadMoreChildren() {
        val s = _state.value
        val vod = s.selectedVod ?: return
        val site = s.site ?: return
        val next = vod.nextPage ?: return
        if (s.loadingDetail) return
        viewModelScope.launch {
            _state.update { it.copy(loadingDetail = true) }
            runCatching { repo.detail(site, vod.id, next, vod.nextCursor) }
                .onSuccess { d ->
                    val added = d?.children.orEmpty().filter { c -> vod.children.none { it.id == c.id } }
                    // Stop paging when a page brings nothing new (guards against plugins that always say hasMore).
                    replaceTop(vod) { it.copy(children = it.children + added, nextPage = d?.nextPage?.takeIf { added.isNotEmpty() }, nextCursor = d?.nextCursor) }
                    _state.update { it.copy(loadingDetail = false) }
                }
                .onFailure { e -> _state.update { it.copy(loadingDetail = false, message = "加载失败：${e.message}") } }
        }
    }

    private fun replaceTop(old: Vod, f: (Vod) -> Vod) = _state.update { st ->
        val i = st.vodStack.lastIndexOf(old)
        if (i < 0) st else st.copy(vodStack = st.vodStack.toMutableList().also { it[i] = f(old) })
    }

    /** A plugin detail may omit title/cover; keep what the list item showed. */
    private fun Vod.withListHints(item: Vod) = copy(name = name.ifBlank { item.name }, pic = pic.ifBlank { item.pic },
        picHeaders = picHeaders.ifEmpty { item.picHeaders }, remarks = remarks.ifBlank { item.remarks })

    /** Asks the plugin for the episode's stream, then plays it. */
    fun playPlugin(context: android.content.Context, vod: Vod, source: com.muselee.harkplayer.data.PlaySource, index: Int) {
        val pluginId = vod.pluginId ?: return
        val ep = source.episodes.getOrNull(index) ?: return
        viewModelScope.launch {
            runCatching {
                val title = if (source.episodes.size > 1) "${vod.name} ${ep.name}" else vod.name
                val stream = if (ep.playId != null) com.muselee.harkplayer.plugin.Plugins.play(pluginId, source.name, ep.playId, vod.id).first()
                else com.muselee.harkplayer.plugin.PluginStream(ep.name, ep.url, com.muselee.harkplayer.plugin.PluginVideo.format(ep.format, ep.url), ep.headers, null, emptyList())
                com.muselee.harkplayer.player.PluginPlayback.play(context, title, stream, com.muselee.harkplayer.plugin.Plugins.manifest(pluginId))
            }.onFailure { e -> com.muselee.harkplayer.player.PlaybackSession.fail(e.message); _state.update { it.copy(message = "播放失败：${e.message}") } }
        }
    }

    /** Picks a sub-config of a multi-repo subscription (remembered) and reloads. */
    fun chooseSub(choice: com.muselee.harkplayer.data.SubChoice) {
        viewModelScope.launch {
            settings.setSubChoice(choice.parent, choice.url)
            loadSubscription(_state.value.subscriptionUrl, save = false)
        }
    }

    /** Plays an episode: plugin play(), spider playerContent (+ 解析 / sniff), or the url itself. */
    fun playEpisode(context: android.content.Context, vod: Vod, source: com.muselee.harkplayer.data.PlaySource, index: Int) {
        val site = _state.value.site
        // Lets the player show 线路 / 选集 and open other episodes through this same path.
        com.muselee.harkplayer.player.PlaybackSession.begin(vod.name,
            vod.sources.map { com.muselee.harkplayer.player.PlaybackSession.Line(it.name, it.episodes.map { e -> e.name }) },
            vod.sources.indexOf(source).coerceAtLeast(0), index) { ctx, l, e -> vod.sources.getOrNull(l)?.let { playEpisode(ctx, vod, it, e) } }
        when {
            vod.pluginId != null -> playPlugin(context, vod, source, index)
            site != null && site.isSpider -> playSpider(context, site, vod, source, index)
            else -> com.muselee.harkplayer.player.PlayerLauncher.playlist(context, vod.name, source.episodes.map { it.name }, source.episodes.map { it.url }, index)
        }
    }

    private fun playSpider(context: android.content.Context, site: Site, vod: Vod, source: com.muselee.harkplayer.data.PlaySource, index: Int) {
        val ep = source.episodes.getOrNull(index) ?: return
        val title = if (source.episodes.size > 1) "${vod.name} ${ep.name}" else vod.name
        viewModelScope.launch {
            runCatching {
                when (val t = com.muselee.harkplayer.spider.Spiders.play(site, source.name, ep.url, _state.value.config?.parses.orEmpty())) {
                    is com.muselee.harkplayer.spider.PlayTarget.Sniff -> SniffActivity.autoplay(context, title, t.url, t.headers)
                    is com.muselee.harkplayer.spider.PlayTarget.Direct ->
                        if (t.url.startsWith("http://127.0.0.1")) {
                            // The spider's local proxy: content type unknown from the url, so mpv probes it.
                            com.muselee.harkplayer.player.PlayerLauncher.playlist(context, title, listOf(title), listOf(t.url), 0, mpv = true, headers = t.headers)
                        } else com.muselee.harkplayer.player.PluginPlayback.play(context, title,
                            com.muselee.harkplayer.plugin.PluginStream(title, t.url, com.muselee.harkplayer.plugin.PluginVideo.format("", t.url), t.headers, null, emptyList()),
                            null, trusted = true)
                    is com.muselee.harkplayer.spider.PlayTarget.Parsed -> error("unreachable")
                }
            }.onFailure { e -> if (e !is kotlinx.coroutines.CancellationException) { com.muselee.harkplayer.player.PlaybackSession.fail(e.message); _state.update { it.copy(message = "播放失败：${e.message}") } } }
        }
    }

    fun closeVod() = _state.update { it.copy(vodStack = it.vodStack.dropLast(1)) }

    fun selectLive(source: LiveSource) {
        viewModelScope.launch {
            _state.update { it.copy(liveSource = source, loadingLive = true, liveGroups = emptyList()) }
            runCatching { repo.live(source) }
                .onSuccess { g -> _state.update { it.copy(liveGroups = g, loadingLive = false) } }
                .onFailure { e -> _state.update { it.copy(loadingLive = false, message = "直播源加载失败：${e.message}") } }
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null) }
}
