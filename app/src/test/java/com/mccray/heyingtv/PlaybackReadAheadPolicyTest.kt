package com.mccray.heyingtv

import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.ChunkIndex
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@androidx.annotation.OptIn(UnstableApi::class)
class PlaybackReadAheadPolicyTest {
    private val mib = 1024L * 1024

    @Test fun oneDemandFillsMultipleBlocksWithoutAnotherUiTick() = runBlocking {
        var cached = 0L
        val target = 11 * mib
        var requests = 0
        pumpPlaybackReadAhead {
            val count = minOf(4 * mib, target - cached)
            if (count == 0L) false else {
                cached += count
                requests++
                true
            }
        }
        assertEquals(target, cached)
        assertEquals(3, requests)
    }

    @Test fun oneBurstCannotOwnAnUnboundedMovingTarget() = runBlocking {
        var transferred = 0L
        pumpPlaybackReadAhead {
            transferred += 4 * mib
            true
        }
        assertEquals(64 * mib, transferred)
    }

    @Test fun cancellationStopsTheNextBlockWithoutWaitingForAnotherTick() = runBlocking {
        var requests = 0
        val worker = launch {
            pumpPlaybackReadAhead {
                requests++
                cancel()
                true
            }
        }
        worker.join()
        assertEquals(1, requests)
    }

    @Test fun failedOrResourceBlockedTransferIsNotRetriedInsideTheBurst() = runBlocking {
        var requests = 0
        pumpPlaybackReadAhead { requests++; false }
        assertEquals(1, requests)
    }

    @Test fun nextEpisodeSharesTheCapAndNeverExceedsItsRequest() {
        assertEquals(128 * mib, playbackNextDiskBudget(1024 * mib, 512 * mib))
        assertEquals(16 * mib, playbackNextDiskBudget(64 * mib, 512 * mib))
        assertEquals(4 * mib, playbackNextDiskBudget(64 * mib, 4 * mib))
        assertEquals(0, playbackNextDiskBudget(0, 4 * mib))
        assertEquals(0, playbackNextDiskBudget(64 * mib, 0))
        assertEquals(0, playbackNextDiskBudget(-1, Long.MAX_VALUE))
        assertEquals(0, playbackNextDiskBudget(Long.MAX_VALUE, -1))
        assertEquals(128 * mib, playbackNextDiskBudget(Long.MAX_VALUE, Long.MAX_VALUE))
    }

    @Test fun normalPlaybackPlansPastTheOldTimeLimitAndRespectsTheByteBudget() {
        val stop = useful(10_000)
        assertEquals(600_000, stop)
        val index = chunks(60)
        assertEquals(PlaybackByteWindow(500, 1_700),
            playbackReadAheadWindow(index, 10_000, 50_000, 600_000, stop, 6_000, 1_200))
        assertEquals(PlaybackByteWindow(500, 6_000),
            playbackReadAheadWindow(index, 10_000, 50_000, 600_000, stop, 6_000, 10_000))
        assertEquals(600_000, useful(10_000, speed = 2f))
        assertEquals(600_000, useful(590_000))
        assertEquals(600_000, useful(600_000))
    }

    @Test fun knownLongCreditsKeepThirtySecondsOfVisibleContent() {
        assertEquals(350_000, useful(320_000, PlaybackSegment(300_000, 590_000)))
        assertEquals(380_000, useful(320_000, PlaybackSegment(300_000, 590_000), speed = 2f))
    }

    @Test fun shortCreditsRemainderDoesNotHideTheFollowingScene() {
        assertEquals(600_000, useful(320_000, PlaybackSegment(300_000, 340_000)))
    }

    @Test fun startOnlyCreditsNeverInventATerminalBoundary() {
        assertEquals(600_000, useful(320_000, PlaybackSegment(300_000), skip = true))
        assertEquals(600_000, useful(280_000, PlaybackSegment(300_000), skip = true))
    }

    @Test fun approvedDistantSkipCanStopAtStartButNearbyLandingRetainsSafeWindow() {
        val credits = PlaybackSegment(300_000, 500_000)
        assertEquals(300_000, useful(200_000, credits, skip = true))
        assertEquals(600_000, useful(200_000, credits, skip = false))
        assertEquals(600_000, useful(180_000, PlaybackSegment(200_000, 205_000), skip = true))
        assertEquals(600_000, useful(280_000, credits, skip = true))
    }

