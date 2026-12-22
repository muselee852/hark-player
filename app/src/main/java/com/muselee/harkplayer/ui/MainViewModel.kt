package com.muselee.harkplayer.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.muselee.harkplayer.data.Category
import com.muselee.harkplayer.data.Filter
import com.muselee.harkplayer.data.Filters
import com.muselee.harkplayer.data.MultiSearch
import com.muselee.harkplayer.data.SiteResult
import com.muselee.harkplayer.data.SourceCatalog
import com.muselee.harkplayer.data.SourceGroup
import com.muselee.harkplayer.data.UpdateResult
import com.muselee.harkplayer.data.WatchEntry
import com.muselee.harkplayer.data.WatchStore
import com.muselee.harkplayer.data.ChannelGroup
import com.muselee.harkplayer.data.LiveSource
import com.muselee.harkplayer.data.Repository
import com.muselee.harkplayer.data.Settings
import com.muselee.harkplayer.data.Site
import com.muselee.harkplayer.data.SubscriptionConfig
import com.muselee.harkplayer.data.Vod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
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
    /** Why the current list could not load (shown as a card with 重试). */
    val loadError: String? = null,
    /** 筛选: category id → rows; [picked]: key → chosen value; [next]: a plugin's paging extras for the next page. */
    val filters: Map<String, List<Filter>> = emptyMap(),
    val picked: Map<String, String> = emptyMap(),
    val next: Map<String, String> = emptyMap(),
    /** Site keys, newest first. */
    val starred: List<String> = emptyList(),
    val recent: List<String> = emptyList(),
    /** 插件 page: switched off / deleted sources; [failedSites]: sources that failed to load this session. */
    val disabled: Set<String> = emptySet(),
    val removed: Set<String> = emptySet(),
    val failedSites: Set<String> = emptySet(),
    val groups: Map<String, SourceGroup> = emptyMap(),
    /** The 搜索 page; null when it is closed. */
    val search: SearchUi? = null,
    val searchHistory: List<String> = emptyList(),
    val update: UpdateUi = UpdateUi(),
    val lastUpdate: String = "",
    /** Detail pages opened, newest last (plugin list-mode details nest). */
    val vodStack: List<Vod> = emptyList(),
    val loadingDetail: Boolean = false,
    val liveSource: LiveSource? = null,
    val liveGroups: List<ChannelGroup> = emptyList(),
    val loadingLive: Boolean = false,
    val message: String? = null,
) {
    val selectedVod: Vod? get() = vodStack.lastOrNull()

    /** Sources shown in the tabs / ☰ panel and asked by search: not switched off or deleted. */
    val visibleSites: List<Site> get() = config?.sites.orEmpty().filter { it.key !in disabled && it.key !in removed }
}

/** [asked]: site keys searched so far; [done] of [total] answered. [sameTitleOnly]: 换源 keeps only the same title. */
data class SearchUi(
    val keyword: String,
    val results: List<SiteResult> = emptyList(),
    val asked: Set<String> = emptySet(),
    val total: Int = 0,
    val done: Int = 0,
    val sameTitleOnly: Boolean = false,
) {
    val running: Boolean get() = done < total
    val found: Int get() = results.sumOf { it.videos.size }
}

