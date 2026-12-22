package com.muselee.harkplayer.player

import android.annotation.SuppressLint
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.muselee.harkplayer.ui.theme.AppTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

/**
 * Everything the two cores share: controls state, gestures' targets, 片头/片尾, 定时关闭, auto next episode,
 * 选集 / 线路 (from [PlaybackSession]), 画中画 and 后台播放. Subclasses only drive their core
 * ([PlayerActivity] = ExoPlayer, [MpvPlayerActivity] = mpv); their routing / proxy / cache logic is untouched.
 */
abstract class BasePlayerActivity : ComponentActivity() {

    /** What 选集 / 线路 show. Live: [lines] are the channel's mirrors. Plain playlist: only [episodes]. */
    data class Nav(val lines: List<String> = emptyList(), val line: Int = 0, val episodes: List<String> = emptyList(), val episode: Int = 0)

    data class Indicator(val text: String, val progress: Float? = null)

    // ---- state the controls draw ----
    var videoTitle by mutableStateOf("")
    var episodeTitle by mutableStateOf("")
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var playing by mutableStateOf(false)
    var buffering by mutableStateOf(false)
    var speed by mutableFloatStateOf(1f)
    var error by mutableStateOf<String?>(null)
    var errorDetail by mutableStateOf("")
    var info by mutableStateOf("")
    /** "4K 50帧 26GB" under the title; empty = unknown (line hidden). */
    var mediaInfo by mutableStateOf("")
    var aspect by mutableStateOf(AspectMode.FIT)
    /** The picture is taller than wide (short dramas). */
    var verticalVideo by mutableStateOf(false)
    /** Picture width / height once known (0 = unknown): the portrait page sizes the video box to it. */
    var videoRatio by mutableStateOf(0f)
    /** Fullscreen while staying in portrait: how a vertical video fills the screen. */
    var portraitFull by mutableStateOf(false)
    /** Full screen only (opened from a folder): no page with details under the video; leaving full screen closes. */
    var fullOnly = false; private set
    var switching by mutableStateOf<String?>(null)
    var pip by mutableStateOf(false)
    var locked by mutableStateOf(false)
    var indicator by mutableStateOf<Indicator?>(null)
    var sleep by mutableStateOf(SleepTimer.OFF)
    var skip by mutableStateOf(SkipRule())
    /** Floating 跳过片头 / 跳过片尾 chip, shown for 2 s. */
    var skipPrompt by mutableStateOf<SkipPrompt?>(null)
    var backgroundMode by mutableIntStateOf(0)
    var boostSpeed by mutableFloatStateOf(2f)
    var boosting by mutableStateOf(false)
    var nav by mutableStateOf(Nav())
    /** Opened from a show whose stream is still being found: the video area shows its cover and a spinner. */
    var waiting by mutableStateOf(false)

    lateinit var prefs: PlayerPrefs
    private var introChecked = false
    private var outroDone = false
    private var pausedByStop = false
    private var lastProgressAt = 0L
    /** The next episode was asked to get ready (once per episode). */
    private var nextPrefetched = false
    /** How far ahead the player has buffered (ms); -1 = this core does not say. */
    protected var aheadMs = -1L
    /** Episodes after this one whose address was asked for (window grows with buffer health, see [AheadWindow]). */
    private var aheadAsked = 0
    private var indicatorJob: Job? = null
    private var promptJob: Job? = null
    private var switchJob: Job? = null
    private var speedBeforeBoost = 1f
    /** This page replaced a player page that was in landscape (fullscreen): stay in landscape. */
    private var replacedLandscape = false