    @Test fun preparesPostCreditsOnlyWhenCurrentDataReachesTheApprovedSkip() {
        val credits = PlaybackSegment(300_000, 500_000)
        assertNull(playbackCreditsLandingMs(290_000, 299_999, 600_000, credits, true))
        assertEquals(500_000L, playbackCreditsLandingMs(290_000, 300_000, 600_000, credits, true))
        assertNull(playbackCreditsLandingMs(290_000, 300_000, 600_000, credits, false))
        assertNull(playbackCreditsLandingMs(290_000, 300_000, 600_000, credits.copy(endMs = null), true))
        assertNull(playbackCreditsLandingMs(290_000, 300_000, 500_000, credits, true))
    }

    @Test fun foregroundHeadroomRecoversWithHysteresisAtTheActualPlaybackRate() {
        val gate = PlaybackReadAheadGate()
        fun allows(until: Long, mode: PlaybackReadAheadMode = PlaybackReadAheadMode.Playing) =
            gate.update(10_000, until, 600_000, mode, 2f)
        assertFalse(allows(17_999))
        assertTrue(allows(18_000))
        assertTrue(allows(14_000))
        assertFalse(allows(13_999))
        assertFalse(allows(14_000))
        assertTrue(allows(18_000))
        assertFalse(allows(30_000, PlaybackReadAheadMode.Stopped))
        assertFalse(allows(14_000))
        assertTrue(gate.update(599_000, 600_000, 600_000, PlaybackReadAheadMode.Playing, 1f))
        assertFalse(gate.update(600_000, 600_000, 600_000, PlaybackReadAheadMode.Playing, 1f))
    }

    @Test fun pausedReadAheadCanFillEvenAtAStationarySeamWithoutChangingResumeHysteresis() {
        val gate = PlaybackReadAheadGate()
        assertTrue(gate.update(50_000, 50_000, 600_000, PlaybackReadAheadMode.Paused, 1f))
        assertFalse(gate.update(50_000, 53_999, 600_000, PlaybackReadAheadMode.Playing, 1f))
        assertFalse(gate.update(600_000, 600_000, 600_000, PlaybackReadAheadMode.Paused, 1f))
        assertFalse(gate.update(50_000, 120_000, 600_000, PlaybackReadAheadMode.Stopped, 1f))
    }

    @Test fun aFullCreditsWindowCanMakeWayForTheLandingWithoutDroppingTheSeam() {
        val landing = PlaybackByteWindow(500 * mib, 508 * mib)
        val oldCache = PlaybackByteWindow(50 * mib, 306 * mib)
        val evictable = checkNotNull(playbackCreditsEvictionWindow(90 * mib, 50 * mib, landing, 4 * mib))
        assertTrue(302 * mib >= evictable.start && oldCache.end <= evictable.end)
        assertTrue(oldCache.start < evictable.start)
        assertTrue(landing.start >= evictable.end)
        assertNull(playbackCreditsEvictionWindow(50 * mib, 498 * mib, landing, 4 * mib))
    }

    @Test fun rollingRangeReusesMemoryButIncludesItsBoundaryKeyframe() {
        val window = playbackReadAheadWindow(chunks(), 15_000, 35_000, 60_000, 50_000, 600, 1_000)
        assertEquals(PlaybackByteWindow(300, 500), window)
        assertEquals(PlaybackByteWindow(400, 500),
            playbackReadAheadWindow(chunks(), 35_000, 40_000, 60_000, 50_000, 600, 1_000))
    }

    @Test fun staleMemoryFallsBackToPlayheadAndSufficientMemoryNeedsNoFetch() {
        assertEquals(PlaybackByteWindow(100, 500),
            playbackReadAheadWindow(chunks(), 15_000, -1, 60_000, 50_000, 600, 1_000))
        assertNull(playbackReadAheadWindow(chunks(), 15_000, 50_000, 60_000, 50_000, 600, 1_000))
        assertNull(playbackReadAheadWindow(chunks(), 15_000, 55_000, 60_000, 50_000, 600, 1_000))
    }

