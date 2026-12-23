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

        /**
         * The one grey line under the title (user 12-19: "1080P 2.9GB" was printed three times, in separate grey
         * lines): [mediaInfo] ("4K 50帧 26GB"), then 类型/年份/地区, N集, 备注, and a tag-like [intro] that is too
         * short to be a real 简介. A part whose words all appear in an earlier part is dropped.
         */
        fun infoLine(mediaInfo: String, tags: List<String>, episodes: Int, remarks: String, intro: String): String {
            // 备注 already says "全1000集"/"共6集": our own "1000集" would only repeat it (apksim run 12-23: "1000集 · 全1000集").
            val count = if (episodes > 1 && !Regex("(全|共)\\s*$episodes\\s*集").containsMatchIn(remarks)) "${episodes}集" else ""
            val parts = (listOf(mediaInfo) + tags + count + remarks +
                (if (isTagLike(intro)) intro else "")).flatMap { it.split('·') }.map { it.trim() }.filter { it.isNotEmpty() }
            val kept = ArrayList<String>()
            for (p in parts) {
                val seen = kept.flatMap { words(it) }.toSet()
                val mine = words(p)
                if (mine.isNotEmpty() && !seen.containsAll(mine)) kept += p
            }
            return kept.joinToString(" · ")
        }

        /** A real 简介 is a sentence; a few words like "漫画 共6集" are only tags. */
        fun isTagLike(intro: String) = intro.isNotBlank() && intro.trim().length <= 15

        private fun words(s: String) = s.lowercase().split(Regex("[\\s·|/,，、]+")).filter { it.isNotEmpty() }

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
