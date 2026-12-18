package com.muselee.harkplayer.ui

import com.muselee.harkplayer.data.Vod

/** Splits the loaded list into the home banner (first items with a cover) and the poster grid below it. */
data class HomeLayout(val hero: List<Vod>, val grid: List<Vod>) {
    companion object {
        /** Lists shorter than this show no banner, so the page never ends right after it. */
        private const val MIN_FOR_HERO = 3

        fun split(videos: List<Vod>, searching: Boolean, max: Int = 5): HomeLayout {
            if (searching || videos.size < MIN_FOR_HERO) return HomeLayout(emptyList(), videos)
            val heroIdx = videos.indices.filter { videos[it].pic.isNotBlank() }.take(max).toSet()
            return HomeLayout(heroIdx.map { videos[it] }, videos.filterIndexed { i, _ -> i !in heroIdx })
        }
    }
}

/** One 首页 block, e.g. "热门电视剧" with 更多 › opening [categoryId] (null: no matching category). */
data class HomeSection(val title: String, val categoryId: String?, val videos: List<Vod>)

object HomeSections {
    private const val MIN = 3

    /**
     * Groups the home list by each item's type (MacCMS `type_name`, spider `type_name`) when that gives at least two
     * groups of [MIN]+ items; otherwise one "热门推荐" block. Items with no / rare type go to a last "更多推荐".
     */
    fun split(videos: List<Vod>, categories: List<com.muselee.harkplayer.data.Category>): List<HomeSection> {
        if (videos.isEmpty()) return emptyList()
        val groups = videos.filter { it.typeName.isNotBlank() }.groupBy { it.typeName.trim() }.filterValues { it.size >= MIN }
        if (groups.size < 2) return listOf(HomeSection("热门推荐", null, videos))
        val rest = videos.filterNot { it.typeName.trim() in groups }
        return groups.map { (type, list) -> HomeSection("热门$type", categories.firstOrNull { it.name == type }?.id, list) } +
            (if (rest.isNotEmpty()) listOf(HomeSection("更多推荐", null, rest)) else emptyList())
    }
}
