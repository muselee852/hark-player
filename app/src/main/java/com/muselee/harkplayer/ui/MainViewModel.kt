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
    val selectedVod: Vod? = null,
    val loadingDetail: Boolean = false,
    val liveSource: LiveSource? = null,
    val liveGroups: List<ChannelGroup> = emptyList(),
    val loadingLive: Boolean = false,
    val message: String? = null,
)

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
            runCatching { repo.loadSubscription(url.trim()) }
                .onSuccess { config ->
                    val savedKey = settings.siteKeyFlow.first()
                    val supported = config.sites.filter { it.supported }
                    val site = supported.firstOrNull { it.key == savedKey } ?: supported.firstOrNull()
                    _state.update {
                        it.copy(
                            config = config, loadingConfig = false,
                            message = "已加载：${supported.size} 个可用片源，${config.lives.size} 个直播源" +
                                (config.sites.size - supported.size).let { n -> if (n > 0) "（$n 个爬虫源暂不支持）" else "" },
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
                page = 1, pageCount = 1, searchKeyword = null, selectedVod = null)
        }
        viewModelScope.launch { settings.setSiteKey(site.key) }
        videoJob?.cancel()
        videoJob = viewModelScope.launch {
            _state.update { it.copy(loadingVideos = true) }
            runCatching { repo.categories(site) }.onSuccess { page ->
                _state.update { it.copy(categories = page.categories) }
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
        _state.update { it.copy(selectedVod = vod) }
        if (vod.sources.isNotEmpty()) return
        val site = _state.value.site ?: return
        viewModelScope.launch {
            _state.update { it.copy(loadingDetail = true) }
            runCatching { repo.detail(site, vod.id) }
                .onSuccess { d -> _state.update { it.copy(selectedVod = d ?: vod, loadingDetail = false) } }
                .onFailure { e -> _state.update { it.copy(loadingDetail = false, message = "详情加载失败：${e.message}") } }
        }
    }

    fun closeVod() = _state.update { it.copy(selectedVod = null) }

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