    @Test fun byteBudgetAndTrustedStopAreBothHardBounds() {
        assertEquals(PlaybackByteWindow(300, 375),
            playbackReadAheadWindow(chunks(), 15_000, 30_000, 60_000, 45_000, 600, 75))
        assertEquals(PlaybackByteWindow(300, 400),
            playbackReadAheadWindow(chunks(), 15_000, 30_000, 60_000, 45_000, 600, Long.MAX_VALUE))
        assertNull(playbackReadAheadWindow(chunks(), 15_000, 30_000, 60_000, 19_000, 600, 500))
        assertNull(playbackReadAheadWindow(chunks(), 15_000, 30_000, 60_000, 45_000, 600, 0))
    }

    @Test fun nearEofIncludesTheClosedFinalChunkWithoutOverflow() {
        assertEquals(PlaybackByteWindow(500, 600),
            playbackReadAheadWindow(chunks(), 59_000, 59_000, 60_000, 60_000, 600, Long.MAX_VALUE))
        assertNull(playbackReadAheadWindow(chunks(), 60_000, 60_000, 60_000, 60_000, 600, 500))
    }

    @Test fun diskHoleStopsCoverageEvenWhenLaterChunksAreCached() {
        assertEquals(30_000,
            playbackDiskEndMs(chunks(), 5_000, 15_000, 60_000, cached(0L to 300L, 400L to 600L)))
    }

    @Test fun partialChunkDoesNotInventPartialSeconds() {
        assertEquals(15_000, playbackDiskEndMs(chunks(), 5_000, 15_000, 60_000, cached(100L to 199L)))
        assertEquals(60_000, playbackDiskEndMs(chunks(), 5_000, 15_000, 60_000, cached(100L to 600L)))
    }

    @Test fun diskCoverageCannotBridgeACurrentMemoryGapOrStaleSeek() {
        val disk = PlaybackDiskWindow(bytes = 4_096, endMs = 100_000, startMs = 20_000, seamMs = 55_000)
        assertEquals(100_000, disk.endFor(25_000, 55_000))
        assertEquals(0, disk.endFor(25_000, 54_999))
        assertEquals(0, disk.endFor(19_999, 55_000))
        assertEquals(0, disk.endFor(80_000, 100_000))
    }

    @Test fun gapBetweenIndexedTimesBreaksContinuousCoverage() {
        val index = ChunkIndex(intArrayOf(100, 100), longArrayOf(0, 100),
            longArrayOf(10_000_000, 10_000_000), longArrayOf(0, 20_000_000))
        assertEquals(10_000, playbackDiskEndMs(index, 0, 5_000, 30_000, cached(0L to 200L)))
    }

    @Test fun uncachedInterChunkBytesAlsoBreakContinuity() {
        val index = ChunkIndex(intArrayOf(100, 100), longArrayOf(0, 120),
            longArrayOf(10_000_000, 10_000_000), longArrayOf(0, 10_000_000))
        assertEquals(10_000, playbackDiskEndMs(index, 0, 5_000, 20_000, cached(0L to 100L, 120L to 220L)))
    }

    @Test fun ordinaryMp4SeekPointsPlanBytesButNeverProveDiskSeconds() {
        val index = object : SeekMap {
            override fun isSeekable() = true
            override fun getDurationUs() = 60_000_000L
            override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
                val tick = timeUs / 10_000_000
                return SeekMap.SeekPoints(SeekPoint(tick * 10_000_000, tick * 100))
            }
        }
        assertEquals(PlaybackByteWindow(200, 400),
            playbackReadAheadWindow(index, 15_000, 20_000, 60_000, 45_000, 600, 1_000))
        assertEquals(20_000, playbackDiskEndMs(index, 15_000, 20_000, 60_000) { _, _ ->
            throw AssertionError("Generic seek points cannot prove media coverage")
        })
    }

    private fun useful(position: Long, credits: PlaybackSegment? = null, skip: Boolean = false, speed: Float = 1f) =
        playbackUsefulEnd(position, 600_000, credits, skip, speed)

    private fun chunks(count: Int = 6) = ChunkIndex(
        IntArray(count) { 100 }, LongArray(count) { it * 100L },
        LongArray(count) { 10_000_000 }, LongArray(count) { it * 10_000_000L },
    )

    private fun cached(vararg spans: Pair<Long, Long>): (Long, Long) -> Long = { start, length ->
        val span = spans.firstOrNull { start >= it.first && start < it.second }
        if (span == null) -length else minOf(length, span.second - start)
    }
}
