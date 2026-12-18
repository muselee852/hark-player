package com.muselee.harkplayer.data

/** How the 片源 panel groups sources. */
enum class SourceGroup(val label: String) { VIDEO("影视"), SHORT("短剧"), LIVE("直播"), OTHER("其他") }

/** One block of the 片源 sheet. [group] is set for the type blocks (the jump chips scroll to them). */
data class SourceSection(val title: String, val sites: List<Site>, val group: SourceGroup? = null)

/**
 * Ordering and picking for 100+ sources: the 片源 sheet (最近使用, 我的常用, then by type), recent / starred lists,
 * and which sources a search asks first. Pure; the lists are site keys, newest first.
 */
object SourceCatalog {
    const val MAX_RECENT = 5
    /** Sources the first search asks at most (常用 + 最近). */
    const val SEARCH_CAP = 20

    /** idj1 plugins say their type; TVBox sites don't, so a "短剧" in the name is the only hint. */
    fun groupOf(site: Site, pluginType: String?): SourceGroup = when {
        site.type == Site.PLUGIN -> when (pluginType) {
            "video" -> SourceGroup.VIDEO
            "shortdrama" -> SourceGroup.SHORT
            "live" -> SourceGroup.LIVE
            else -> SourceGroup.OTHER
        }
        "短剧" in site.name -> SourceGroup.SHORT
        else -> SourceGroup.VIDEO
    }

    fun pushRecent(recent: List<String>, key: String, max: Int = MAX_RECENT): List<String> =
        if (key.isBlank()) recent else (listOf(key) + recent.filterNot { it == key }).take(max)

    /** Star / unstar; a new star goes first. */
    fun toggleStar(starred: List<String>, key: String): List<String> =
        if (key in starred) starred - key else listOf(key) + starred

    /**
     * The panel: with a [query], one block of name matches; otherwise 最近 & 常用 (recent then starred), then each
     * type in [SourceGroup] order. Only supported sites; empty blocks are left out. A site may show in several blocks.
     */
    fun sections(sites: List<Site>, groups: Map<String, SourceGroup>, recent: List<String>, starred: List<String>,
                 query: String = ""): List<SourceSection> {
        val usable = sites.filter { it.supported }
        val q = query.trim()
        if (q.isNotEmpty()) {
            val hits = usable.filter { it.name.contains(q, ignoreCase = true) }
            return if (hits.isEmpty()) emptyList() else listOf(SourceSection("搜索结果", hits))
        }
        val byKey = usable.associateBy { it.key }
        return buildList {
            (recent.take(MAX_RECENT) + starred).distinct().mapNotNull { byKey[it] }
                .takeIf { it.isNotEmpty() }?.let { add(SourceSection(PINNED, it)) }
            SourceGroup.entries.forEach { g ->
                val list = usable.filter { (groups[it.key] ?: SourceGroup.VIDEO) == g }
                if (list.isNotEmpty()) add(SourceSection(g.label, list, g))
            }
        }
    }

    const val PINNED = "最近 & 常用 ★"

    /** 首页 tab row: recent, then starred, then every other supported source in config order. */
    fun tabOrder(sites: List<Site>, recent: List<String>, starred: List<String>): List<Site> {
        val usable = sites.filter { it.supported }
        val byKey = usable.associateBy { it.key }
        val first = (recent.take(MAX_RECENT) + starred).distinct().mapNotNull { byKey[it] }
        return first + usable.filterNot { it in first }
    }

    /** Sources a search may ask: supported and searchable. */
    fun searchable(sites: List<Site>): List<Site> = sites.filter { it.supported && it.searchable }

    /** First search: 我的常用, then 最近使用, then the current source; at most [cap], no repeats. */
    fun searchFirst(sites: List<Site>, starred: List<String>, recent: List<String>, current: String?,
                    cap: Int = SEARCH_CAP): List<Site> {
        val byKey = searchable(sites).associateBy { it.key }
        return (starred + recent + listOfNotNull(current)).distinct().mapNotNull { byKey[it] }.take(cap)
    }

    /** 搜索全部片源: every searchable source not asked yet, in config order. */
    fun searchRest(sites: List<Site>, asked: Set<String>): List<Site> = searchable(sites).filter { it.key !in asked }
}
