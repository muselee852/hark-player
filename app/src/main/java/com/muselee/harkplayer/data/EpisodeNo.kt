package com.muselee.harkplayer.data

/**
 * Episode number from a folder item's name, only when the name clearly is an episode:
 * 第7集 / 第七集 / 第12话 / EP03 / E3 / S01E04 / a bare number ("07.mp4"). Any other name → null,
 * so a folder of ordinary videos (e.g. "ohhanna-01.mp4") keeps its picture cards.
 */
object EpisodeNo {
    private val ext = Regex("""\.(mp4|mkv|ts|m3u8|flv|avi|mov|webm|rmvb)$""", RegexOption.IGNORE_CASE)
    private val chineseEp = Regex("""第\s*([0-9]+|[零〇一二两三四五六七八九十百千]+)\s*[集话話期回]""")
    private val sxe = Regex("""(?i)\bS\d{1,2}\s*E(\d{1,4})\b""")
    private val ep = Regex("""(?i)(?:^|[^a-z0-9])EP?\s*(\d{1,4})(?![0-9])""")
    private val bare = Regex("""^\s*[\[(（【]?\s*(\d{1,4})\s*[\])）】]?\s*$""")

    fun of(name: String): Int? {
        val n = name.trim().replace(ext, "")
        chineseEp.find(n)?.let { return number(it.groupValues[1]) }
        sxe.find(n)?.let { return it.groupValues[1].toIntOrNull() }
        bare.find(n)?.let { return it.groupValues[1].toIntOrNull() }
        ep.find(n)?.let { return it.groupValues[1].toIntOrNull() }
        return null
    }

    /** Numbers for every item, in the items' order; null unless all (at least 2) are episodes with distinct numbers. */
    private val VIDEO_EXT = Regex("""\.(mp4|mkv|avi|mov|m4v|webm|ts|flv|wmv|rmvb|3gp)$""", RegexOption.IGNORE_CASE)
    private val SIZE = Regex("""^\s*[\d.]+\s*[KMGT]B\s*$""", RegexOption.IGNORE_CASE)

    /** A folder item that is a video file (name ends in a video type, or the plugin shows its size), not a sub-folder. */
    fun isVideoFile(name: String, remarks: String): Boolean = VIDEO_EXT.containsMatchIn(name.trim()) || SIZE.matches(remarks)

    fun all(names: List<String>): List<Int>? {
        if (names.size < 2) return null
        val nums = names.map { of(it) ?: return null }
        return nums.takeIf { it.toSet().size == it.size }
    }

    private fun number(s: String): Int? = s.toIntOrNull() ?: chinese(s)

    private fun chinese(s: String): Int? {
        val d = mapOf('零' to 0, '〇' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
        var total = 0; var cur = 0
        for (c in s) {
            when (c) {
                '十' -> { total += (if (cur == 0) 1 else cur) * 10; cur = 0 }
                '百' -> { total += (if (cur == 0) 1 else cur) * 100; cur = 0 }
                '千' -> { total += (if (cur == 0) 1 else cur) * 1000; cur = 0 }
                else -> cur = d[c] ?: return null
            }
        }
        return (total + cur).takeIf { it > 0 }
    }
}
