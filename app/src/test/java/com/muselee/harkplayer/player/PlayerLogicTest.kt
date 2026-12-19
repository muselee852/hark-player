package com.muselee.harkplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerLogicTest {
    // ---- 片头 / 片尾 ----
    @Test fun introSkipsOnlyWhileInsideIntro() {
        assertEquals(90_000L, SkipLogic.introTarget(positionMs = 0, introMs = 90_000))
        assertEquals(90_000L, SkipLogic.introTarget(positionMs = 30_000, introMs = 90_000))
        assertNull(SkipLogic.introTarget(positionMs = 95_000, introMs = 90_000)) // resumed past it
        assertNull(SkipLogic.introTarget(positionMs = 89_500, introMs = 90_000)) // already at the end of it
        assertNull(SkipLogic.introTarget(positionMs = 0, introMs = 0))           // not set
    }

    @Test fun outroTriggersInLastSeconds() {
        val dur = 45 * 60_000L
        assertFalse(SkipLogic.atOutro(positionMs = dur - 121_000, durationMs = dur, outroMs = 120_000))
        assertTrue(SkipLogic.atOutro(positionMs = dur - 120_000, durationMs = dur, outroMs = 120_000))
        assertFalse(SkipLogic.atOutro(positionMs = dur - 1000, durationMs = dur, outroMs = 0))   // not set
        assertFalse(SkipLogic.atOutro(positionMs = 5000, durationMs = 0, outroMs = 120_000))     // live / unknown length
        assertFalse(SkipLogic.atOutro(positionMs = 1000, durationMs = 100_000, outroMs = 200_000)) // outro longer than video
    }

    @Test fun nextEpisodeIsFetchedTwoMinutesBeforeHandover() {
        val dur = 45 * 60_000L
        assertFalse(SkipLogic.nearHandover(positionMs = dur - 121_000, durationMs = dur, outroMs = 0))
        assertTrue(SkipLogic.nearHandover(positionMs = dur - 120_000, durationMs = dur, outroMs = 0))
        // With a saved outro the handover is at the outro (dur - 90 s), so fetching starts 2 minutes before it.
        assertFalse(SkipLogic.nearHandover(positionMs = dur - 211_000, durationMs = dur, outroMs = 90_000))
        assertTrue(SkipLogic.nearHandover(positionMs = dur - 210_000, durationMs = dur, outroMs = 90_000))
        assertFalse(SkipLogic.nearHandover(positionMs = 5000, durationMs = 0, outroMs = 0)) // live / unknown length
    }

    @Test fun markingIntroAndOutroFromPosition() {
        assertEquals(SkipRule(83_000, 0), SkipRule().markIntro(83_400))
        assertEquals(SkipRule(0, 120_000), SkipRule().markOutro(positionMs = 2_580_000, durationMs = 2_700_000))
        assertEquals(SkipRule(0, 0), SkipRule().markOutro(positionMs = 1000, durationMs = 0))
    }

    @Test fun skipRuleRoundTripsThroughText() {
        assertEquals(SkipRule(90_000, 120_000), SkipRule.parse(SkipRule(90_000, 120_000).encode()))
        assertEquals(SkipRule(), SkipRule.parse(null))
        assertEquals(SkipRule(), SkipRule.parse("garbage"))
    }

    // ---- 定时关闭 ----
    @Test fun minutesTimerExpiresAtDeadline() {
        val t = SleepTimer.minutes(15, nowMs = 1_000)
        assertFalse(t.expired(nowMs = 1_000 + 15 * 60_000 - 1))
        assertTrue(t.expired(nowMs = 1_000 + 15 * 60_000))
        assertEquals(60_000L, t.remainingMs(nowMs = 1_000 + 14 * 60_000))
    }

    @Test fun endOfEpisodeTimerNeverExpiresByClock() {
        val t = SleepTimer.endOfEpisode()
        assertFalse(t.expired(Long.MAX_VALUE))
        assertTrue(t.stopsAtEpisodeEnd)
        assertFalse(SleepTimer.OFF.stopsAtEpisodeEnd)
        assertFalse(SleepTimer.OFF.expired(Long.MAX_VALUE))
    }

    // ---- 手势 ----
    @Test fun gestureDirectionAndSide() {
        val slop = 20f
        assertEquals(GestureKind.PENDING, GestureMath.classify(5f, 5f, startX = 100f, width = 1000f, slopPx = slop))
        assertEquals(GestureKind.SEEK, GestureMath.classify(60f, 10f, startX = 500f, width = 1000f, slopPx = slop))
        assertEquals(GestureKind.BRIGHTNESS, GestureMath.classify(5f, -60f, startX = 200f, width = 1000f, slopPx = slop))
        assertEquals(GestureKind.VOLUME, GestureMath.classify(5f, 60f, startX = 800f, width = 1000f, slopPx = slop))
    }

    @Test fun horizontalDragMapsToClampedSeek() {
        // Full width = 100 s.
        assertEquals(60_000L, GestureMath.seekTarget(startMs = 10_000, dxPx = 500f, widthPx = 1000f, durationMs = 600_000))
        assertEquals(0L, GestureMath.seekTarget(startMs = 10_000, dxPx = -500f, widthPx = 1000f, durationMs = 600_000))
        assertEquals(600_000L, GestureMath.seekTarget(startMs = 590_000, dxPx = 500f, widthPx = 1000f, durationMs = 600_000))
    }

    @Test fun verticalDragMapsToLevel() {
        // Dragging up half the height adds a full 100%.
        assertEquals(1f, GestureMath.level(start = 0.2f, dyUpPx = 500f, heightPx = 1000f), 0.001f)
        assertEquals(0.45f, GestureMath.level(start = 0.2f, dyUpPx = 125f, heightPx = 1000f), 0.001f)
        assertEquals(0f, GestureMath.level(start = 0.2f, dyUpPx = -400f, heightPx = 1000f), 0.001f)
        assertEquals(8, GestureMath.volumeIndex(level = 0.5f, max = 15))
    }

    // ---- 画面比例 / 倍速 ----
    @Test fun aspectModesCycleAndCarryRatio() {
        assertEquals(AspectMode.FILL, AspectMode.FIT.next())
        assertEquals(AspectMode.FIT, AspectMode.STRETCH.next())
        assertEquals(16f / 9f, AspectMode.R16_9.ratio!!, 0.0001f)
        assertNull(AspectMode.FIT.ratio)
    }

    @Test fun timeFormat() {
        assertEquals("00:05", formatTime(5_400))
        assertEquals("1:02:03", formatTime(3_723_000))
        assertEquals("00:00", formatTime(-5))
    }

    // ---- 标题下的格式行 ----
    @Test fun mediaInfoLineJoinsResolutionFpsSize() {
        assertEquals("4K 50帧 26GB", MediaInfoText.format(3840, 2160, 50.0, 26L * 1024 * 1024 * 1024))
        assertEquals("1080P 24帧 6.3GB", MediaInfoText.format(1920, 1080, 23.976, (6.3 * 1024 * 1024 * 1024).toLong()))
        assertEquals("4K HDR 60帧", MediaInfoText.format(3840, 2160, 59.94, 0, hdr = true))
        assertEquals("720P", MediaInfoText.format(1280, 720, -1.0, -1))          // live: unknown fps / size dropped
        assertEquals("850MB", MediaInfoText.format(0, 0, 0.0, 850L * 1024 * 1024)) // no video yet
        assertEquals("", MediaInfoText.format(0, 0, 0.0, 0))                       // nothing known: line hidden
    }

    @Test fun resolutionLabels() {
        assertEquals("4K", MediaInfoText.resolution(3840, 1600))   // wide film keeps its class
        assertEquals("2K", MediaInfoText.resolution(2560, 1440))
        assertEquals("1080P", MediaInfoText.resolution(1920, 800))
        assertEquals("1080P", MediaInfoText.resolution(1080, 1920)) // portrait clip
        assertEquals("720P", MediaInfoText.resolution(1280, 720))
        assertEquals("480P", MediaInfoText.resolution(854, 480))
        assertEquals("576P", MediaInfoText.resolution(0, 576))      // width unknown
        assertNull(MediaInfoText.resolution(1920, 0))
    }

    @Test fun sizeText() {
        val gb = 1024L * 1024 * 1024
        assertEquals("26GB", MediaInfoText.size(26 * gb + gb / 3))
        assertEquals("1GB", MediaInfoText.size(gb))
        assertEquals("1.5GB", MediaInfoText.size(gb * 3 / 2))
        assertEquals("850MB", MediaInfoText.size(850L * 1024 * 1024))
        assertEquals("1MB", MediaInfoText.size(10))
        assertNull(MediaInfoText.size(0))
    }

    @Test fun totalLengthFromHttpHeaders() {
        assertEquals(27_917_287_424L, MediaInfoText.totalLength(206, "bytes 0-1023/27917287424", 1024))
        assertNull(MediaInfoText.totalLength(206, "bytes 0-1023/*", 1024))
        assertEquals(5000L, MediaInfoText.totalLength(200, null, 5000))
        assertNull(MediaInfoText.totalLength(206, null, 1024))     // partial without a total: unknown
        assertNull(MediaInfoText.totalLength(200, null, -1))
    }

    // ---- 跳过片头 / 片尾 提示 ----
    @Test fun introChipOnlyWhenOpeningInsideSavedIntro() {
        val rule = SkipRule(introMs = 90_000, outroMs = 120_000)
        val dur = 45 * 60_000L
        assertEquals(SkipPrompt.INTRO, SkipLogic.prompt(0, dur, rule, introAsked = false, outroAsked = false, hasNext = true))
        assertNull(SkipLogic.prompt(0, dur, rule, introAsked = true, outroAsked = false, hasNext = true))      // asked once already
        assertNull(SkipLogic.prompt(600_000, dur, rule, introAsked = false, outroAsked = false, hasNext = true)) // resumed past the intro
        assertNull(SkipLogic.prompt(0, dur, SkipRule(), introAsked = false, outroAsked = false, hasNext = true)) // nothing saved
        assertNull(SkipLogic.prompt(0, 0, rule, introAsked = false, outroAsked = false, hasNext = true))      // length unknown yet
    }

    @Test fun outroChipOnceAtSavedOutroWhenNextEpisodeExists() {
        val rule = SkipRule(introMs = 0, outroMs = 120_000)
        val dur = 45 * 60_000L
        assertNull(SkipLogic.prompt(dur - 121_000, dur, rule, introAsked = true, outroAsked = false, hasNext = true))
        assertEquals(SkipPrompt.OUTRO, SkipLogic.prompt(dur - 120_000, dur, rule, introAsked = true, outroAsked = false, hasNext = true))
        assertNull(SkipLogic.prompt(dur - 60_000, dur, rule, introAsked = true, outroAsked = true, hasNext = true))  // shown already
        assertNull(SkipLogic.prompt(dur - 60_000, dur, rule, introAsked = true, outroAsked = false, hasNext = false)) // last episode
    }
}