/** 一键更新插件 progress / last result. */
data class UpdateUi(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val result: UpdateResult? = null)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = Settings(app)
    private val repo = Repository()
    private val cache = com.muselee.harkplayer.data.HomeCache(java.io.File(app.cacheDir, "home"))
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var videoJob: Job? = null
    private val searchJobs = mutableListOf<Job>()
    /** 观看历史 and 我的收藏. */
    val watch: WatchStore = WatchStore.get(app)
    // shortcut: 6 at once matches the spider instance cap (Spiders keeps ≤ 6 alive); raise if searches feel slow.
    private val multiSearch = MultiSearch(concurrency = 6, timeoutMs = 15_000)

    init {
        viewModelScope.launch {
            val url = settings.subscriptionUrl.first()
            _state.update { it.copy(subscriptionUrl = url) }
            if (url.isNotBlank()) loadSubscription(url, save = false, quiet = true)
        }
        viewModelScope.launch { settings.starredSites.collect { v -> _state.update { it.copy(starred = v) } } }
        viewModelScope.launch { settings.recentSites.collect { v -> _state.update { it.copy(recent = v) } } }
        viewModelScope.launch { settings.disabledSites.collect { v -> _state.update { it.copy(disabled = v.toSet()) } } }
        viewModelScope.launch { settings.removedSites.collect { v -> _state.update { it.copy(removed = v.toSet()) } } }
        viewModelScope.launch { settings.searchHistory.collect { v -> _state.update { it.copy(searchHistory = v) } } }
        viewModelScope.launch { settings.lastUpdate.collect { v -> _state.update { it.copy(lastUpdate = v) } } }
    }

    /**
     * [quiet] (app start): shows the last loaded config and home list from disk at once, then loads the network
     * copy behind it and only redraws (with the 已加载 message) when the subscription changed.
     */
    fun loadSubscription(url: String, save: Boolean = true, quiet: Boolean = false) {
        viewModelScope.launch {
            val cached = if (quiet) withContext(Dispatchers.IO) { cache.subscription(url) } else null
            if (cached != null) {
                _state.update { it.copy(subscriptionUrl = url) }
                applyConfig(cached.first, cached.second, announce = false)
            } else _state.update { it.copy(subscriptionUrl = url, loadingConfig = true, message = null) }
            if (save) settings.setSubscriptionUrl(url)
            val picks = settings.subChoices()
            runCatching { repo.loadSubscriptions(url) { picks[it] } }
                .onSuccess { (config, failed) ->
                    withContext(Dispatchers.IO) { cache.saveSubscription(url, config, failed) }
                    if (cached?.first != config) applyConfig(config, failed, announce = true)
                }
                .onFailure { e ->
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    // Network failed on a manual reload too: fall back to the copy on disk instead of an error (user 12-19).
                    val saved = if (cached == null) withContext(Dispatchers.IO) { cache.subscription(url) } else null
                    if (saved != null) {
                        applyConfig(saved.first, saved.second, announce = false)
                        _state.update { it.copy(message = "网络不稳，先用上次的订阅") }
                    } else if (cached == null) _state.update { it.copy(loadingConfig = false, message = "订阅加载失败：${e.message}") }
                    else com.muselee.harkplayer.log.AppLog.w("Sub", "后台刷新订阅失败，继续用上次的：${e.message}")
                }
        }
    }

    private suspend fun applyConfig(config: SubscriptionConfig, failed: List<String>, announce: Boolean) {
        val groups = withContext(Dispatchers.IO) {
            config.sites.associate { s ->
                s.key to SourceCatalog.groupOf(s, if (s.type == Site.PLUGIN) com.muselee.harkplayer.plugin.Plugins.manifest(s.api)?.type else null)
            }
        }
        _state.update { it.copy(groups = groups) }
        val savedKey = settings.siteKeyFlow.first()
        val supported = config.sites.filter { it.supported }
        val hidden = settings.disabledSites.first().toSet() + settings.removedSites.first()
        val usable = supported.filterNot { it.key in hidden }
        val site = usable.firstOrNull { it.key == savedKey } ?: usable.firstOrNull()
        _state.update {
            it.copy(
                config = config, loadingConfig = false,
                message = if (!announce) it.message else if (config.sites.isEmpty() && config.lives.isEmpty() && config.choices.isNotEmpty()) "这是多仓订阅，请先选择一个仓库/线路" else "已加载：${supported.size} 个可用片源，${config.lives.size} 个直播源" +
                    (config.sites.size - supported.size).let { n -> if (n > 0) "（$n 个片源暂不支持，详见日志）" else "" } +
                    if (failed.isNotEmpty()) "；${failed.size} 个订阅加载失败（详见日志）" else "",
            )
        }
        site?.let { selectSite(it, fromCache = true) }
        config.lives.firstOrNull()?.let { selectLive(it) }
    }

    /**
     * [fromCache]: show the home list saved on disk at once and refresh it quietly. Default on (user 12-19: switching
     * sources showed a blank page and reloaded every time); only 重试 / pull-to-refresh passes false.
     */
    fun selectSite(site: Site, fromCache: Boolean = true) {
        catLists.clear()
        _state.update {
            it.copy(site = site, categories = emptyList(), categoryId = null, videos = emptyList(),
                page = 1, pageCount = 1, vodStack = emptyList(), loadError = null, filters = emptyMap(), picked = emptyMap(), next = emptyMap())
        }
        viewModelScope.launch {
            settings.setSiteKey(site.key)
            settings.setRecentSites(SourceCatalog.pushRecent(_state.value.recent, site.key))
        }
        videoJob?.cancel()
        videoJob = viewModelScope.launch {
            val saved = if (fromCache) withContext(Dispatchers.IO) { cache.home(site.key) } else null
            if (saved != null) _state.update {
                it.copy(categories = saved.categories, filters = saved.filters, categoryId = saved.categoryId, videos = saved.videos,
                    page = 1, pageCount = saved.pageCount, next = saved.next)
            } else _state.update { it.copy(loadingVideos = true) }
            val quiet = saved != null
            val home = runCatching { repo.categories(site) }
            home.onSuccess { page -> _state.update { it.copy(categories = page.categories, filters = page.filters, failedSites = it.failedSites - site.key) } }
            if (site.type == Site.PLUGIN || site.isSpider) {
                // A plugin's / spider's home already gave page 1; with no items there, open its first category.
                home.onFailure { e -> if (e !is kotlinx.coroutines.CancellationException && !quiet) _state.update { it.copy(loadingVideos = false, loadError = e.message ?: "未知错误", failedSites = it.failedSites + site.key) } }
                val page = home.getOrNull() ?: return@launch
                if (page.videos.isEmpty() && page.categories.isNotEmpty()) {
                    _state.update { it.copy(categoryId = page.categories.first().id) }
                    loadPage(1, quiet)
                } else _state.update { it.copy(categoryId = null, videos = page.videos, page = 1, pageCount = 1, loadingVideos = false) }
                saveHome(site)
                return@launch
            }
            loadPage(1, quiet)
            saveHome(site)
        }
    }

    // User 12-19: going back to a 目录 seen this session shows its list as it was (all pages loaded so far),
    // so its scroll spot — even near the bottom — still exists. Cleared when a source is (re)selected.
    private data class CatList(val videos: List<Vod>, val page: Int, val pageCount: Int, val next: Map<String, String>, val picked: Map<String, String>)
    private val catLists = HashMap<String, CatList>()

    fun selectCategory(id: String?) {
        val cur = _state.value
        val site = cur.site
        if (site != null && cur.videos.isNotEmpty() && cur.loadError == null && !cur.loadingVideos)
            catLists["${site.key}|${cur.categoryId}"] = CatList(cur.videos, cur.page, cur.pageCount, cur.next, cur.picked)
        val kept = site?.let { catLists["${it.key}|$id"] }
        if (kept != null) {
            videoJob?.cancel()
            _state.update { it.copy(categoryId = id, videos = kept.videos, page = kept.page, pageCount = kept.pageCount, next = kept.next, picked = kept.picked, loadError = null, loadingVideos = false) }
            return
        }
        _state.update { it.copy(categoryId = id, videos = emptyList(), page = 1, picked = emptyMap(), next = emptyMap(), loadError = null) }
        videoJob?.cancel()
        videoJob = viewModelScope.launch {
            // Saved page 1 of this 目录 from an earlier visit: show it at once, then refresh it quietly.
            val saved = if (site != null && id != null) withContext(Dispatchers.IO) { cache.category(site.key, id) } else null
            if (saved != null) _state.update { it.copy(videos = saved.videos, page = 1, pageCount = saved.pageCount, next = saved.next, loadingVideos = false) }
            loadPage(1, quiet = saved != null)
            saveCategory()
        }
    }

    /** Keeps page 1 of the 目录 just loaded (no 筛选 picked) for the next first visit. */
    private suspend fun saveCategory() {
        val s = _state.value
        val site = s.site ?: return
        val id = s.categoryId ?: return
        if (s.loadError != null || s.videos.isEmpty() || s.picked.isNotEmpty() || s.page != 1) return
        withContext(Dispatchers.IO) {
            cache.saveCategory(com.muselee.harkplayer.data.HomeCache.Home(site.key, s.categories, s.filters, id, s.videos, s.pageCount, s.next))
        }
    }

    /** 筛选 pick: reloads the category from page 1 with the new choice. */
    fun pickFilter(key: String, value: String) {
        _state.update { it.copy(picked = it.picked + (key to value), videos = emptyList(), page = 1, next = emptyMap(), loadError = null) }
        videoJob?.cancel()
        videoJob = viewModelScope.launch { loadPage(1) }
    }

    /** 重试 / pull to refresh: the current source's current list again. */
    fun refresh() {
        val s = _state.value
        val site = s.site ?: return
        if (s.categoryId == null) selectSite(site, fromCache = false) else { videoJob?.cancel(); _state.update { it.copy(loadError = null, next = emptyMap()) }; videoJob = viewModelScope.launch { loadPage(1) } }
    }

    fun loadMore() {
        val s = _state.value
        if (s.loadingVideos || s.page >= s.pageCount || s.loadError != null) return
        // While the first load / quiet refresh still runs, don't start page 2 over it (it would be orphaned
        // and later snap the list back to page 1).
        if (videoJob?.isActive == true) return
        videoJob = viewModelScope.launch { loadPage(s.page + 1) }
    }

    /** Keeps the home list just loaded for [site] so the next cold start shows it at once. */
    private suspend fun saveHome(site: Site) {
        val s = _state.value
        if (s.site != site || s.loadError != null || s.videos.isEmpty()) return
        withContext(Dispatchers.IO) {
            cache.saveHome(com.muselee.harkplayer.data.HomeCache.Home(site.key, s.categories, s.filters, s.categoryId, s.videos, s.pageCount, s.next))
        }
    }

    /** [quiet]: refreshing a list already shown from disk: no spinner, and a failure keeps what is shown. */
    private suspend fun loadPage(page: Int, quiet: Boolean = false) {
        val site = _state.value.site ?: return
        if (!quiet) _state.update { it.copy(loadingVideos = true) }
        val st = _state.value
        runCatching { repo.list(site, st.categoryId, page, Filters.extend(st.picked), if (page > 1) st.next else emptyMap()) }
            .onSuccess { result ->
                _state.update {
                    // The user moved to another source / 目录 meanwhile: this list is not theirs any more.
                    if (it.site != site || it.categoryId != st.categoryId) return@update it
                    it.copy(videos = if (page == 1) result.videos else it.videos + result.videos,
                        page = page, pageCount = result.pageCount, loadingVideos = false, next = result.next,
                        filters = if (result.filters.isEmpty()) it.filters else it.filters + result.filters)
                }
            }
            .onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (quiet) { com.muselee.harkplayer.log.AppLog.w("Home", "后台刷新首页失败，继续显示上次的：${e.message}"); return }
                _state.update { if (page == 1) it.copy(loadingVideos = false, loadError = e.message ?: "未知错误", failedSites = if (it.categoryId == null) it.failedSites + site.key else it.failedSites) else it.copy(loadingVideos = false, message = "加载更多失败：${e.message}") }
            }
    }

    // ---- 搜索 ----

    /**
     * Opens the 搜索 page on [keyword]: first asks 常用 + 最近 + current source (≤ 20); [searchAll] asks the rest.
     * [sameTitleOnly]: 换源 from a detail page keeps only results with the same title.
     */
    fun search(keyword: String, sameTitleOnly: Boolean = false) {
        val k = keyword.trim()
        if (k.isEmpty()) return
        val st = _state.value
        val sites = st.visibleSites
        val first = SourceCatalog.searchFirst(sites, st.starred, st.recent, st.site?.key)
            .ifEmpty { SourceCatalog.searchable(sites).take(SourceCatalog.SEARCH_CAP) }
        cancelSearch()
        viewModelScope.launch { settings.addSearch(k) }
        _state.update { it.copy(search = SearchUi(k, asked = first.map { s -> s.key }.toSet(), total = first.size, sameTitleOnly = sameTitleOnly)) }
        runSearch(first, k)
    }

    /** 搜索全部片源: every searchable source not asked yet. */
    fun searchAll() {
        val s = _state.value.search ?: return
        val rest = SourceCatalog.searchRest(_state.value.visibleSites, s.asked)
        if (rest.isEmpty()) return
        _state.update { st -> st.copy(search = st.search?.let { cur -> cur.copy(asked = cur.asked + rest.map { it.key }, total = cur.total + rest.size) }) }
        runSearch(rest, s.keyword)
    }

    /** Opens an empty 搜索 page (history chips). */
    fun openSearch() { cancelSearch(); _state.update { it.copy(search = SearchUi("")) } }

    fun closeSearch() { cancelSearch(); _state.update { it.copy(search = null) } }

    fun clearSearchHistory() { viewModelScope.launch { settings.clearSearches() } }

    private fun cancelSearch() { searchJobs.forEach { it.cancel() }; searchJobs.clear() }

    private fun runSearch(sites: List<Site>, keyword: String) {
        if (sites.isEmpty()) return
        searchJobs += viewModelScope.launch {
            multiSearch.run(sites, keyword) { s, k -> repo.search(s, k) }.collect { r ->
                val tagged = r.copy(videos = r.videos.map { it.copy(siteKey = r.site.key) })
                _state.update { st ->
                    val cur = st.search?.takeIf { it.keyword == keyword } ?: return@update st
                    val kept = if (cur.sameTitleOnly) tagged.copy(videos = tagged.videos.filter { MultiSearch.sameTitle(keyword, it.name) }) else tagged
                    st.copy(search = cur.copy(results = cur.results + kept, done = cur.done + 1))
                }
            }
        }
    }

    // ---- 片源 ----

    /** 插件 page switch; [on] false hides it from tabs, panel and search. */
    fun setEnabled(keys: Collection<String>, on: Boolean) {
        viewModelScope.launch {
            val now = _state.value.disabled
            settings.setDisabledSites((if (on) now - keys.toSet() else now + keys).toList())
        }
    }

    /** 插件 page 删除 (hidden everywhere until restored); [restoreRemoved] brings them all back. */
    fun removeSite(site: Site) { viewModelScope.launch { settings.setRemovedSites((_state.value.removed + site.key).toList()) } }
    fun restoreRemoved() { viewModelScope.launch { settings.setRemovedSites(emptyList()) } }

    /** + on the 插件 page: adds one subscription / plugin url and reloads. */
    fun addSubscription(url: String) = saveSubscriptions(Settings.urls(_state.value.subscriptionUrl) + url.trim())

    fun toggleStar(site: Site) { viewModelScope.launch { settings.setStarredSites(SourceCatalog.toggleStar(_state.value.starred, site.key)) } }

    /** The site a detail / play belongs to: the item's own source (search, history), else the current one. */
    private fun siteOf(vod: Vod): Site? =
        _state.value.config?.sites?.firstOrNull { it.key == vod.siteKey } ?: _state.value.site

    /**
     * Opens a show the Tencent Video way: the player page comes up at once (portrait, cover + spinner, details
     * underneath), the detail loads, and the resume episode (or episode 1) starts playing in place.
     * A plugin list-mode detail (a folder of sub-items) opens the 详情 grid instead.
     */
    fun openVod(context: android.content.Context, item: Vod, full: Boolean = false) {
        val st = _state.value
        val vod = if (item.siteKey.isNotEmpty()) item else item.copy(siteKey = st.selectedVod?.siteKey ?: st.site?.key.orEmpty())
        val session = com.muselee.harkplayer.player.PlaybackSession
        siteOf(vod)?.let { com.muselee.harkplayer.data.DetailMemo.get(com.muselee.harkplayer.data.DetailMemo.key(it.key, vod.id)) }
            ?.takeIf { it.sources.isEmpty() && it.children.isNotEmpty() }
            ?.let { folder -> _state.update { it.copy(vodStack = it.vodStack + folder) }; return }
        com.muselee.harkplayer.player.PlayTiming.start("「${vod.name}」")
        aheadJob?.cancel() // the last show's next-episode lookups must not hold the plugin up
        val id = session.prepare(infoOf(vod), onFavorite = { toggleFavorite(vod) },
            onChangeSource = { search(vod.name, sameTitleOnly = true) }, restart = { ctx -> openVod(ctx, item, full) })
        com.muselee.harkplayer.player.PlayerLauncher.pending(context, vod.name, full)
        if (vod.sources.isNotEmpty()) { autoPlay(context, vod, id); return }
        val site = siteOf(vod) ?: run { session.fail("这个片源已不在订阅里"); return }
        val memoKey = com.muselee.harkplayer.data.DetailMemo.key(site.key, vod.id)
        val memo = com.muselee.harkplayer.data.DetailMemo.get(memoKey)
        if (memo != null) {
            // Opened before this session: show it at once, refresh quietly for next time.
            com.muselee.harkplayer.player.PlayTiming.mark("详情（已存）")
            autoPlay(context, memo, id)
            viewModelScope.launch {
                // Later, not now: the plugin does one thing at a time, and this would make the user's play wait.
                kotlinx.coroutines.delay(20_000)
                runCatching { repo.detail(site, vod.id) }.getOrNull()?.let { d ->
                    // A folder the user paged further keeps its longer list.
                    val fresh = d.withListHints(vod)
                    val cur = com.muselee.harkplayer.data.DetailMemo.get(memoKey)
                    if (cur == null || cur.children.size <= fresh.children.size) com.muselee.harkplayer.data.DetailMemo.put(memoKey, fresh)
                }
            }
            return
        }
        viewModelScope.launch {
            runCatching { repo.detail(site, vod.id) }
                .onSuccess { d ->
                    com.muselee.harkplayer.player.PlayTiming.mark("详情加载")
                    val full = d?.withListHints(vod) ?: vod
                    com.muselee.harkplayer.data.DetailMemo.put(memoKey, full)
                    if (!session.isCurrent(id)) return@onSuccess
                    if (full.sources.isEmpty() && full.children.isNotEmpty()) {
                        session.dismiss()
                        _state.update { it.copy(vodStack = it.vodStack + full) }
                    } else autoPlay(context, full, id)
                }
                .onFailure { e -> if (e !is kotlinx.coroutines.CancellationException && session.isCurrent(id)) session.fail("详情加载失败：${e.message}") }
        }
    }

    private fun infoOf(vod: Vod) = com.muselee.harkplayer.player.DetailInfo(
        name = vod.name, pic = vod.pic, picHeaders = vod.picHeaders, tags = listOf(vod.typeName, vod.year, vod.area),
        remarks = vod.remarks, intro = com.muselee.harkplayer.player.DetailInfo.cleanIntro(vod.content),
        favoriteKey = WatchEntry.keyOf(vod.siteKey, vod.id))

    /** Shows the loaded detail on the player page and plays where the user left off (or episode 1). */
    private fun autoPlay(context: android.content.Context, given: Vod, id: Int) {
        val session = com.muselee.harkplayer.player.PlaybackSession
        if (!session.isCurrent(id)) return
        // Folder series listed 第七集…第一集: play in episode order, so 下一集 goes forward (log 12-22).
        val vod = given.copy(sources = given.sources.map { s ->
            com.muselee.harkplayer.data.EpisodeNo.all(s.episodes.map { it.name })?.let { n ->
                val order = n.indices.sortedBy { n[it] }
                if (order == n.indices.toList()) s else s.copy(episodes = order.map { s.episodes[it] })
            } ?: s
        })
        session.info = infoOf(vod)
        val seen = watch.find(WatchEntry.keyOf(vod.siteKey, vod.id))
        // A single episode tapped in a folder may bring the whole series: start the episode that was tapped.
        // Even when history says another episode (it may have been saved by the old wrong start, log 12-22 20:14).
        val tapped = vod.sources.withIndex().firstNotNullOfOrNull { (l, src) ->
            src.episodes.indexOfFirst { vod.currentEpisodeId.isNotEmpty() && it.playId == vod.currentEpisodeId }.takeIf { it >= 0 }?.let { l to it } }
            ?: vod.sources.withIndex().firstNotNullOfOrNull { (l, src) ->
                src.episodes.indexOfFirst { it.name == vod.name }.takeIf { it >= 0 }?.let { l to it } }
        val pick = tapped ?: com.muselee.harkplayer.player.DetailInfo.startPick(vod.sources.map { it.name }, vod.sources.map { it.episodes.size },
            seen?.sourceName, seen?.episodeIndex)
            ?: run { session.fail("这部没有可播放的地址，可以点「换源」去别的片源找找。"); return }
        playEpisode(context, vod, vod.sources[pick.first], pick.second)
    }

    /** Next page of a plugin list-mode detail. */
    fun loadMoreChildren() {
        val s = _state.value
        val vod = s.selectedVod ?: return
        val site = siteOf(vod) ?: return
        val next = vod.nextPage ?: return
        if (s.loadingDetail) return
        viewModelScope.launch {
            _state.update { it.copy(loadingDetail = true) }
            runCatching { repo.detail(site, vod.id, next, vod.nextCursor) }
                .onSuccess { d ->
                    val added = d?.children.orEmpty().filter { c -> vod.children.none { it.id == c.id } }
                    // Stop paging when a page brings nothing new (guards against plugins that always say hasMore).
                    replaceTop(vod) { it.copy(children = it.children + added, nextPage = d?.nextPage?.takeIf { added.isNotEmpty() }, nextCursor = d?.nextCursor) }
                    _state.value.selectedVod?.let { com.muselee.harkplayer.data.DetailMemo.put(com.muselee.harkplayer.data.DetailMemo.key(site.key, it.id), it) }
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
        picHeaders = picHeaders.ifEmpty { item.picHeaders }, remarks = remarks.ifBlank { item.remarks }, siteKey = item.siteKey)

    /** 收藏 / 取消收藏; returns true when it is now a favourite. */
    fun toggleFavorite(vod: Vod): Boolean {
        val site = siteOf(vod) ?: return false
        return watch.toggleFavorite(WatchEntry.of(site, vod))
    }

    /** 继续观看 / 历史 / 收藏 row: opens its player page when its source is still in the subscription. */
    fun openEntry(context: android.content.Context, e: WatchEntry) {
        if (_state.value.config?.sites?.none { it.key == e.siteKey } != false) {
            _state.update { it.copy(message = "「${e.siteName.ifBlank { e.siteKey }}」已不在订阅里，打不开了") }; return
        }
        openVod(context, e.toVod())
    }

    /** Writes 观看历史 for the episode being started and hands its saved position to the player. */
    private fun recordPlay(vod: Vod, source: com.muselee.harkplayer.data.PlaySource, index: Int): Long {
        val site = siteOf(vod) ?: return 0
        val entry = WatchEntry.of(site, vod).copy(sourceName = source.name, episodeIndex = index,
            episodeName = source.episodes.getOrNull(index)?.name.orEmpty())
        watch.opened(entry)
        val resume = WatchStore.resumeMs(watch.find(entry.key), source.name, index)
        // The player reports every 5 s while playing (series = the launch / session name = vod.name).
        com.muselee.harkplayer.player.PlaybackProgress.listener =
            com.muselee.harkplayer.player.PlaybackProgress.Listener { series, line, episode, i, pos, dur ->
                if (series == vod.name && (line.isEmpty() || line == source.name)) watch.progress(entry.key, pos, dur, i, episode)
            }
        pendingResumeMs = resume
        return resume
    }

    /** Resume position for the plugin / spider stream being resolved (read once). */
    private var pendingResumeMs = 0L
    /** The episode being loaded (plugin / spider); a newer tap cancels it. */
    private var playJob: kotlinx.coroutines.Job? = null
    private fun takeResume(): Long = pendingResumeMs.also { pendingResumeMs = 0 }

    /** Episodes made ready ahead: the next 5 get their stream found once one plays; the next one also gets its first bytes ~2 minutes before the end. */
    private val nextReady = com.muselee.harkplayer.player.PrefetchSlots<com.muselee.harkplayer.player.PluginPlayback.Ready>()
    private val warmed = java.util.Collections.synchronizedSet(HashSet<String>())
    private var aheadJob: kotlinx.coroutines.Job? = null
    @Volatile private var aheadDepth = 0
    private var aheadBase = ""
    private val aheadStreams = com.muselee.harkplayer.player.PrefetchSlots<com.muselee.harkplayer.plugin.PluginStream>()
    private fun episodeKey(vod: Vod, source: com.muselee.harkplayer.data.PlaySource, index: Int) = "${vod.siteKey}|${vod.id}|${source.name}|$index"

    /** Finds an episode's stream in the background without opening a player; [playPlugin] / [playSpider] use it when it is ready. */
    private fun prefetchEpisode(vod: Vod, source: com.muselee.harkplayer.data.PlaySource, index: Int) {
        val key = episodeKey(vod, source, index)
        nextReady.peek(key)?.let { r ->
            // Found ahead already: only its first bytes are still missing.
            if (warmed.add(key)) viewModelScope.launch { runCatching { com.muselee.harkplayer.player.PluginPlayback.warm(r) } }
            return
        }
        viewModelScope.launch { prepareAhead(vod, source, index, warm = true) }
    }

    /**
     * While an episode plays well, find the addresses of up to [depth] episodes after it, one by one, 300 ms apart
     * (小果影视 playback_preloader). Address only: no size check, no proxy, nothing downloads. A failure skips that episode and waits 8 s.
     */
    private fun prefetchAhead(vod: Vod, source: com.muselee.harkplayer.data.PlaySource, index: Int, depth: Int) {
        val pluginId = vod.pluginId ?: return
        aheadDepth = depth
        val base = "${vod.siteKey}|${vod.id}|${source.name}|$index"
        if (aheadJob?.isActive == true && aheadBase == base) return // the running loop reads the new depth
        aheadJob?.cancel(); aheadBase = base
        aheadJob = viewModelScope.launch {
            var i = index + 1
            while (i <= minOf(index + aheadDepth, source.episodes.size - 1)) {
                // The player was closed: stop, the plugin's one line is the next show's now.
                if (!com.muselee.harkplayer.player.BasePlayerActivity.onScreen) break
                val key = episodeKey(vod, source, i)
                val ep = source.episodes[i]
                if (ep.playId != null && !nextReady.has(key) && !aheadStreams.has(key)) {
                    kotlinx.coroutines.delay(if (i == index + 1) 120 else 300)
                    val r = runCatching { com.muselee.harkplayer.plugin.Plugins.play(pluginId, source.name, ep.playId, vod.id, background = true).first() }
                    r.exceptionOrNull()?.let { if (it is kotlinx.coroutines.CancellationException) throw it }
                    if (r.isSuccess) { aheadStreams.put(key, r.getOrThrow()); com.muselee.harkplayer.log.AppLog.i("Play", "已提前找到地址：${vod.name} ${ep.name}") }
                    else { com.muselee.harkplayer.log.AppLog.w("Play", "提前找地址失败，跳过这一集：${r.exceptionOrNull()?.message}"); kotlinx.coroutines.delay(8_000) }
                }
                i++
            }
        }
    }

    private suspend fun prepareAhead(vod: Vod, source: com.muselee.harkplayer.data.PlaySource, index: Int, warm: Boolean) {
        val key = episodeKey(vod, source, index)
        val ep = source.episodes.getOrNull(index) ?: return
        val title = if (source.episodes.size > 1) "${vod.name} ${ep.name}" else vod.name
        val site = siteOf(vod)
        run {
            runCatching {
                val pluginId = vod.pluginId
                val ready = when {
                    pluginId != null -> {
                        val stream = aheadStreams.take(key)
                            ?: if (ep.playId != null) com.muselee.harkplayer.plugin.Plugins.play(pluginId, source.name, ep.playId, vod.id, background = true).first()
                            else com.muselee.harkplayer.plugin.PluginStream(ep.name, ep.url, com.muselee.harkplayer.plugin.PluginVideo.format(ep.format, ep.url), ep.headers, null, emptyList())
                        com.muselee.harkplayer.player.PluginPlayback.prepare(title, stream, com.muselee.harkplayer.plugin.Plugins.manifest(pluginId))
                    }
                    site != null && site.isSpider -> {
                        // Only a plain stream can be made ready; sniffing and the spider's own proxy open as before.
                        val t = com.muselee.harkplayer.spider.Spiders.play(site, source.name, ep.url, _state.value.config?.parses.orEmpty())
                        if (t !is com.muselee.harkplayer.spider.PlayTarget.Direct || t.url.startsWith("http://127.0.0.1")) return@runCatching
                        com.muselee.harkplayer.player.PluginPlayback.prepare(title,
                            com.muselee.harkplayer.plugin.PluginStream(title, t.url, com.muselee.harkplayer.plugin.PluginVideo.format("", t.url), t.headers, null, emptyList()),
                            null, trusted = true)
                    }
                    else -> return@runCatching
                }
                nextReady.put(key, ready)
                if (warm && warmed.add(key)) com.muselee.harkplayer.player.PluginPlayback.warm(ready)
                com.muselee.harkplayer.log.AppLog.i("Play", "已提前准备好：$title")
            }.onFailure { e -> if (e !is kotlinx.coroutines.CancellationException) com.muselee.harkplayer.log.AppLog.w("Play", "提前准备下一集失败（到时照常取流）：${e.message}") }
        }
    }

    /** Asks the plugin for the episode's stream, then plays it. */
    fun playPlugin(context: android.content.Context, vod: Vod, source: com.muselee.harkplayer.data.PlaySource, index: Int) {
        val pluginId = vod.pluginId ?: return
        val ep = source.episodes.getOrNull(index) ?: return
        val openId = com.muselee.harkplayer.player.PlaybackSession.currentId
        nextReady.take(episodeKey(vod, source, index))?.let { ready ->
            com.muselee.harkplayer.player.PlayTiming.mark("用提前准备好的下一集")
            com.muselee.harkplayer.player.PluginPlayback.launch(context, ready, takeResume()); return
        }
        // Read now: a quick second tap must not hand this episode's resume point to the next one.
        val resumeMs = takeResume()
        playJob?.cancel() // an older tap still loading must not start after this one
        playJob = viewModelScope.launch {
            runCatching {
                val title = if (source.episodes.size > 1) "${vod.name} ${ep.name}" else vod.name
                val stream = aheadStreams.take(episodeKey(vod, source, index))
                    ?: if (ep.playId != null) com.muselee.harkplayer.plugin.Plugins.play(pluginId, source.name, ep.playId, vod.id).first()
                    else com.muselee.harkplayer.plugin.PluginStream(ep.name, ep.url, com.muselee.harkplayer.plugin.PluginVideo.format(ep.format, ep.url), ep.headers, null, emptyList())
                com.muselee.harkplayer.player.PlayTiming.mark("插件取流")
                // The user left the page while the stream was being found: don't pop a player up afterwards.
                if (!com.muselee.harkplayer.player.PlaybackSession.isCurrent(openId)) return@runCatching
                val ready = com.muselee.harkplayer.player.PluginPlayback.prepare(title, stream, com.muselee.harkplayer.plugin.Plugins.manifest(pluginId))
                // Checked again after the address/size checks: the user may have left during them.
                if (!com.muselee.harkplayer.player.PlaybackSession.isCurrent(openId)) return@runCatching
                com.muselee.harkplayer.player.PluginPlayback.launch(context, ready, resumeMs)
            }.onFailure { e ->
                // Only the show still open reports (an old one failing late must not show on the new one).
                if (e !is kotlinx.coroutines.CancellationException && com.muselee.harkplayer.player.PlaybackSession.isCurrent(openId)) {
                    com.muselee.harkplayer.player.PlaybackSession.fail(e.message); _state.update { it.copy(message = "播放失败：${e.message}") }
                }
            }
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
        val site = siteOf(vod)
        com.muselee.harkplayer.player.PlayTiming.mark("开始取流 ${source.name} 第${index + 1}集")
        val resumeMs = recordPlay(vod, source, index)
        // Lets the player show 线路 / 选集 and open other episodes through this same path.
        com.muselee.harkplayer.player.PlaybackSession.begin(vod.name,
            vod.sources.map { com.muselee.harkplayer.player.PlaybackSession.Line(it.name, it.episodes.map { e -> e.name }) },
            vod.sources.indexOf(source).coerceAtLeast(0), index) { ctx, l, e -> vod.sources.getOrNull(l)?.let { playEpisode(ctx, vod, it, e) } }
        com.muselee.harkplayer.player.PlaybackSession.prefetcher = { l, e -> vod.sources.getOrNull(l)?.let { prefetchEpisode(vod, it, e) } }
        com.muselee.harkplayer.player.PlaybackSession.aheader = { l, e, d -> vod.sources.getOrNull(l)?.let { prefetchAhead(vod, it, e, d) } }
        when {
            vod.pluginId != null -> playPlugin(context, vod, source, index)
            site != null && site.isSpider -> playSpider(context, site, vod, source, index)
            else -> com.muselee.harkplayer.player.PlayerLauncher.playlist(context, vod.name, source.episodes.map { it.name }, source.episodes.map { it.url }, index, startMs = resumeMs)
        }
    }

    private fun playSpider(context: android.content.Context, site: Site, vod: Vod, source: com.muselee.harkplayer.data.PlaySource, index: Int) {
        val ep = source.episodes.getOrNull(index) ?: return
        val title = if (source.episodes.size > 1) "${vod.name} ${ep.name}" else vod.name
        val openId = com.muselee.harkplayer.player.PlaybackSession.currentId
        nextReady.take(episodeKey(vod, source, index))?.let { ready ->
            com.muselee.harkplayer.player.PlayTiming.mark("用提前准备好的下一集")
            com.muselee.harkplayer.player.PluginPlayback.launch(context, ready, takeResume()); return
        }
        val resumeMs = takeResume()
        playJob?.cancel()
        playJob = viewModelScope.launch {
            runCatching {
                val target = com.muselee.harkplayer.spider.Spiders.play(site, source.name, ep.url, _state.value.config?.parses.orEmpty())
                com.muselee.harkplayer.player.PlayTiming.mark("爬虫取流")
                // The user left the page while the stream was being found: don't pop a player up afterwards.
                if (!com.muselee.harkplayer.player.PlaybackSession.isCurrent(openId)) return@runCatching
                when (val t = target) {
                    is com.muselee.harkplayer.spider.PlayTarget.Sniff -> SniffActivity.autoplay(context, title, t.url, t.headers)
                    is com.muselee.harkplayer.spider.PlayTarget.Direct ->
                        if (t.url.startsWith("http://127.0.0.1")) {
                            // The spider's local proxy: content type unknown from the url, so mpv probes it.
                            com.muselee.harkplayer.player.PlayerLauncher.playlist(context, title, listOf(title), listOf(t.url), 0, mpv = true, headers = t.headers, startMs = resumeMs)
                        } else com.muselee.harkplayer.player.PluginPlayback.play(context, title,
                            com.muselee.harkplayer.plugin.PluginStream(title, t.url, com.muselee.harkplayer.plugin.PluginVideo.format("", t.url), t.headers, null, emptyList()),
                            null, trusted = true, startMs = resumeMs)
                    is com.muselee.harkplayer.spider.PlayTarget.Parsed -> error("unreachable")
                }
            }.onFailure { e -> if (e !is kotlinx.coroutines.CancellationException && com.muselee.harkplayer.player.PlaybackSession.isCurrent(openId)) { com.muselee.harkplayer.player.PlaybackSession.fail(e.message); _state.update { it.copy(message = "播放失败：${e.message}") } } }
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

    fun showMessage(text: String) = _state.update { it.copy(message = text) }

    // ---- 设置 ----

    /** 我的订阅 page: saves the list and reloads. An empty list just clears it. */
    fun saveSubscriptions(urls: List<String>) {
        val text = urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")
        if (text.isEmpty()) {
            viewModelScope.launch { settings.setSubscriptionUrl("") }
            _state.update { it.copy(subscriptionUrl = "", config = null, site = null, videos = emptyList(), categories = emptyList()) }
        } else loadSubscription(text)
    }

    /** 一键更新插件: re-downloads every subscription, plugin and spider file, then reloads the sources. */
    fun updatePlugins(only: Site? = null) {
        val st = _state.value
        if (st.update.running) return
        if (st.subscriptionUrl.isBlank()) { showMessage("还没有订阅，先在「我的订阅」里添加"); return }
        viewModelScope.launch {
            _state.update { it.copy(update = UpdateUi(running = true)) }
            runCatching {
                repo.updatePlugins(st.subscriptionUrl, st.config?.sites.orEmpty(), only) { d, t ->
                    _state.update { it.copy(update = it.update.copy(done = d, total = t)) }
                }
            }.onSuccess { r ->
                val time = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date())
                if (only == null) settings.setLastUpdate("$time · ${r.summary}")
                _state.update { it.copy(update = UpdateUi(result = r), message = r.summary) }
                // Quiet: keep showing what is on screen; it redraws only if the subscription changed.
                loadSubscription(st.subscriptionUrl, save = false, quiet = true)
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.update { it.copy(update = UpdateUi(), message = "更新失败：${e.message}") }
            }
        }
    }
}
