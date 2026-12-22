package com.muselee.harkplayer.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.muselee.harkplayer.log.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The log said nothing while ExoPlayer was stuck (user 12-20: 第15集 74 s without a picture, no line at all; Quark
 * spinning every 1-2 min left no trace). This writes: the first loads of each video, every load error (ExoPlayer
 * retries them silently), each spin with its length and how much was buffered, and a note when 15 s pass with no picture.
 * Only the host is written, never the full address (it carries tokens).
 */
@androidx.annotation.OptIn(UnstableApi::class)
class ExoWatch(private val scope: CoroutineScope) {
    private var title = ""
    private var loads = 0
    private var errors = 0
    private var lastLoad = "无"
    private var shown = false
    private var spinStart = 0L
    private var spinAt = 0L
    private var spinAhead = 0L
    private var spins = 0
    private var noPicture: Job? = null

    fun newItem(name: String, player: () -> Player?) {
        title = name; loads = 0; errors = 0; lastLoad = "无"; shown = false; spinStart = 0; spins = 0
        noPicture?.cancel()
        noPicture = scope.launch {
            for (sec in listOf(15, 30, 60)) {
                delay((if (sec == 15) 15 else sec / 2) * 1000L)
                if (shown) return@launch
                val p = player() ?: return@launch
                AppLog.w("Exo", "$title：$sec 秒还没出画面，状态 ${stateName(p.playbackState)}，" +
                    "已缓冲 ${(p.bufferedPosition - p.currentPosition).coerceAtLeast(0) / 1000} 秒，正在加载=${p.isLoading}，" +
                    "已完成加载 $loads 次、出错 $errors 次，最近一次：$lastLoad；" +
                    // Ready with plenty buffered yet no picture (12-22 第六集, 49 s): paused, held back, or no picture size?
                    "要播=${p.playWhenReady}，在播=${p.isPlaying}，暂停原因=${p.playbackSuppressionReason}，" +
                    "位置 ${p.currentPosition / 1000} 秒，画面 ${p.videoSize.width}x${p.videoSize.height}")
            }
        }
    }

    fun firstFrame() { shown = true; noPicture?.cancel() }

    fun state(state: Int, p: Player) {
        val now = System.currentTimeMillis()
        if (state == Player.STATE_BUFFERING && shown && spinStart == 0L) {
            spinStart = now; spinAt = p.currentPosition; spinAhead = (p.bufferedPosition - p.currentPosition).coerceAtLeast(0)
        } else if (state != Player.STATE_BUFFERING && spinStart != 0L) {
            spins++
            AppLog.w("Exo", "$title：第 $spins 次转圈 ${"%.1f".format((now - spinStart) / 1000.0)} 秒，" +
                "位置 ${formatTime(spinAt)}，开始时前方缓冲 ${spinAhead / 1000} 秒，最近一次加载：$lastLoad")
            spinStart = 0
        }
    }

    fun loaded(uri: Uri, type: Int, bytes: Long, ms: Long) {
        loads++
        lastLoad = "${typeName(type)} ${uri.host} ${bytes / 1024}KB ${ms}ms"
        if (loads <= 3) AppLog.i("Exo", "$title：加载 $lastLoad")
        else if (ms > 3000) AppLog.w("Exo", "$title：慢加载 $lastLoad")
    }

    fun loadError(uri: Uri, type: Int, e: java.io.IOException) {
        errors++
        if (errors <= 10) AppLog.w("Exo", "$title：加载出错（会重试）${typeName(type)} ${uri.host}：${e.javaClass.simpleName} ${e.message ?: ""}".trim())
    }

    private fun typeName(t: Int) = when (t) {
        C.DATA_TYPE_MANIFEST -> "清单"
        C.DATA_TYPE_MEDIA -> "视频片段"
        C.DATA_TYPE_MEDIA_INITIALIZATION -> "片头信息"
        else -> "数据"
    }

    private fun stateName(s: Int) = when (s) {
        Player.STATE_IDLE -> "空闲"; Player.STATE_BUFFERING -> "加载中"; Player.STATE_READY -> "就绪"; else -> "结束"
    }
}
