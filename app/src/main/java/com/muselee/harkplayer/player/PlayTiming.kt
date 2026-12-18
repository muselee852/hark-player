package com.muselee.harkplayer.player

import com.muselee.harkplayer.log.AppLog

/**
 * Stage times of one open (tap on a show / episode → first picture), logged under "耗时", so a phone log shows
 * where the wait went (detail, 取流, range check, proxy first bytes, player). Marks outside an open are ignored.
 */
object PlayTiming {
    @Volatile private var t0 = 0L
    @Volatile private var last = 0L

    fun start(what: String) {
        t0 = System.currentTimeMillis(); last = t0
        AppLog.i("耗时", "开始打开 $what")
    }

    fun mark(stage: String) {
        val start = t0
        if (start == 0L) return
        val now = System.currentTimeMillis()
        AppLog.i("耗时", "$stage：本步 ${now - last} ms，累计 ${now - start} ms")
        last = now
    }

    /** First picture (or the open failed): the open is over. */
    fun end(stage: String) {
        if (t0 == 0L) return
        mark(stage)
        t0 = 0L
    }
}
