package com.muselee.harkplayer.data

/** Parses live TV lists in M3U (#EXTINF) or TXT ("分组,#genre#" / "名称,地址") format. */
object LiveParser {
    private const val DEFAULT_GROUP = "未分组"

    fun parse(text: String): List<ChannelGroup> {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val isM3u = lines.firstOrNull()?.startsWith("#EXTM3U") == true || lines.any { it.startsWith("#EXTINF") }
        return if (isM3u) parseM3u(lines) else parseTxt(lines)
    }

    private fun parseM3u(lines: List<String>): List<ChannelGroup> {
        val builder = GroupBuilder()
        var pendingName: String? = null
        var pendingGroup = DEFAULT_GROUP
        var pendingLogo = ""
        for (line in lines) {
            when {
                line.startsWith("#EXTINF") -> {
                    pendingName = line.substringAfterLast(",").trim()
                    pendingGroup = attr(line, "group-title")?.ifBlank { null } ?: DEFAULT_GROUP
                    pendingLogo = attr(line, "tvg-logo") ?: ""
                }
                line.startsWith("#") -> Unit
                pendingName != null -> {
                    builder.add(pendingGroup, pendingName, listOf(line), pendingLogo)
                    pendingName = null
                }
            }
        }
        return builder.build()
    }

    private fun parseTxt(lines: List<String>): List<ChannelGroup> {
        val builder = GroupBuilder()
        var group = DEFAULT_GROUP
        for (line in lines) {
            val comma = line.indexOf(',')
            if (comma <= 0) continue
            val name = line.substring(0, comma).trim()
            val rest = line.substring(comma + 1).trim()
            if (rest.startsWith("#genre#")) { group = name; continue }
            val urls = rest.split("#").map { it.trim() }.filter { it.contains("://") }
            if (urls.isNotEmpty()) builder.add(group, name, urls, "")
        }
        return builder.build()
    }

    private fun attr(line: String, key: String): String? =
        Regex("""$key="([^"]*)"""").find(line)?.groupValues?.get(1)

    private class GroupBuilder {
        private val groups = LinkedHashMap<String, LinkedHashMap<String, Channel>>()
        fun add(group: String, name: String, urls: List<String>, logo: String) {
            val channels = groups.getOrPut(group) { LinkedHashMap() }
            val old = channels[name]
            channels[name] = if (old == null) Channel(name, urls, logo) else old.copy(urls = old.urls + urls)
        }
        fun build() = groups.map { (name, ch) -> ChannelGroup(name, ch.values.toList()) }
    }
}
