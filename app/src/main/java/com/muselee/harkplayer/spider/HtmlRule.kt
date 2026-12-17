package com.muselee.harkplayer.spider

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.select.Elements

/**
 * The 海阔 / drpy html rule language behind the `pdfh` / `pdfa` / `pd` globals JS spiders call:
 * `sel1&&sel2&&Option`, each part a CSS selector (jsoup) optionally ending in `:eq(n)` (negative counts from the end)
 * and `--sel` parts that are removed first; the last part of pdfh/pd is `Text`, `Html` or an attribute name
 * (`a||b` tries each). Every part but the last of pdfa picks its first match unless it names an index itself.
 */
object HtmlRule {
    private val NO_INDEX = Regex(":eq|:lt|:gt|:first|:last|^body$|^#")
    private val URL_ATTR = Regex("(url|src|href|-original|-src|-play|-url|style)$", RegexOption.IGNORE_CASE)
    private val SPECIAL_URL = Regex("^(ftp|magnet|thunder|ws):", RegexOption.IGNORE_CASE)
    // jQuery's :first / :last, not CSS :first-child / :last-of-type.
    private val FIRST = Regex(":first(?![-\\w])")
    private val LAST = Regex(":last(?![-\\w])")

    fun pdfa(html: String, rule: String): List<String> {
        if (html.isEmpty() || rule.isBlank()) return emptyList()
        return select(Jsoup.parse(html), toSelectors(rule.trim(), first = false)).map { it.outerHtml() }
    }

    fun pdfh(html: String, rule: String, baseUrl: String = ""): String {
        if (html.isEmpty() || rule.isBlank()) return ""
        val r = rule.trim()
        val doc = Jsoup.parse(html)
        when (r) {
            "Text", "body&&Text" -> return doc.text()
            "Html", "body&&Html" -> return doc.body().html()
        }
        val option = if (r.contains("&&")) r.substringAfterLast("&&") else null
        val path = if (option != null) r.substringBeforeLast("&&") else r
        val el = select(doc, toSelectors(path, first = true)).firstOrNull() ?: return ""
        return when (option) {
            null -> el.outerHtml()
            "Text" -> el.text()
            "Html" -> el.html()
            else -> attr(el, option, baseUrl)
        }
    }

    private fun attr(el: Element, option: String, baseUrl: String): String {
        for (name in option.split("||")) {
            var v = el.attr(name.trim())
            if (v.isEmpty()) continue
            if (name.contains("style", true) && v.contains("url(")) {
                v = Regex("url\\((.*?)\\)").find(v)?.groupValues?.get(1)?.trim()?.trim('\'', '"') ?: v
            }
            if (baseUrl.isNotEmpty() && URL_ATTR.containsMatchIn(name.trim()) && !SPECIAL_URL.containsMatchIn(v)) {
                v = if (v.contains("http")) v.substring(v.indexOf("http")) else join(baseUrl, v)
            }
            return v
        }
        return ""
    }

    fun join(base: String, rel: String): String =
        base.toHttpUrlOrNull()?.resolve(rel)?.toString() ?: runCatching { java.net.URI(base).resolve(rel).toString() }.getOrDefault(rel)

    /** `a&&b&&c` → ["a:eq(0)", "b:eq(0)", "c"] (c also gets :eq(0) when [first]); then split on spaces like drpy. */
    internal fun toSelectors(rule: String, first: Boolean): List<String> {
        val parts = rule.split("&&")
        val joined = parts.mapIndexed { i, p ->
            val last = p.trim().split(' ').last()
            if (NO_INDEX.containsMatchIn(last) || (!first && i == parts.lastIndex)) p.trim() else "${p.trim()}:eq(0)"
        }.joinToString(" ")
        return joined.split(' ').filter { it.isNotBlank() }
    }

    private fun select(root: Element, selectors: List<String>): List<Element> {
        var current: List<Element> = listOf(root)
        for (s in selectors) {
            var sel = s.replace(FIRST, ":eq(0)").replace(LAST, ":eq(-1)")
            var excludes = emptyList<String>()
            var index: Int? = null
            if (sel.contains(":eq(")) {
                val pos = sel.substringAfter(":eq(")
                index = pos.substringBefore(')').trim().toIntOrNull()
                val rest = pos.substringAfter(')', "")
                sel = sel.substringBefore(":eq(")
                if (sel.contains("--")) { excludes = sel.split("--").drop(1); sel = sel.substringBefore("--") }
                else if (rest.contains("--")) excludes = rest.split("--").drop(1)
            } else if (sel.contains("--")) {
                excludes = sel.split("--").drop(1); sel = sel.substringBefore("--")
            }
            var found: List<Element> = try { Elements(current).select(sel) } catch (e: Exception) { return emptyList() }
            if (index != null) found = listOfNotNull(found.getOrNull(if (index < 0) found.size + index else index))
            if (excludes.isNotEmpty()) found = found.map { e -> e.clone().also { c -> excludes.forEach { x -> runCatching { c.select(x).remove() } } } }
            if (found.isEmpty()) return emptyList()
            current = found
        }
        return current
    }
}
