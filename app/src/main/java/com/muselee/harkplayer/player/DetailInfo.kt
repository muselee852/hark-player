package com.muselee.harkplayer.player

/**
 * What the portrait player shows under the video for a show (the old 详情 page, merged into the player).
 * Pure data + rules, no Android types, so they are unit-tested.
 */
data class DetailInfo(
    val name: String,
    val pic: String = "",
    val picHeaders: Map<String, String> = emptyMap(),
    /** 类型, 年份, 地区 (blank parts are dropped). */
    val tags: List<String> = emptyList(),
    val remarks: String = "",
    val intro: String = "",
    /** WatchStore key, for the 收藏 star. */
    val favoriteKey: String = "",
) {
    companion object {
        /** "类型 · 年份 · 地区 · N集 · 备注": blanks and repeats dropped; N集 only for a series. */
        fun metaLine(tags: List<String>, episodes: Int, remarks: String): String =
            (tags + (if (episodes > 1) "${episodes}集" else "") + remarks)
                .map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" · ")

        /** Intro as plain text: tags stripped, &nbsp; and runs of blank space collapsed. */
        fun cleanIntro(html: String): String =
            html.replace(Regex("<[^>]*>"), "").replace("&nbsp;", " ").replace(Regex("[ \\t]+"), " ").trim()

        /**
         * Where opening a show starts: the line and episode watched last (by line name), else line 1 episode 1.
         * [episodeCounts] is each line's episode count; a line with no episodes is never picked.
         * Returns null when no line has anything to play.
         */
        fun startPick(lineNames: List<String>, episodeCounts: List<Int>, lastLine: String?, lastEpisode: Int?): Pair<Int, Int>? {
            val seen = lineNames.indexOf(lastLine).takeIf { it >= 0 && episodeCounts.getOrElse(it) { 0 } > 0 }
            if (seen != null) return seen to (lastEpisode ?: 0).coerceIn(0, episodeCounts[seen] - 1)
            val first = episodeCounts.indexOfFirst { it > 0 }
            return if (first >= 0) first to 0 else null
        }
    }
}
