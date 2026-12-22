package com.muselee.harkplayer.player

/**
 * How many episodes after the playing one may get their address found now (小果影视 playback_session: depth by
 * buffer health). Only once it really plays: buffering → 0 new; the more is buffered ahead, the further it reaches;
 * past half the episode the bar is lower so the window is full before the end. [aheadMs] < 0 = unknown (mpv).
 */
object AheadWindow {
    fun depth(aheadMs: Long, positionMs: Long, durationMs: Long, buffering: Boolean): Int {
        if (buffering || positionMs < 3_000) return 0 // not playing well yet: the current episode gets everything
        if (aheadMs < 0) return if (positionMs >= 20_000) 1 else 0
        val pastHalf = durationMs > 0 && positionMs * 2 >= durationMs
        return when {
            aheadMs >= 20_000 || (pastHalf && aheadMs >= 12_000) -> 5
            aheadMs >= 15_000 || (pastHalf && aheadMs >= 8_000) -> 4
            aheadMs >= 12_000 || (pastHalf && aheadMs >= 5_000) -> 3
            aheadMs >= 8_000 -> 2
            else -> 1
        }
    }
}
