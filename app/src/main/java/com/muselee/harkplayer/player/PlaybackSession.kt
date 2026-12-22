package com.muselee.harkplayer.player

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The series behind the player: all 线路 (play sources) and their episodes, so the player can show 选集 / 线路 and play
 * the next episode even when each episode's stream is resolved one at a time (plugins, spiders).
 *
 * The detail screen calls [begin] right before it resolves an episode; [PlayerLauncher] attaches the session to the
 * player it starts. Picking another episode in the player calls [open], which runs the detail screen's own play path
 * again (same resolving, routing and proxy logic) and the result lands back in the player.
 */
object PlaybackSession {
    data class Line(val name: String, val episodes: List<String>)

    var vodName = ""; private set
    var lines: List<Line> = emptyList(); private set
    var line = 0; private set
    var episode = 0; private set
    private var opener: ((Context, Int, Int) -> Unit)? = null
    private var armedAt = 0L

    /** Last resolve failure while the player waits for a new episode; the player shows it on its error card. */
    @Volatile var failure: String? = null

    // ---- the show the player page is for (tapping a show opens the player straight away) ----
    /** Title, cover, tags, intro shown under the video; observable, so the page updates when the detail arrives. */
    var info by mutableStateOf<DetailInfo?>(null)
    var onFavorite: (() -> Unit)? = null; private set
    var onChangeSource: (() -> Unit)? = null; private set
    /** Runs the whole open again (detail + play) when the first open failed before any line was known. */
    private var restart: ((Context) -> Unit)? = null
    private var openId = 0
    /** Set when the open turned out to be a folder (list-mode plugin): the waiting player closes itself. */
    @Volatile var dismissed = false; private set

    /** A new show is being opened: forget the previous one's lines and opener. Returns its id (see [isCurrent]). */
    fun prepare(info: DetailInfo, onFavorite: () -> Unit, onChangeSource: () -> Unit, restart: (Context) -> Unit): Int {
        this.info = info
        this.onFavorite = onFavorite
        this.onChangeSource = onChangeSource
        this.restart = restart
        lines = emptyList(); line = 0; episode = 0; opener = null; prefetcher = null; aheader = null; vodName = info.name
        failure = null; dismissed = false
        return ++openId
    }

    /** False once the user left the waiting player or opened another show. */
    fun isCurrent(id: Int) = id == openId
    val currentId get() = openId

    /** The waiting player was closed before anything played. */
    fun abandon() { openId++ }

    fun dismiss() { dismissed = true }

    /** 重试 on the waiting player: the same episode again, or the whole open when no line was known yet. */
    fun retry(context: Context) {
        failure = null
        if (!open(context, line, episode)) restart?.invoke(context)
    }

    fun begin(vodName: String, lines: List<Line>, line: Int, episode: Int, opener: (Context, Int, Int) -> Unit) {
        this.vodName = vodName
        this.lines = lines
        this.line = line.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        this.episode = episode
        this.opener = opener
        failure = null
        armedAt = System.currentTimeMillis()
    }

    /**
     * Called by [PlayerLauncher]: true when this launch belongs to the series just armed.
     * shortcut: matched by name prefix + a 2-minute window; a launch from another screen within that window for a title
     * starting with the same name would wrongly show these episodes. Upgrade to an explicit token through the call chain.
     */
    fun claim(launchName: String): Boolean {
        val ok = armedAt != 0L && System.currentTimeMillis() - armedAt < 120_000 &&
            (vodName.isBlank() || launchName.startsWith(vodName))
        armedAt = 0L
        return ok
    }

    fun fail(message: String?) { failure = message ?: "打开失败" }

    fun hasNext() = episode < (lines.getOrNull(line)?.episodes?.lastIndex ?: -1)

    fun open(context: Context, line: Int, episode: Int): Boolean {
        val o = opener ?: return false
        if (lines.getOrNull(line)?.episodes?.getOrNull(episode) == null) return false
        failure = null
        o(context, line, episode)
        return true
    }

    /** Set by the detail screen with [begin]: makes an episode ready ahead (the player calls [prefetch] near the end). */
    var prefetcher: ((Int, Int) -> Unit)? = null

    /** Set with [prefetcher]: finds the addresses of the [depth] episodes after [episode] (the player calls [ahead]). */
    var aheader: ((Int, Int, Int) -> Unit)? = null

    fun ahead(line: Int, episode: Int, depth: Int) { if (lines.getOrNull(line) != null) aheader?.invoke(line, episode, depth) }

    fun prefetch(line: Int, episode: Int) {
        if (lines.getOrNull(line)?.episodes?.getOrNull(episode) != null) prefetcher?.invoke(line, episode)
    }

    /** Native playlist moved on by itself (ExoPlayer with a full episode list). */
    fun moved(episode: Int) { this.episode = episode }
}
