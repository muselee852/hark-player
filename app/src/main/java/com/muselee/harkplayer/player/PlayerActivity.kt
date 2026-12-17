package com.muselee.harkplayer.player

import android.annotation.SuppressLint
import androidx.annotation.OptIn
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import com.muselee.harkplayer.ui.theme.Cinema
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.Tracks
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.muselee.harkplayer.log.AppLog
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.muselee.harkplayer.data.Http
import com.muselee.harkplayer.ui.theme.AppTheme

@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    private var player: ExoPlayer? = null
    private var live = false
    private var infoText by mutableStateOf("")
    private var title by mutableStateOf("")
    private var episodeTitle by mutableStateOf("")
    private var error by mutableStateOf<String?>(null)
    private var resizeMode by mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT)
    private var videoDecoder = ""
    private var audioDecoder = ""
    private var videoFormat: Format? = null
    private var audioFormat: Format? = null
    private var droppedFrames = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        val exo = buildPlayer()
        player = exo
        loadFromIntent(exo)

        setContent {
            AppTheme(dark = true) {
                PlayerScreen(exo)
            }
        }
    }

    private fun buildPlayer(): ExoPlayer {
        // Hardware decoders first (MediaCodec), FFmpeg software decoder as fallback for formats the phone lacks
        // (DTS, TrueHD, AC3/EAC3 on many phones, etc.).
        val renderers = DefaultRenderersFactory(this)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)

        // Bigger buffers so high-bitrate 4K (60-100 Mbps) streams don't stall.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(20_000, 60_000, 2_000, 4_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        // Request headers a source needs (plugin streams: Referer / User-Agent / Cookie ...).
        val headers = intent.getStringArrayExtra(PlayerLauncher.EXTRA_HEADERS).orEmpty()
            .associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() }.toMutableMap()
        intent.getStringExtra(PlayerLauncher.EXTRA_REFERER)?.takeIf { it.isNotBlank() }?.let { headers.putIfAbsent("Referer", it) }
        val ua = headers.keys.firstOrNull { it.equals("User-Agent", true) }?.let { headers.remove(it) }
        val http = OkHttpDataSource.Factory(Http.client).setUserAgent(ua ?: Http.USER_AGENT).setDefaultRequestProperties(headers)
        val dataSource = DefaultDataSource.Factory(this, http)

        return ExoPlayer.Builder(this, renderers)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                setAudioAttributes(
                    androidx.media3.common.AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                    true,
                )
                addListener(playerListener)
                addAnalyticsListener(analytics)
            }
    }

    private fun loadFromIntent(exo: ExoPlayer) {
        val urls = intent.getStringArrayExtra(PlayerLauncher.EXTRA_URLS)?.toList()
        val items: List<MediaItem>
        val start: Int
        if (urls.isNullOrEmpty()) {
            val uri: Uri = intent.data ?: run { finish(); return }
            title = uri.lastPathSegment ?: "视频"
            items = listOf(mediaItem(uri.toString(), title))
            start = 0
        } else {
            val titles = intent.getStringArrayExtra(PlayerLauncher.EXTRA_TITLES)?.toList().orEmpty()
            live = intent.getBooleanExtra(PlayerLauncher.EXTRA_LIVE, false)
            items = urls.mapIndexed { i, u -> mediaItem(u, titles.getOrNull(i) ?: "第${i + 1}集") }
            start = intent.getIntExtra(PlayerLauncher.EXTRA_INDEX, 0).coerceIn(0, items.lastIndex)
            title = intent.getStringExtra(PlayerLauncher.EXTRA_NAME) ?: ""
        }
        exo.setMediaItems(items, start, C.TIME_UNSET)
        exo.prepare()
        exo.playWhenReady = true
    }

    private fun mediaItem(url: String, name: String): MediaItem {
        val builder = MediaItem.Builder().setUri(url)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(name).build())
        MediaTypes.guess(url)?.let { builder.setMimeType(it) }
        return builder.build()
    }

    private val playerListener = object : Player.Listener {
        override fun onPlayerError(e: PlaybackException) {
            AppLog.e("Exo", "播放错误 ${e.errorCodeName}", e)
            val exo = player ?: return
            // Live channels list several mirrors: on failure move to the next one.
            if (live && exo.hasNextMediaItem()) {
                exo.seekToNextMediaItem(); exo.prepare(); return
            }
            if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                exo.seekToDefaultPosition(); exo.prepare(); return
            }
            // Anything ExoPlayer cannot play goes to mpv automatically, at the same position.
            if (!live) { autoSwitch("ExoPlayer 播放失败 ${e.errorCodeName}"); return }
            error = "播放失败：${e.errorCodeName}\n${e.cause?.message ?: e.message ?: ""}"
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (!live) MpvRouting.reasonFor(tracks)?.let(::autoSwitch)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            error = null
            droppedFrames = 0
            episodeTitle = mediaItem?.mediaMetadata?.title?.toString().orEmpty()
        }
    }

    private val analytics = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long,
        ) { videoDecoder = decoderName; refreshInfo(); AppLog.i("Exo", "视频解码器 $decoderName") }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long,
        ) { audioDecoder = decoderName; refreshInfo() }

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?,
        ) { videoFormat = format; refreshInfo() }

        override fun onAudioInputFormatChanged(
            eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?,
        ) { audioFormat = format; refreshInfo() }

        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            this@PlayerActivity.droppedFrames += droppedFrames; refreshInfo()
        }
    }

    private fun refreshInfo() {
        val v = videoFormat
        val a = audioFormat
        infoText = buildString {
            if (v != null) {
                append("视频 ${v.width}x${v.height}")
                if (v.frameRate > 0) append(" @ ${"%.2f".format(v.frameRate)}fps")
                if (v.bitrate > 0) append("  %.1f Mbps".format(v.bitrate / 1_000_000.0))
                append("\n编码 ${v.sampleMimeType ?: v.codecs ?: "?"}")
            }
            if (videoDecoder.isNotEmpty()) append("\n视频解码器 $videoDecoder ${if (isSoftware(videoDecoder)) "(软解)" else "(硬解)"}")
            if (a != null) append("\n音频 ${a.sampleMimeType ?: "?"} ${a.channelCount}声道 ${a.sampleRate}Hz")
            if (audioDecoder.isNotEmpty()) append("\n音频解码器 $audioDecoder")
            append("\n丢帧 $droppedFrames")
        }
    }

    private fun isSoftware(name: String) = name.lowercase().let {
        it.startsWith("omx.google.") || it.startsWith("c2.android.") || it.contains("ffmpeg")
    }

    @Composable
    private fun PlayerScreen(exo: ExoPlayer) {
        var controlsVisible by remember { mutableStateOf(true) }
        var showInfo by remember { mutableStateOf(false) }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exo
                        keepScreenOn = true
                        setShowNextButton(!live)
                        setShowPreviousButton(!live)
                        setShowSubtitleButton(true)
                        setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
                            controlsVisible = v == android.view.View.VISIBLE
                        })
                    }
                },
                update = { it.resizeMode = resizeMode },
            )
            if (controlsVisible) {
                Row(
                    Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Cinema.Background.copy(alpha = 0.85f), Color.Transparent)))
                        .safeDrawingPadding().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(onClick = { finish() }) { Text("返回", color = Color.White) }
                    Text(
                        text = listOf(title, episodeTitle)
                            .filter { it.isNotBlank() }.distinct().joinToString(" · "),
                        color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f), maxLines = 1,
                    )
                    TextButton(onClick = { resizeMode = nextResize(resizeMode) }) {
                        Text(resizeLabel(resizeMode), color = Color.White)
                    }
                    TextButton(onClick = { showInfo = !showInfo }) { Text("信息", color = Color.White) }
                    TextButton(onClick = { switchToMpv() }) { Text("换mpv", color = Color.White) }
                }
            }
            if (showInfo) {
                Text(
                    infoText.ifBlank { "加载中…" },
                    color = Color(0xFF9CFF9C), fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(top = 56.dp, end = 12.dp)
                        .background(Color(0x99000000)).padding(8.dp),
                )
            }
            error?.let {
                Column(Modifier.align(Alignment.Center).clip(RoundedCornerShape(16.dp)).background(Cinema.Card.copy(alpha = 0.95f)).padding(16.dp)) {
                    Text(it, color = Color.White)
                    TextButton(onClick = { error = null; exo.prepare(); exo.play() }) { Text("重试") }
                }
            }
        }
    }

    private var switched = false

    private fun autoSwitch(reason: String) {
        if (switched) return
        AppLog.i("Play", "自动切换到 mpv：$reason")
        switchToMpv()
    }

    /** Re-open the same playlist and position in the mpv core. */
    private fun switchToMpv() {
        val exo = player ?: return
        switched = true
        val urls = (0 until exo.mediaItemCount).map { exo.getMediaItemAt(it).localConfiguration?.uri.toString() }
        val titles = (0 until exo.mediaItemCount).map { exo.getMediaItemAt(it).mediaMetadata.title?.toString().orEmpty() }
        PlayerLauncher.playlist(
            this, title, titles, urls, exo.currentMediaItemIndex, mpv = true,
            referer = intent.getStringExtra(PlayerLauncher.EXTRA_REFERER),
            tempIds = intent.getStringArrayExtra(PlayerLauncher.EXTRA_TEMP_IDS)?.toList().orEmpty(),
            headers = intent.getStringArrayExtra(PlayerLauncher.EXTRA_HEADERS).orEmpty()
                .associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() },
            startMs = exo.currentPosition,
        )
        finish()
    }

    private fun nextResize(mode: Int) = when (mode) {
        AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
    }

    private fun resizeLabel(mode: Int) = when (mode) {
        AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "裁剪"
        AspectRatioFrameLayout.RESIZE_MODE_FILL -> "拉伸"
        else -> "适应"
    }

    @SuppressLint("WrongConstant")
    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onStart() { super.onStart(); player?.playWhenReady = true }
    override fun onStop() { super.onStop(); player?.pause() }

    override fun onDestroy() {
        // After a handover the temp cloud files belong to the mpv player, which cleans them up itself.
        if (!switched) cleanupTemp(intent)
        player?.release()
        player = null
        super.onDestroy()
    }
}
