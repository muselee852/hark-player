package com.muselee.harkplayer.player

import android.content.Context

/** Small synchronous player settings (read when a player opens). */
class PlayerPrefs(context: Context) {
    private val sp = context.getSharedPreferences("player", Context.MODE_PRIVATE)

    /**
     * 后台播放: 0 = 关 (pause when leaving), 1 = 继续播放 (sound in background / screen off), 2 = 画中画.
     * Default 继续播放 (user 12-18); new key so the old default 关 does not carry over.
     */
    var backgroundMode: Int
        get() = sp.getInt("background_mode_v2", 1)
        set(v) = sp.edit().putInt("background_mode_v2", v).apply()

    /** 长按倍速. */
    var boostSpeed: Float
        get() = sp.getFloat("boost_speed", 2f)
        set(v) = sp.edit().putFloat("boost_speed", v).apply()

    fun skipRule(series: String): SkipRule = SkipRule.parse(sp.getString("skip:$series", null))
    fun setSkipRule(series: String, rule: SkipRule) {
        if (series.isBlank()) return
        sp.edit().apply { if (rule == SkipRule()) remove("skip:$series") else putString("skip:$series", rule.encode()) }.apply()
    }

    companion object {
        val BACKGROUND_LABELS = listOf("关", "继续播放", "画中画")
    }
}

/**
 * Hook for 观看历史: [listener] is set by MainViewModel when an episode starts and saves the position to WatchStore.
 * Resume goes the other way through PlayerLauncher's startMs.
 */
object PlaybackProgress {
    fun interface Listener {
        fun onProgress(series: String, line: String, episode: String, episodeIndex: Int, positionMs: Long, durationMs: Long)
    }

    @Volatile var listener: Listener? = null
}
