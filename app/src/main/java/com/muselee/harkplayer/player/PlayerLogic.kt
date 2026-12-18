package com.muselee.harkplayer.player

import kotlin.math.abs
import kotlin.math.roundToInt

/** Pure player rules shared by both cores (ExoPlayer / mpv). No Android types, so they are unit-tested. */

/** Per-series intro/outro lengths in ms (0 = off). Set like FongMi: tap 片头/片尾 at the right moment. */
data class SkipRule(val introMs: Long = 0, val outroMs: Long = 0) {
    fun markIntro(positionMs: Long) = copy(introMs = positionMs.coerceAtLeast(0) / 1000 * 1000)
    fun markOutro(positionMs: Long, durationMs: Long) =
        if (durationMs <= 0) this else copy(outroMs = (durationMs - positionMs).coerceAtLeast(0) / 1000 * 1000)
    fun encode() = "$introMs,$outroMs"

    companion object {
        fun parse(text: String?): SkipRule {
            val parts = text?.split(',')?.mapNotNull { it.trim().toLongOrNull() } ?: return SkipRule()
            return if (parts.size == 2) SkipRule(parts[0], parts[1]) else SkipRule()
        }
    }
}

object SkipLogic {
    /** Where to jump when an episode starts inside the intro; null when there is nothing to skip. */
    fun introTarget(positionMs: Long, introMs: Long): Long? =
        if (introMs > 0 && positionMs < introMs - 1000) introMs else null

    /** True once playback enters the outro of a video with a known length. */
    fun atOutro(positionMs: Long, durationMs: Long, outroMs: Long): Boolean =
        outroMs > 0 && durationMs > outroMs && positionMs >= durationMs - outroMs
}

/** 定时关闭: a clock deadline, or stop when the current episode ends. */
data class SleepTimer(val deadlineMs: Long? = null, val stopsAtEpisodeEnd: Boolean = false, val label: String = "") {
    val active get() = deadlineMs != null || stopsAtEpisodeEnd
    fun expired(nowMs: Long) = deadlineMs != null && nowMs >= deadlineMs
    fun remainingMs(nowMs: Long) = deadlineMs?.let { (it - nowMs).coerceAtLeast(0) } ?: 0L

    companion object {
        val OFF = SleepTimer()
        fun minutes(min: Int, nowMs: Long) = SleepTimer(deadlineMs = nowMs + min * 60_000L, label = "${min}分钟")
        fun endOfEpisode() = SleepTimer(stopsAtEpisodeEnd = true, label = "播完本集")
    }
}

enum class GestureKind { PENDING, NONE, SEEK, BRIGHTNESS, VOLUME }

object GestureMath {
    /** A full-width horizontal swipe moves this far (FongMi uses a fixed ms-per-pixel; this keeps it screen-independent). */
    const val FULL_WIDTH_SEEK_MS = 100_000L

    /** Decides what a drag does once it moved past the touch slop: mostly horizontal = seek, vertical = brightness (left half) / volume (right half). */
    fun classify(dx: Float, dy: Float, startX: Float, width: Float, slopPx: Float): GestureKind {
        if (dx * dx + dy * dy < slopPx * slopPx) return GestureKind.PENDING
        if (abs(dx) >= abs(dy)) return GestureKind.SEEK
        return if (startX < width / 2) GestureKind.BRIGHTNESS else GestureKind.VOLUME
    }

    fun seekTarget(startMs: Long, dxPx: Float, widthPx: Float, durationMs: Long): Long {
        if (widthPx <= 0) return startMs
        val target = startMs + (dxPx / widthPx * FULL_WIDTH_SEEK_MS).toLong()
        return if (durationMs > 0) target.coerceIn(0, durationMs) else target.coerceAtLeast(0)
    }

    /** Brightness / volume 0..1: dragging up half the view height adds 100% (same feel as FongMi). */
    fun level(start: Float, dyUpPx: Float, heightPx: Float): Float =
        if (heightPx <= 0) start else (start + dyUpPx * 2f / heightPx).coerceIn(0f, 1f)

    fun volumeIndex(level: Float, max: Int) = (level * max).roundToInt().coerceIn(0, max)
}

/** 画面比例. [ratio] = forced shape of the picture box; [engine] = how the core fills that box. */
enum class AspectMode(val label: String, val ratio: Float?, val engine: Fill) {
    // 原始 = the source's own aspect ratio, scaled to fit the screen; it is the default (user 12-18).
    FIT("原始", null, Fill.FIT),
    FILL("填充", null, Fill.CROP),
    R16_9("16:9", 16f / 9f, Fill.STRETCH),
    R4_3("4:3", 4f / 3f, Fill.STRETCH),
    STRETCH("拉伸", null, Fill.STRETCH);

    enum class Fill { FIT, CROP, STRETCH }

    fun next() = entries[(ordinal + 1) % entries.size]
}

val PLAYER_SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f)

fun formatTime(ms: Long): String {
    val t = (ms / 1000).coerceAtLeast(0)
    return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t % 3600 / 60, t % 60) else "%02d:%02d".format(t / 60, t % 60)
}
