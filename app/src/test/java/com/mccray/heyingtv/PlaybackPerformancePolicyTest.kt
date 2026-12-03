package com.mccray.heyingtv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackPerformancePolicyTest {
    @Test fun episodeGapIncludesQueueWaitAndRepeatedFrameCallbacksDoNotMoveIt() {
        var time = 1_020L
        val timing = PlaybackTiming(switchFromEndAtMs = 1_000L) { time }
        assertNull(timing.snapshot().firstFrameMs)
        assertNull(timing.snapshot().firstByteMs)
        time = 1_080
        timing.markNegotiated()
        time = 1_110
        timing.markProbed()
        time = 1_150
        timing.markPrepared()
        time = 1_200
        timing.markMediaOpen()
        time = 1_250
        timing.markFirstByte(false)
        timing.markDecoderInitialization(43)
        time = 1_400
        timing.markFirstFrame()
        time = 1_900
        timing.markFirstByte(true)
        timing.markDecoderInitialization(200)
        timing.markFirstFrame()
        assertEquals(PlaybackStartupMetrics(60, 90, 130, 180, 230, false, 43, 380, 400), timing.snapshot())
    }

    @Test fun playbackCanRetryAnUnavailableWarmIntroAndDoesNotReuseOtherDurations() {
        val item = EmbyItem("episode", "剧集", 0, EmbyKind.EPISODE)
        val warm = PlaybackSegmentSeed(PlaybackSegmentMetadata(item), PlaybackSegmentSourcePreferences(),
            lookedUpCommunityIds = true, durationMs = 60_000,
            communityIntro = PlaybackSegmentData(status = PlaybackSegmentStatus.Unavailable))
        assertNull(warm.reusableCommunityIntro(60_000))
        val noMarkers = PlaybackSegmentData(status = PlaybackSegmentStatus.NoData)
        val successful = warm.copy(communityIntro = noMarkers)
        assertEquals(noMarkers, successful.reusableCommunityIntro(60_000))
        assertNull(successful.reusableCommunityIntro(59_000))
    }

    @Test fun frameMatchingPrefersNativeFractionalCadenceButNeverChangesResolution() {
        val current = PlaybackDisplayMode(1, 3840, 2160, 60f)
        val cinema = current.copy(id = 2, hz = 24f)
        val fractional = current.copy(id = 3, hz = 23.976f)
        val smaller = PlaybackDisplayMode(4, 1920, 1080, 23.976f)
        assertEquals(3, matchPlaybackFrameRate(23.976f, current, listOf(cinema, smaller, fractional)))
        assertNull(matchPlaybackFrameRate(23.976f, current, listOf(smaller)))
        assertNull(matchPlaybackFrameRate(23.976f, fractional, listOf(cinema, current)))
        assertNull(matchPlaybackFrameRate(Float.NaN, current, listOf(fractional)))
    }

    @Test fun frameMatchingReleasesTheSlowModeAtDoubleSpeed() {
        val original = PlaybackDisplayMode(1, 3840, 2160, 60f)
        val cinema = original.copy(id = 2, hz = 24f)
        val fast = original.copy(id = 3, hz = 96f)
        assertEquals(2, matchPlaybackFrameRate(24f, original, listOf(cinema)))
        assertNull(matchPlaybackFrameRate(24f, original, listOf(cinema), speed = 2f))
        assertEquals(3, matchPlaybackFrameRate(24f, original, listOf(cinema, fast), speed = 2f))
    }
}
