package com.muselee.harkplayer.player

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.muselee.harkplayer.data.Http
import com.muselee.harkplayer.log.AppLog
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap

/** ExoPlayer core. Controls, gestures and episodes come from [BasePlayerActivity]. */
@OptIn(UnstableApi::class)
class PlayerActivity : BasePlayerActivity() {

    private var player by mutableStateOf<ExoPlayer?>(null)
    private var live = false
    private var titles: List<String> = emptyList()
    private var videoDecoder = ""
    private var audioDecoder = ""
    private var videoFormat: Format? = null
    private var audioFormat: Format? = null
    private var droppedFrames = 0
    /** Whole-file length per media URL, read from its HTTP responses (for the size in [mediaInfo]). */
    private val sizes = ConcurrentHashMap<String, Long>()
    /** Already handed to mpv (temp files then belong to mpv), or one auto-switch tried for this video. */
    private var switched = false

    private val forceExo get() = intent.getBooleanExtra(PlayerLauncher.EXTRA_FORCE_EXO, false)

    override val engineName = "ExoPlayer"
    override val isLive get() = live
    override val internalTitles get() = titles
    override val internalIndex get() = player?.currentMediaItemIndex ?: 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isFinishing) return // a waiting page that was already replaced (see BasePlayerActivity.onCreate)
        val exo = buildPlayer()
        player = exo
        // Opened from a show: draw the page now; the stream comes in through onNewIntent (reload).
        if (pendingMode) { videoTitle = intent.getStringExtra(PlayerLauncher.EXTRA_NAME).orEmpty(); startChrome(); return }
        if (!loadFromIntent(exo)) { finish(); return }
        startChrome()
    }

    private fun buildPlayer(): ExoPlayer {
        // Hardware decoders first (MediaCodec), FFmpeg software decoder as fallback for formats the phone lacks
        // (DTS, TrueHD, AC3/EAC3 on many phones, etc.).
        val renderers = DvBaseLayer.RenderersFactory(this) // Dolby Vision 7 → hardware HEVC base layer
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)

        // Bigger buffers so high-bitrate 4K (60-100 Mbps) streams don't stall.
        val loadControl = DefaultLoadControl.Builder()
            // After a stall, wait for 15 s of video (was 4 s): on a link barely faster than the film's bitrate this is
            // one pause and then a smooth stretch, not "play a few seconds, stall" over and over.
            // Start after 4 s (was 2 s): with 2 s the picture came and then spun at 00:02 (19× in one log, 12-22).
            .setBufferDurationsMs(20_000, 60_000, 4_000, 15_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        // Request headers a source needs (plugin streams: Referer / User-Agent / Cookie ...). They are fixed per player,
        // so a new episode with other headers rebuilds the player (see reload).
        val headers = intent.getStringArrayExtra(PlayerLauncher.EXTRA_HEADERS).orEmpty()
            .associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() }.toMutableMap()
        intent.getStringExtra(PlayerLauncher.EXTRA_REFERER)?.takeIf { it.isNotBlank() }?.let { headers.putIfAbsent("Referer", it) }
        val ua = headers.keys.firstOrNull { it.equals("User-Agent", true) }?.let { headers.remove(it) }
        // Same client (shared pool); the interceptor only reads response headers to learn the file size.
        val client = Http.client.newBuilder().addInterceptor { chain ->
            val req = chain.request()
            val resp = chain.proceed(req)
            val type = resp.header("Content-Type").orEmpty().lowercase()
            // HLS / DASH / text playlists: their length is not the video size.
            if (!live && MediaTypes.guess(req.url.toString()) == null &&
                !type.contains("mpegurl") && !type.contains("dash") && !type.startsWith("text/")) {
                MediaInfoText.totalLength(resp.code, resp.header("Content-Range"), resp.body.contentLength())?.let { total ->
                    if (sizes.put(req.url.toString(), total) != total) runOnUiThread { updateMediaInfo() }
                }
            }
            resp
        }.build()
        val http = OkHttpDataSource.Factory(client).setUserAgent(ua ?: Http.USER_AGENT).setDefaultRequestProperties(headers)
        val dataSource = DefaultDataSource.Factory(this, http)

        return ExoPlayer.Builder(this, renderers)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource).setLoadErrorHandlingPolicy(NoRetryOnRefusal()))
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
                setAudioAttributes(
                    androidx.media3.common.AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                    true,
                )
                addListener(playerListener)
                addAnalyticsListener(analytics)
                setPlaybackSpeed(speed)
                pauseAtEndOfMediaItems = sleep.stopsAtEpisodeEnd
            }
    }

    /** False when the intent has nothing to play. */
    private fun loadFromIntent(exo: ExoPlayer): Boolean {
        val urls = intent.getStringArrayExtra(PlayerLauncher.EXTRA_URLS)?.toList()
        val items: List<MediaItem>
        val start: Int
        if (urls.isNullOrEmpty()) {
            val uri: Uri = intent.data ?: return false
            live = false
            videoTitle = uri.lastPathSegment ?: "视频"
            titles = listOf(videoTitle)
            start = 0
        } else {
            val given = intent.getStringArrayExtra(PlayerLauncher.EXTRA_TITLES)?.toList().orEmpty()
            live = intent.getBooleanExtra(PlayerLauncher.EXTRA_LIVE, false)
            titles = urls.indices.map { given.getOrNull(it)?.takeIf(String::isNotBlank) ?: "第${it + 1}集" }
            start = intent.getIntExtra(PlayerLauncher.EXTRA_INDEX, 0).coerceIn(0, urls.lastIndex)
            videoTitle = intent.getStringExtra(PlayerLauncher.EXTRA_NAME).orEmpty()
        }
        items = (urls ?: listOf(intent.data.toString())).mapIndexed { i, u -> mediaItem(u, titles[i]) }
        episodeTitle = titles.getOrNull(start).orEmpty()
        // Handover from mpv / resume: start at the given position.
        val startMs = intent.getLongExtra(PlayerLauncher.EXTRA_START_MS, 0)
        exo.setMediaItems(items, start, if (startMs > 0 && !live) startMs else C.TIME_UNSET)
        exo.prepare()
        exo.playWhenReady = true
        return true
    }

    private fun mediaItem(url: String, name: String): MediaItem {
        val builder = MediaItem.Builder().setUri(url)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(name).build())
        MediaTypes.guess(url)?.let { builder.setMimeType(it) }
        return builder.build()
    }

    override fun reload(old: Intent) {
        cleanupReplaced(old, intent)
        switched = false
        player?.release()
        videoFormat = null; audioFormat = null; videoDecoder = ""; audioDecoder = ""; droppedFrames = 0
        sizes.clear(); mediaInfo = ""
        positionMs = 0; durationMs = 0
        val exo = buildPlayer()
        player = exo
        if (!loadFromIntent(exo)) finish()
    }

    /** Writes to the log what the screen shows but the log did not: loads, load errors, spinning, no picture (user 12-20). */
    private val watch by lazy { ExoWatch(lifecycleScope) }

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
            // Anything ExoPlayer cannot play goes to mpv automatically, at the same position (unless the user chose Exo).
            if (!live && !forceExo && !switched) { autoSwitch("ExoPlayer 播放失败 ${e.errorCodeName}"); return }
            showError("${e.errorCodeName}  ${e.cause?.message ?: e.message ?: ""}".trim())
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (!live && !forceExo) MpvRouting.reasonFor(tracks)?.let(::autoSwitch)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            watch.newItem(mediaItem?.mediaMetadata?.title?.toString().orEmpty()) { player }
            droppedFrames = 0
            episodeTitle = mediaItem?.mediaMetadata?.title?.toString().orEmpty()
            updateMediaInfo()
            onEpisodeStarted()
        }

        override fun onRenderedFirstFrame() { PlayTiming.end("ExoPlayer 出首帧"); watch.firstFrame() }

        override fun onPlaybackStateChanged(state: Int) {
            player?.let { watch.state(state, it) }
            // End of the last item (or of a single episode): next episode from the series, or stop for the sleep timer.
            // Not when paused at an item end by 播完本集 (playWhenReady is already false then).
            if (state == Player.STATE_ENDED && !live && player?.playWhenReady == true) onEpisodeFinished()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // pauseAtEndOfMediaItems (set by 播完本集) paused at the end of an item.
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) onEpisodeFinished()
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

        override fun onLoadCompleted(
            eventTime: AnalyticsListener.EventTime, loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
            mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData,
        ) = watch.loaded(loadEventInfo.uri, mediaLoadData.dataType, loadEventInfo.bytesLoaded, loadEventInfo.loadDurationMs)

        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime, loadEventInfo: androidx.media3.exoplayer.source.LoadEventInfo,
            mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData, error: java.io.IOException, wasCanceled: Boolean,
        ) = watch.loadError(loadEventInfo.uri, mediaLoadData.dataType, error)

        override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
            this@PlayerActivity.droppedFrames += droppedFrames; refreshInfo()
        }
    }

    override fun refreshInfo() {
        val v = videoFormat
        val a = audioFormat
        info = buildString {
            append("内核 ExoPlayer")
            if (v != null) {
                append("\n视频 ${v.width}x${v.height}")
                if (v.frameRate > 0) append(" @ ${"%.2f".format(v.frameRate)}fps")
                if (v.bitrate > 0) append("  %.1f Mbps".format(v.bitrate / 1_000_000.0))
                append("\n编码 ${v.sampleMimeType ?: v.codecs ?: "?"}")
            }
            if (videoDecoder.isNotEmpty()) append("\n视频解码器 $videoDecoder ${if (isSoftware(videoDecoder)) "(软解)" else "(硬解)"}")
            if (a != null) append("\n音频 ${a.sampleMimeType ?: "?"} ${a.channelCount}声道 ${a.sampleRate}Hz")
            if (audioDecoder.isNotEmpty()) append("\n音频解码器 $audioDecoder")
            append("\n丢帧 $droppedFrames")
        }
        updateMediaInfo()
    }

    private fun updateMediaInfo() {
        val v = videoFormat
        val key = player?.currentMediaItem?.localConfiguration?.uri?.toString()?.toHttpUrlOrNull()?.toString()
        val hdr = v != null && (v.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION ||
            v.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 || v.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG)
        mediaInfo = MediaInfoText.format(v?.width ?: 0, v?.height ?: 0, (v?.frameRate ?: -1f).toDouble(),
            if (live) 0 else key?.let { sizes[it] } ?: 0, hdr)
        if (v != null) { val turned = v.rotationDegrees % 180 != 0; onVideoSize(if (turned) v.height else v.width, if (turned) v.width else v.height) }
    }

    private fun isSoftware(name: String) = name.lowercase().let {
        it.startsWith("omx.google.") || it.startsWith("c2.android.") || it.contains("ffmpeg")
    }

    // ---- BasePlayerActivity ----
    override fun poll() {
        val exo = player ?: return
        positionMs = exo.currentPosition.coerceAtLeast(0)
        durationMs = if (live || exo.isCurrentMediaItemLive || exo.duration == C.TIME_UNSET) 0 else exo.duration
        playing = exo.playWhenReady && exo.playbackState != Player.STATE_ENDED && exo.playbackState != Player.STATE_IDLE
        buffering = exo.playbackState == Player.STATE_BUFFERING
        aheadMs = (exo.bufferedPosition - exo.currentPosition).coerceAtLeast(0)
    }

    override fun playIndex(i: Int) {
        val exo = player ?: return
        if (i !in 0 until exo.mediaItemCount) return
        if (live) exo.seekToDefaultPosition(i) else exo.seekTo(i, 0)
        exo.prepare()
        exo.play()
    }

    override fun applyPlaying(play: Boolean) {
        val exo = player ?: return
        if (play && exo.playbackState == Player.STATE_IDLE) exo.prepare()
        exo.playWhenReady = play
        poll()
    }

    override fun seekTo(ms: Long) { player?.seekTo(ms) }

    override fun applySpeed(s: Float) { player?.setPlaybackSpeed(s) }

    override fun applyAspect(mode: AspectMode) {} // VideoSurface reads [aspect] directly.

    override fun onSleepChanged() { player?.pauseAtEndOfMediaItems = sleep.stopsAtEpisodeEnd }

    override fun retry() {
        val exo = player ?: return
        exo.prepare()
        exo.play()
    }

    override fun switchEngine() = switchToMpv()

    override fun cycleAudio() = cycleTrack(C.TRACK_TYPE_AUDIO, "音轨")

    override fun cycleSubtitle() = cycleTrack(C.TRACK_TYPE_TEXT, "字幕")

    /** Next track of [type]; subtitles also go through "off". */
    private fun cycleTrack(type: Int, label: String) {
        val exo = player ?: return
        val options = exo.currentTracks.groups.filter { it.type == type }
            .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g to it } }
        if (options.isEmpty()) { flash("没有可切换的$label"); return }
        val current = options.indexOfFirst { (g, i) -> g.isTrackSelected(i) }
        val next = current + 1
        val params = exo.trackSelectionParameters.buildUpon()
        if (type == C.TRACK_TYPE_TEXT && next == options.size) {
            params.clearOverridesOfType(type).setTrackTypeDisabled(type, true)
            flash("$label：关")
        } else {
            val (g, i) = options[next % options.size]
            params.setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i))
            val f = g.getTrackFormat(i)
            flash("$label：${f.label ?: f.language ?: "轨道${next % options.size + 1}"}")
        }
        exo.trackSelectionParameters = params.build()
    }

    @Composable
    override fun VideoSurface(modifier: Modifier) {
        val exo = player
        val mode = aspect
        AndroidView(
            modifier = modifier,
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    keepScreenOn = true
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            },
            update = { v ->
                if (v.player !== exo) v.player = exo
                v.resizeMode = when (mode.engine) {
                    AspectMode.Fill.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                    AspectMode.Fill.CROP -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    AspectMode.Fill.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                }
            },
        )
    }

    private fun autoSwitch(reason: String) {
        if (switched) return
        AppLog.i("Play", "自动切换到 mpv：$reason")
        switchToMpv()
    }

    /** Re-open the same playlist and position in the mpv core. */
    private fun switchToMpv() {
        val exo = player ?: return
        if (live) { flash("直播只用 ExoPlayer 播放"); return }
        switched = true
        val urls = (0 until exo.mediaItemCount).map { exo.getMediaItemAt(it).localConfiguration?.uri.toString() }
        PlayerLauncher.playlist(
            this, videoTitle, titles, urls, exo.currentMediaItemIndex, mpv = true,
            referer = intent.getStringExtra(PlayerLauncher.EXTRA_REFERER),
            tempIds = intent.getStringArrayExtra(PlayerLauncher.EXTRA_TEMP_IDS)?.toList().orEmpty(),
            headers = intent.getStringArrayExtra(PlayerLauncher.EXTRA_HEADERS).orEmpty()
                .associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() },
            startMs = exo.currentPosition,
            keepSession = sessionMode,
        )
        finishQuietly()
    }

    override fun onDestroy() {
        // After a handover the temp cloud files belong to the mpv player, which cleans them up itself.
        if (!switched) cleanupTemp(intent)
        player?.release()
        player = null
        super.onDestroy()
    }
}
