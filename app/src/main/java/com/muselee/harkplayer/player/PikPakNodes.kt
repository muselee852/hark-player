package com.muselee.harkplayer.player

import java.util.concurrent.ConcurrentHashMap

/**
 * PikPak download nodes ("分店"). A signed link on dl-z01a-0063.mypikpak.com also works on its sibling nodes
 * dl-z01a-00NN.mypikpak.com: same path and query, only the host changes (idea from the MIT-licensed
 * NihilDigit/pikpak-kotlin HostHealth; verified 12-21 from the sandbox: 206 with the same Content-Range on
 * 0026/0041/0042/0045/0048/0050/0052/0063, speeds 0.3 to 2.1 MB/s). Which node is fast depends on where the
 * user is, so nodes are measured live instead of using a fixed list.
 */
object PikPakNodes {
    data class Node(val family: String, val number: Int, val width: Int, val root: String) {
        val host: String get() = "$family-${number.toString().padStart(width, '0')}.$root"
    }

    private val SHAPE = Regex("""^(dl-[a-z0-9]+)-(\d+)\.(.+)$""")

    /** Starting siblings to try when no other node is known yet (pikpak-kotlin seeds). */
    private val SEEDS = (41..50).toList()

    fun hostOf(url: String): String = url.substringAfter("://", "").substringBefore('/').substringBefore('?').lowercase()

    /** Null for anything that is not a rewritable PikPak edge node (dl-a10b-* is archive storage: siblings return empty bodies). */
    fun parse(url: String): Node? {
        val authority = url.substringAfter("://", "").substringBefore('/').substringBefore('?')
        if (authority.contains(':') || authority.contains('@')) return null
        val m = SHAPE.matchEntire(authority.lowercase()) ?: return null
        val family = m.groupValues[1]
        if (family == "dl-a10b") return null
        val root = m.groupValues[3]
        if (root != "mypikpak.com" && root != "mypikpak.net") return null
        return Node(family, m.groupValues[2].toInt(), m.groupValues[2].length, root)
    }

    fun rewrite(url: String, to: Node): String {
        val scheme = url.substringBefore("://")
        val rest = url.substringAfter("://")
        val authority = rest.substringBefore('/')
        return "$scheme://${to.host}${rest.removePrefix(authority)}"
    }

    /** "x_limited=1" when the link carries PikPak's rate-limit mark, else "". Logged, not acted on. */
    fun limitMark(url: String): String = Regex("""[?&](x_limited=[^&]*)""").find(url)?.groupValues?.get(1).orEmpty()

    /** Measured speed (bytes/s) per node host, newest last; shared by every stream. */
    private val rates = ConcurrentHashMap<String, List<Double>>()
    /** Node numbers seen in real links, per family+root. */
    private val learned = ConcurrentHashMap<String, Set<Int>>()

    fun learn(node: Node) { learned.merge("${node.family}.${node.root}", setOf(node.number)) { a, b -> a + b } }

    fun record(host: String, bytesPerSecond: Double) {
        rates.merge(host, listOf(bytesPerSecond)) { a, b -> (a + b).takeLast(MAX_SAMPLES) }
    }

    fun median(host: String): Double? = rates[host]?.takeIf { it.isNotEmpty() }?.sorted()?.let { it[(it.size - 1) / 2] }

    /**
     * The node to move to from [current]: a node not measured yet first (learned ones, then seeds), else the
     * fastest measured one when it beat [currentRate]. Null when there is nothing better to try.
     */
    fun next(current: Node, currentRate: Double): Node? {
        val numbers = (learned["${current.family}.${current.root}"].orEmpty().sorted() + SEEDS).distinct()
            .filter { it != current.number }
        val siblings = numbers.map { current.copy(number = it) }
        if (siblings.count { median(it.host) != null } < MAX_EXPLORE) siblings.firstOrNull { median(it.host) == null }?.let { return it }
        val best = siblings.maxByOrNull { median(it.host) ?: 0.0 } ?: return null
        return best.takeIf { (median(it.host) ?: 0.0) > currentRate }
    }

    internal fun resetForTest() { rates.clear(); learned.clear() }

    private const val MAX_SAMPLES = 6
    /** Untried nodes are explored only until this many siblings have been measured; then the fastest one wins. */
    private const val MAX_EXPLORE = 3
}
