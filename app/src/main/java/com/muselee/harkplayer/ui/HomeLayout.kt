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