    // ---- what each core provides ----
    abstract val engineName: String
    abstract val isLive: Boolean
    /** Items the core holds itself (a full episode list, or live mirrors). */
    abstract val internalTitles: List<String>
    abstract val internalIndex: Int
    abstract fun playIndex(i: Int)
    abstract fun applyPlaying(play: Boolean)
    abstract fun seekTo(ms: Long)
    abstract fun applySpeed(s: Float)
    abstract fun applyAspect(mode: AspectMode)
    abstract fun retry()
    /** Hand the same video and position to the other core. */
    abstract fun switchEngine()
    abstract fun cycleAudio()
    abstract fun cycleSubtitle()
    abstract fun refreshInfo()
    /** Called every tick; ExoPlayer copies its position here, mpv pushes it from observers. */
    open fun poll() {}
    open fun onSleepChanged() {}
    @Composable abstract fun VideoSurface(modifier: Modifier)

    val pendingMode get() = intent?.getBooleanExtra(PlayerLauncher.EXTRA_PENDING, false) == true
    val sessionMode get() = intent?.getBooleanExtra(PlayerLauncher.EXTRA_SESSION, false) == true
    /** Series / playlists open in portrait with episodes under the video; single videos open fullscreen. */
    val portraitCapable get() = sessionMode || (!isLive && internalTitles.size > 1)
    private val seriesKey get() = if (sessionMode) PlaybackSession.vodName.ifBlank { videoTitle } else videoTitle

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()
        prefs = PlayerPrefs(this)
        addOnPictureInPictureModeChangedListener(pipListener)
        backgroundMode = prefs.backgroundMode
        boostSpeed = prefs.boostSpeed
        // The waiting page was already replaced by an mpv page before the system ever showed it: close silently.
        if (pendingMode && PlayerLauncher.replacedBeforeShown(intent)) { finishQuietly(); return }
        // One player at a time: a new one (other core / other episode) replaces the old, with no close animation
        // (the new page looks the same, so the switch is invisible).
        fullOnly = intent?.getBooleanExtra(PlayerLauncher.EXTRA_FULL, false) == true
        current?.get()?.takeIf { it !== this && !it.isFinishing }?.let { old ->
            if (old.fullOnly) fullOnly = true
            replacedLandscape = old.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            old.finishQuietly()
        }
        current = WeakReference(this)
    }

    /** Subclass calls this once its core is ready. */
    protected fun startChrome() {
        requestedOrientation = if (portraitCapable && !replacedLandscape) ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
        else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (fullOnly && !replacedLandscape) portraitFull = true // black full screen until the picture says which way
        onEpisodeStarted()
        // Under-video page follows the phone (light by day, dark by night); the video area stays black.
        setContent { AppTheme(dark = isSystemInDarkTheme()) { PlayerScreen(this) } }
        if (pendingMode) startWaiting()
        lifecycleScope.launch {
            while (isActive) { poll(); tick(); delay(500) }
        }
    }

    /** New episode (or new intent): reset per-episode state. */
    protected fun onEpisodeStarted() {
        introChecked = false
        outroDone = false
        nextPrefetched = false; aheadAsked = 0
        skipPrompt = null
        error = null
        switching = null
        switchJob?.cancel()
        if (sessionMode && internalTitles.size > 1) PlaybackSession.moved(internalIndex)
        skip = prefs.skipRule(seriesKey)
        nav = buildNav()
    }

    private fun buildNav(): Nav = when {
        sessionMode && PlaybackSession.lines.isNotEmpty() -> {
            val l = PlaybackSession.line
            Nav(PlaybackSession.lines.map { it.name }, l, PlaybackSession.lines.getOrNull(l)?.episodes.orEmpty(), PlaybackSession.episode)
        }
        isLive -> Nav(lines = internalTitles, line = internalIndex)
        internalTitles.size > 1 -> Nav(episodes = internalTitles, episode = internalIndex)
        else -> Nav()
    }

    private fun tick() {
        val pos = positionMs
        val dur = durationMs
        if (playing) {
            // The intro question is asked once, at the first playing tick with a known length (resume past it = no chip).
            val p = SkipLogic.prompt(pos, dur, skip, introChecked, outroDone, hasNext())
            if (dur > 0) introChecked = true
            if (p == SkipPrompt.OUTRO) outroDone = true
            if (p != null) showSkipPrompt(p)
        }
        // Once it really plays, find the next episodes' addresses (no bytes), more of them the healthier the buffer.
        if (playing && sessionMode && hasNext() && !(internalTitles.size == nav.episodes.size && internalTitles.size > 1)) {
            val d = AheadWindow.depth(aheadMs, pos, dur, buffering)
            if (d > aheadAsked) { aheadAsked = d; PlaybackSession.ahead(nav.line, nav.episode, d) }
        }
        // ~2 minutes before the hand-over, fetch the next episode's stream so 自动下一集 starts at once.
        // Not for a list the player already holds in full (it switches by itself).
        if (playing && !nextPrefetched && sessionMode && hasNext() && SkipLogic.nearHandover(pos, dur, skip.outroMs)) {
            nextPrefetched = true
            if (!(internalTitles.size == nav.episodes.size && internalTitles.size > 1)) PlaybackSession.prefetch(nav.line, nav.episode + 1)
        }
        if (sleep.expired(System.currentTimeMillis())) {
            sleep = SleepTimer.OFF; onSleepChanged()
            applyPlaying(false)
            flash("定时关闭：已暂停")
        }
        val now = System.currentTimeMillis()
        if (playing && dur > 0 && now - lastProgressAt > 5000) {
            lastProgressAt = now
            PlaybackProgress.listener?.onProgress(seriesKey, nav.lines.getOrNull(nav.line).orEmpty(),
                nav.episodes.getOrNull(nav.episode) ?: episodeTitle, nav.episode, pos, dur)
        }
    }

    /** End of an episode (natural end or 片尾 reached): stop for the sleep timer, else play the next one. */
    fun onEpisodeFinished() {
        if (sleep.stopsAtEpisodeEnd) {
            sleep = SleepTimer.OFF; onSleepChanged()
            applyPlaying(false)
            flash("定时关闭：本集已播完")
            return
        }
        if (hasNext()) nextEpisode()
    }

    // ---- 选集 / 线路 ----
    fun hasNext() = nav.episode < nav.episodes.lastIndex

    fun nextEpisode() { if (hasNext()) selectEpisode(nav.episode + 1) }

    fun selectEpisode(e: Int) {
        if (e == nav.episode && error == null) return
        val ownList = !sessionMode || internalTitles.size == nav.episodes.size && internalTitles.size > 1
        if (ownList) { playIndex(e); return }
        openFromSession(nav.line, e, nav.episodes.getOrNull(e).orEmpty())
    }

    fun selectLine(l: Int) {
        if (isLive) { playIndex(l); return }
        if (!sessionMode) return
        val eps = PlaybackSession.lines.getOrNull(l)?.episodes ?: return
        openFromSession(l, nav.episode.coerceAtMost(eps.lastIndex), nav.lines.getOrNull(l).orEmpty())
    }

    /** For the error card: same episode on the next line. */
    val canSwitchLine get() = nav.lines.size > 1
    fun switchLine() = selectLine((nav.line + 1) % nav.lines.size.coerceAtLeast(1))

    private fun openFromSession(line: Int, episode: Int, label: String) {
        PlayTiming.start("选集 $label")
        if (!PlaybackSession.open(this, line, episode)) return
        switching = "正在打开 $label…"
        error = null
        switchJob?.cancel()
        switchJob = lifecycleScope.launch {
            repeat(80) {
                delay(500)
                PlaybackSession.failure?.let { fail(it); return@launch }
            }
            fail("打开超时，网络或片源没有响应")
        }
    }

    /** Wait for the first stream of the show (it arrives through onNewIntent, or a player of the other core replaces this one). */
    private fun startWaiting() {
        waiting = true
        error = null
        switchJob?.cancel()
        switchJob = lifecycleScope.launch {
            repeat(120) {
                delay(500)
                if (PlaybackSession.dismissed) { finishQuietly(); return@launch } // a folder: its grid is already under us
                nav = buildNav() // 线路 / 选集 show as soon as the detail is in
                PlaybackSession.failure?.let { fail(it); return@launch }
            }
            fail("打开超时，网络或片源没有响应")
        }
    }

    /** 重试 on the error card: before the first stream, open the show again; else the core retries. */
    fun retryAny() {
        error = null
        if (waiting) { startWaiting(); PlaybackSession.retry(this) } else retry()
    }

    private fun fail(message: String) {
        switching = null
        showError(message)
    }

    fun showError(detail: String) {
        PlayTiming.end("打开失败：$detail")
        error = "这个视频暂时播不了。可以重试，或换一条线路。"
        errorDetail = detail
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Only real play requests reload (a launcher intent just brings the player back).
        if (intent.getStringArrayExtra(PlayerLauncher.EXTRA_URLS).isNullOrEmpty() && intent.data == null) return
        val old = getIntent()
        setIntent(intent)
        waiting = false
        reload(old)
        onEpisodeStarted()
    }

    /** Load the intent now in [getIntent] in place; [old] is the one being replaced (clean up its temp files). */
    protected abstract fun reload(old: Intent)

    // ---- controls actions ----
    fun togglePlay() = applyPlaying(!playing)

    fun chooseSpeed(s: Float) { speed = s; applySpeed(s) }

    fun chooseAspect(m: AspectMode) { aspect = m; applyAspect(m) }

    fun startBoost() {
        if (boosting || !playing) return
        boosting = true
        speedBeforeBoost = speed
        applySpeed(boostSpeed)
        indicator = Indicator("${fmtSpeed(boostSpeed)} 倍速播放中")
    }

    fun endBoost() {
        if (!boosting) return
        boosting = false
        applySpeed(speedBeforeBoost)
        indicator = null
    }

    fun cycleBoost() {
        boostSpeed = if (boostSpeed >= 3f) 2f else 3f
        prefs.boostSpeed = boostSpeed
    }

    fun markIntro() {
        skip = skip.markIntro(positionMs); prefs.setSkipRule(seriesKey, skip)
        flash("片头结束设为 ${formatTime(skip.introMs)}，本剧每集开头会提示跳过")
    }

    fun markOutro() {
        if (durationMs <= 0) { flash("直播无法设置片尾"); return }
        skip = skip.markOutro(positionMs, durationMs); prefs.setSkipRule(seriesKey, skip)
        flash("片尾设为最后 ${formatTime(skip.outroMs)}，到点会提示下一集")
    }

    fun clearSkip() { skip = SkipRule(); prefs.setSkipRule(seriesKey, skip); skipPrompt = null; flash("已清除片头片尾") }

    private fun showSkipPrompt(p: SkipPrompt) {
        skipPrompt = p
        promptJob?.cancel()
        promptJob = lifecycleScope.launch { delay(2000); if (skipPrompt == p) skipPrompt = null }
    }

    /** Tap on the chip: jump past the intro, or go to the next episode. */
    fun acceptSkipPrompt() {
        when (skipPrompt) {
            SkipPrompt.INTRO -> seekTo(skip.introMs)
            SkipPrompt.OUTRO -> nextEpisode()
            null -> {}
        }
        skipPrompt = null
    }

    fun chooseSleep(t: SleepTimer) {
        sleep = t; onSleepChanged()
        flash(if (t.active) "定时关闭：${t.label}" else "已取消定时关闭")
    }

    fun cycleBackgroundMode() {
        backgroundMode = (backgroundMode + 1) % PlayerPrefs.BACKGROUND_LABELS.size
        prefs.backgroundMode = backgroundMode
    }

    /** Engines report the displayed picture size. Vertical videos keep their own shape on the page (user: no auto fill). */
    fun onVideoSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        videoRatio = width.toFloat() / height
        val vertical = height > width
        // Opened from a folder: always full screen, the picture decides which way (wide → landscape, tall → portrait).
        if (fullOnly) {
            val want = if (vertical) ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            portraitFull = vertical
            if (requestedOrientation != want) requestedOrientation = want
        }
        if (vertical == verticalVideo) return
        verticalVideo = vertical
        if (fullOnly) return
        if (!vertical) portraitFull = false
        // A vertical video fills the whole screen at once, like short-drama apps (user 12-19: "像红果一样整屏竖播").
        else if (resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT) portraitFull = true
    }

    /** Vertical video filling the screen: title and 选集 float over it, swipe up / down for the next / previous episode. */
    val shortDrama get() = portraitFull && verticalVideo

    fun previousEpisode() { if (nav.episode > 0) selectEpisode(nav.episode - 1) }

    fun flash(text: String) {
        indicator = Indicator(text)
        indicatorJob?.cancel()
        indicatorJob = lifecycleScope.launch { delay(2000); if (indicator?.text == text) indicator = null }
    }

    fun toggleOrientation(fullscreen: Boolean) {
        if (fullscreen && fullOnly) { finish(); return } // no details page to go back to: back to the folder
        // Vertical video: fullscreen = fill the screen in portrait (like short-drama apps), no rotation.
        if (fullscreen && portraitFull) { portraitFull = false; return }
        if (!fullscreen && verticalVideo) { portraitFull = true; requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT; return }
        requestedOrientation = if (fullscreen) ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
        else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    // ---- brightness / volume (gestures) ----
    fun brightness(): Float {
        val w = window.attributes.screenBrightness
        if (w >= 0) return w
        return runCatching {
            android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f
        }.getOrDefault(0.5f)
    }

    fun setBrightness(level: Float) {
        window.attributes = window.attributes.apply { screenBrightness = level.coerceIn(0.01f, 1f) }
        indicator = Indicator("亮度 ${(level * 100).toInt()}%", level)
    }

    private val audio by lazy { getSystemService(AudioManager::class.java) }
    fun volume(): Float = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    fun setVolume(level: Float) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, GestureMath.volumeIndex(level, max), 0)
        indicator = Indicator("音量 ${(level * 100).toInt()}%", level)
    }

    // ---- 画中画 / 后台播放 ----
    fun enterPip() {
        runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()) }
            .onFailure { Toast.makeText(this, "这台手机不支持画中画", Toast.LENGTH_SHORT).show() }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (backgroundMode == 2 && playing) enterPip()
    }

    private val pipListener = androidx.core.util.Consumer<androidx.core.app.PictureInPictureModeChangedInfo> { info ->
        pip = info.isInPictureInPictureMode
        // PiP window closed with its ✕: the activity is left stopped; end playback.
        if (!pip && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) finish()
    }

    override fun onPause() {
        super.onPause()
        if (backgroundMode == 1 && playing && !isFinishing && !isInPictureInPictureMode) PlaybackService.start(this, videoTitle)
    }

    override fun onResume() {
        super.onResume()
        PlaybackService.stop(this)
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations || isFinishing) return
        if (backgroundMode != 1 && playing) { pausedByStop = true; applyPlaying(false) }
    }

    override fun onStart() {
        super.onStart()
        if (pausedByStop) { pausedByStop = false; applyPlaying(true) }
    }

    override fun onDestroy() {
        // Left before anything played: the open still running in the app must not start a player afterwards.
        // Same while another episode was loading (选集 / next): leaving means leaving.
        if ((waiting || switching != null) && isFinishing && current?.get() === this) PlaybackSession.abandon()
        removeOnPictureInPictureModeChangedListener(pipListener)
        PlaybackService.stop(this)
        if (current?.get() === this) current = null
        super.onDestroy()
    }

    /** Close with no animation (a player page of the same look takes over, or one that should never be seen). */
    fun finishQuietly() {
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            finish()
        } else {
            finish()
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        }
    }

    @SuppressLint("WrongConstant")
    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    companion object {
        private var current: WeakReference<BasePlayerActivity>? = null
        /** A player page is open (a new player launch replaces it). */
        val onScreen get() = current?.get()?.isFinishing == false
        fun fmtSpeed(s: Float) = if (s % 1f == 0f) "${s.toInt()}.0x" else "${s}x"
    }
}
